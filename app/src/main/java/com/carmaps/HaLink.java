package com.carmaps;

import android.content.Context;
import android.location.Location;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * The link to the Car Maps integration in the driver's Home Assistant: sends where the car is and the
 * trip it is on, and keeps a request open for destinations sent from Home Assistant. Uses the Home
 * Assistant address and token from Claude's settings.
 */
final class HaLink {

    interface Host {
        /** Go to a place: by search when query isn't null, otherwise to lat/lng. On the main thread. */
        void haNavigate(String query, double lat, double lng, String name, boolean start);

        /** End guidance and clear the destination. On the main thread. */
        void haStop();
    }

    private static final String TAG = "HaLink";
    private static final MediaType JSON = MediaType.get("application/json");
    /** How long Home Assistant holds a request open waiting for a destination. */
    private static final int WAIT_S = 25;
    private static final long MOVING_GAP_MS = 10_000;
    private static final long PARKED_GAP_MS = 120_000;
    private static final double MOVED_M = 100;

    /** For the settings screen. */
    static volatile String status = "Off";
    static volatile String eventStatus = "No events sent";

    boolean event(String kind, int minutes) {
        if (!running || !prefs.option("homeEvents")) return false;
        final int gen = generation;
        eventStatus = "Queued " + kind;
        sender.execute(() -> {
            if (!running || gen != generation || !prefs.option("homeEvents")) return;
            try {
                if (base() == null) throw new IOException();
                JSONObject body = new JSONObject().put("device_id", prefs.haDeviceId())
                        .put("kind", kind).put("minutes", minutes);
                post("/api/events/car_maps_arrival", body);
                eventStatus = "Sent " + kind;
            } catch (Exception e) {
                eventStatus = "Could not send " + kind;
            }
        });
        return true;
    }

    private final Context context;
    private final Prefs prefs;
    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final OkHttpClient http = new OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(WAIT_S + 20, TimeUnit.SECONDS)
            .callTimeout(WAIT_S + 30, TimeUnit.SECONDS)
            .build();
    private final ExecutorService sender = Executors.newSingleThreadExecutor();

    private Thread poller;
    private volatile boolean running;
    /** Bumped on each start, so a poller from before a stop can't carry on after a quick restart. */
    private volatile int generation;
    private volatile Call waiting;

    // Reports: the newest waiting to go, and what was last sent (main thread, except `next`).
    private volatile JSONObject next;
    private boolean sending;
    private long sentAt;
    private double sentLat = Double.NaN, sentLng = Double.NaN;
    private String sentTrip = "";

    HaLink(Context context, Prefs prefs, Host host) {
        this.context = context.getApplicationContext();
        this.prefs = prefs;
        this.host = host;
    }

    /** Starts or stops by the setting. Call on the main thread whenever settings may have changed. */
    void refresh() {
        boolean want = prefs.haLink();
        if (want && !running) {
            running = true;
            sentAt = 0;
            final int gen = ++generation;
            poller = new Thread(() -> pollLoop(gen), "HaLink");
            poller.start();
        } else if (!want && running) {
            stop();
            status = "Off";
        }
    }

    void stop() {
        running = false;
        Call c = waiting;
        if (c != null) c.cancel();
        if (poller != null) poller.interrupt();
        poller = null;
    }

    void release() {
        stop();
        sender.shutdownNow();
        status = "Off";
    }

    // ------------------------------------------------------------------ reports

    /**
     * Sends the car's position and trip now and then: every 10 s while moving, every 2 min when
     * parked, and at once when the trip changes. Main thread.
     *
     * @param trip from the map: active, destination, arrival and so on; see {@link MapService}
     */
    void report(Location l, JSONObject trip) {
        if (!running) return;
        long now = SystemClock.elapsedRealtime();
        String tripKey = trip.optBoolean("active") + "|" + trip.optString("destination") + "|" + trip.optString("state");
        boolean moving = l != null && l.hasSpeed() && l.getSpeed() > 1.5f;
        boolean due = sentAt == 0 || !tripKey.equals(sentTrip)
                || now - sentAt >= (moving ? MOVING_GAP_MS : PARKED_GAP_MS)
                || (l != null && !Double.isNaN(sentLat)
                    && Geo.dist(sentLat, sentLng, l.getLatitude(), l.getLongitude()) > MOVED_M);
        if (!due) return;
        JSONObject body = new JSONObject();
        try {
            body.put("device_id", prefs.haDeviceId());
            body.put("app_version", Updater.currentVersion(context));
            if (l != null) {
                JSONObject loc = new JSONObject()
                        .put("latitude", l.getLatitude())
                        .put("longitude", l.getLongitude())
                        .put("accuracy", l.hasAccuracy() ? l.getAccuracy() : 0);
                if (l.hasSpeed()) loc.put("speed", l.getSpeed());
                if (l.hasBearing()) loc.put("heading", l.getBearing());
                if (l.hasAltitude()) loc.put("altitude", l.getAltitude());
                body.put("location", loc);
                sentLat = l.getLatitude();
                sentLng = l.getLongitude();
            }
            body.put("navigation", trip);
        } catch (JSONException e) {
            return;
        }
        sentAt = now;
        sentTrip = tripKey;
        next = body;
        if (!sending) {
            sending = true;
            sender.execute(this::sendNext);
        }
    }

    /** Off the main thread: sends the newest report, then any newer one that came in meanwhile. */
    private void sendNext() {
        while (true) {
            JSONObject body = next;
            next = null;
            if (body == null || !running) break;
            try {
                post("/api/car_maps/update", body);
            } catch (IOException e) {
                Log.w(TAG, "Report not sent: " + e.getMessage());
                // Try again with the next fix rather than wait out the gap.
                main.post(() -> sentAt = 0);
            }
        }
        main.post(() -> {
            sending = false;
            if (next != null && running) {
                sending = true;
                sender.execute(this::sendNext);
            }
        });
    }

    // ------------------------------------------------------------------ destinations

    private void pollLoop(int gen) {
        long backoff = 5000;
        while (running && gen == generation) {
            long pause = 0;
            try {
                HttpUrl base = base();
                if (base == null) {
                    status = "Add your Home Assistant's address and token in Claude's settings";
                    pause = 30_000;
                } else {
                    HttpUrl url = base.newBuilder().encodedPath("/api/car_maps/commands")
                            .addQueryParameter("device_id", prefs.haDeviceId())
                            .addQueryParameter("after", Long.toString(prefs.haLastCommand()))
                            .addQueryParameter("wait", Integer.toString(WAIT_S))
                            .addQueryParameter("app_version", Updater.currentVersion(context))
                            .build();
                    JSONObject answer = new JSONObject(call(new Request.Builder().url(url).get()));
                    status = "Connected as \"" + answer.optString("car", "your car") + "\"";
                    backoff = 5000;
                    JSONArray commands = answer.optJSONArray("commands");
                    if (commands != null) {
                        for (int i = 0; i < commands.length() && gen == generation; i++) handle(commands.getJSONObject(i));
                    }
                }
            } catch (LinkException e) {
                status = e.getMessage();
                pause = 60_000;
            } catch (IOException | JSONException e) {
                if (!running) break;
                status = "Can't reach Home Assistant (" + e.getMessage() + "). Trying again.";
                pause = backoff;
                backoff = Math.min(backoff * 2, 60_000);
            }
            if (pause > 0) {
                try {
                    Thread.sleep(pause);
                } catch (InterruptedException e) {
                    break;
                }
            }
        }
    }

    /** One command from Home Assistant; each is carried out once, then confirmed by the next poll. */
    private void handle(JSONObject c) {
        long id = c.optLong("id");
        if (id <= prefs.haLastCommand()) return;
        prefs.setHaLastCommand(id);
        String type = c.optString("type");
        if ("navigate".equals(type)) {
            String query = c.optString("query", "").trim();
            double lat = c.optDouble("latitude", Double.NaN), lng = c.optDouble("longitude", Double.NaN);
            String name = c.optString("name", "").trim();
            boolean start = c.optBoolean("start", true);
            if (query.isEmpty() && (Double.isNaN(lat) || Double.isNaN(lng))) return;
            main.post(() -> host.haNavigate(query.isEmpty() ? null : query, lat, lng,
                    name.isEmpty() ? null : name, start));
        } else if ("stop".equals(type)) {
            main.post(host::haStop);
        }
    }

    // ------------------------------------------------------------------ requests

    /** A problem only the driver can fix: wait longer before trying again. */
    private static final class LinkException extends IOException {
        LinkException(String m) {
            super(m);
        }
    }

    static long millis(String stamp) {
        return java.time.OffsetDateTime.parse(stamp).toInstant().toEpochMilli();
    }

    double sensor(String entity) {
        if(!running || !entity.matches("sensor[.][a-z0-9_]+")) return Double.NaN;
        try {
            HttpUrl url=base();
            if(url==null) return Double.NaN;
            JSONObject o=new JSONObject(call(new Request.Builder().url(url.newBuilder()
                    .encodedPath("/api/states/"+entity).build()).get()));
            // last_reported also moves when the value stays the same. Home Assistant writes the offset as
            // +00:00, which Instant.parse only takes from Android 13 or so.
            String stamp=o.optString("last_reported",o.optString("last_updated"));
            long age=System.currentTimeMillis()-millis(stamp);
            if(age<0 || age>900000) return Double.NaN;
            return Double.parseDouble(o.getString("state"));
        } catch(Exception ignored) {return Double.NaN;}
    }

    void parking(Router.Dest d) {
        if(!running || !prefs.option("parkingShare") || d==null) return;
        sender.execute(()-> {
            if(!running || !prefs.option("parkingShare")) return;
            try {
                post("/api/events/car_maps_parked",new JSONObject().put("device_id",prefs.haDeviceId())
                        .put("latitude",d.lat).put("longitude",d.lng).put("at",prefs.time("parkingAt"))
                        .put("walk","https://www.google.com/maps/dir/?api=1&travelmode=walking&destination="+d.lat+","+d.lng));
            } catch(Exception ignored) { eventStatus="Parking update unavailable"; }
        });
    }

    private HttpUrl base() throws IOException {
        dev.claudedrive.Prefs claude = new dev.claudedrive.Prefs(context);
        String url = claude.getHomeAssistantUrl(), token = claude.getHomeAssistantToken();
        if (url == null || token == null) return null;
        return dev.claudedrive.HomeAssistant.Companion.baseUrl(url);
    }

    private void post(String path, JSONObject body) throws IOException {
        HttpUrl base = base();
        if (base == null) return;
        call(new Request.Builder().url(base.newBuilder().encodedPath(path).build())
                .post(RequestBody.create(body.toString(), JSON)));
    }

    private String call(Request.Builder b) throws IOException {
        String token = new dev.claudedrive.Prefs(context).getHomeAssistantToken();
        Call c = http.newCall(b.header("Authorization", "Bearer " + token)
                .header("User-Agent", "CarMaps/" + Updater.currentVersion(context) + " (" + Build.MODEL + ")")
                .build());
        waiting = c;
        try (Response r = c.execute()) {
            String text = r.body() == null ? "" : r.body().string();
            if (r.isSuccessful()) return text;
            if (r.code() == 401 || r.code() == 403) {
                throw new LinkException("Home Assistant turned the token away: make a new one and enter it in Claude's settings");
            }
            if (r.code() == 404) {
                String error = null;
                try {
                    error = new JSONObject(text).optString("error", null);
                } catch (JSONException ignored) {
                    // Not ours: the integration isn't there.
                }
                throw new LinkException(error != null ? error
                        : "Home Assistant doesn't have the Car Maps integration yet (or needs a restart after installing it)");
            }
            throw new IOException("error " + r.code());
        } finally {
            if (waiting == c) waiting = null;
        }
    }
}
