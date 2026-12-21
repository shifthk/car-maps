package com.carmaps;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.location.Location;
import static com.carmaps.PositionSource.fresh;
import static com.carmaps.PositionSource.stamp;
import android.location.LocationManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.ContextThemeWrapper;
import android.view.Display;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Keeps the floating map on screen, follows the car by GPS, finds places and routes from
 * OpenStreetMap data ({@link Router}), and gives turn-by-turn guidance on the map window, on the
 * HUD and by voice.
 */
public class MapService extends Service implements MapWindow.Host, HaLink.Host {

    private static final String TAG = "MapService";

    static final String ACTION_START = "com.carmaps.action.START";
    static final String ACTION_STOP = "com.carmaps.action.STOP";
    static final String ACTION_REFRESH = "com.carmaps.action.REFRESH";
    static final String ACTION_RESET_POSITION = "com.carmaps.action.RESET_POSITION";
    static final String ACTION_HUD_TEST = "com.carmaps.action.HUD_TEST";
    /** A destination from another app, see {@link NavigateActivity}. */
    static final String ACTION_NAVIGATE = "com.carmaps.action.NAVIGATE";
    static final String EXTRA_QUERY = "query";
    static final String EXTRA_LAT = "lat";
    static final String EXTRA_LNG = "lng";
    static final String EXTRA_LABEL = "label";
    static final String EXTRA_START = "start";

    private static final String CHANNEL = "map";
    private static final int NOTIFICATION_ID = 7;

    /** While following a TomTom route, ask again this often so the route and arrival time keep up with traffic. */
    private static final long TRAFFIC_REFRESH_MS = 3 * 60 * 1000;

    static volatile boolean running;
    /** For the settings screen. */
    static volatile String gpsStatus = "Not started";

    static void start(Context c) {
        try {
            c.startForegroundService(new Intent(c, MapService.class).setAction(ACTION_START));
        } catch (RuntimeException e) {
            Log.e(TAG, "Couldn't start", e);
        }
    }

    static void send(Context c, String action) {
        if (!running) return;
        try {
            c.startService(new Intent(c, MapService.class).setAction(action));
        } catch (RuntimeException e) {
            Log.w(TAG, "send " + action + " failed", e);
        }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newFixedThreadPool(2);
    private Prefs prefs;
    private WindowManager wm;
    private MapWindow window;
    private Hud hud;
    private Speaker speaker;
    private HaLink ha;
    /** The latest guidance progress, for Home Assistant; null when not guiding. */
    private Nav.Progress lastProgress;
    private PositionSource positions;

    private Location last;
    /** The position the route on offer starts from, if that was an old or rough one; otherwise null. */
    private Location roughStart;
    private double bearing;

    /** Where the user wants to go, the route there once it is known, and whether it is being followed. */
    private Router.Dest dest;
    private Nav.Route route;
    /** Every route on offer for the destination; {@link #route} is the chosen one. */
    private List<Nav.Route> routes = new ArrayList<>();
    private Guidance guidance;
    private RoadAlerts alerts;
    private int lastReduction;
    private Nav.Route alternative;
    private long alternativeAt;
    private boolean tripTollFree, scenic;
    private void dismissAlternative() {
        alternative=null;
        window.proposal(null,null,null);
    }
    private void declineAlternative() {
        if (alternative!=null) declinedSaving=offeredSaving;
        dismissAlternative();
    }
    private String acceptAlternative() {
        Nav.Route choice=alternative;
        dismissAlternative();
        if (choice==null || !navigating || guidance.state()!=Guidance.State.TRACKING
                || SystemClock.elapsedRealtime()-alternativeAt>45000 || !fresh(last,SystemClock.elapsedRealtime()))
            return "That route offer expired.";
        double[] pos=Nav.offsetOf(choice,last.getLatitude(),last.getLongitude());
        if (pos[1]>30) return "The car is no longer on that route.";
        choice.resumeAt=pos[0];
        routeSeq++;
        usualWay=null;   // the driver chose to leave it
        onRoute(java.util.Collections.singletonList(choice),false,0);
        return "Switched route.";
    }

    private void loadAlerts() {
        Nav.Route r=route;
        alerts=null;
        lastReduction=0;
        io.execute(()-> {
            RoadAlerts available=new RoadAlerts(r,Region.data("alerts"));
            main.post(()-> { if(current==this && route==r) alerts=available; });
        });
    }
    private TripPlanner planner;
    private RouteArchive archive;
    private dev.claudedrive.CarState vehicle;
    private long batteryAt;
    private boolean batteryPending, suggested, alerted, sentEta, sentNearby, arrived, fastest;
    /** Seconds saved by the last offer the driver turned down: don't ask again for about the same. */
    private double offeredSaving, declinedSaving;
    private String comparison = "Choose a destination first.";
    private static MapService current;
    static volatile String routeStatus = "No route yet", guideStatus = "Idle", evStatus = "Off";

    private TrafficMonitor traffic;

    /** Map colours can depend on the time of day: look again every minute. */
    private final Runnable themeTick = new Runnable() {
        @Override
        public void run() {
            applyTheme();
            main.postDelayed(this, 60000);
            if (prefs.option("ev")) updateBattery();
        }
    };
    private boolean navigating;
    private int routeSeq;
    private boolean routePending;
    /** A route was asked for before the car had a position: ask again on the first fix. */
    private boolean routeOnFix;
    /** Another app asked for guidance: start it as soon as the route arrives. */
    private boolean startWhenRouted;
    /** Bumped for each destination handed over, so a slow search can't override a newer one. */
    private int linkSeq;
    private long lastRouteRequest;
    private boolean replacingMissedRoute;
    /** The request under way is only a traffic re-check: a wrong turn doesn't wait for it. */
    private boolean refreshPending;
    private boolean wheelPending;
    private final Runnable gpsWatch = new Runnable() {
        @Override public void run() {
            if (!navigating) return;
            boolean hadFix = guidance.progress() != null;
            guidance.tick(SystemClock.elapsedRealtime());
            if (!wheelPending && prefs.option("wheel") && vehicle!=null && last!=null
                    && SystemClock.elapsedRealtime()-stamp(last)>=1500 && hadFix) {
                wheelPending=true;
                Guidance active=guidance;
                dev.claudedrive.CarState car=vehicle;
                long fix=stamp(last);
                io.execute(()->{
                    Float speed=car.wheelSpeed();
                    long at=SystemClock.elapsedRealtime();
                    main.post(()->{
                        wheelPending=false;
                        if(current==MapService.this && guidance==active && last!=null && fix==stamp(last) && speed!=null)
                            active.wheelSpeed(at,speed);
                    });
                });
            }
            int estimate = guidance.estimatedTurnMetres(SystemClock.elapsedRealtime());
            if (estimate >= 0) {
                hud.estimated(estimate);
                window.showTurn(null, "GPS weak · estimated distance", estimate < 15 ? "Waiting for GPS" : "~" + Geo.distance(estimate));
                window.setSpeed(0, false);
                window.setLanes(null);
                guideStatus = "Estimating distance";
            }
            if (hadFix && guidance.progress() == null) {
                showStatus();
                reportToHa();
            }
            main.postDelayed(this, 1000);
        }
    };
    /** The usual way being followed (the rest of it, as of the last route), or null. */
    private Nav.Way usualWay;
    /** Where the car has been since guidance started, for learning the way it went. */
    private final List<double[]> driven = new ArrayList<>();
    /** Which spoken prompts have been given for the coming turn: 0 none, 1 the early one, 2 the final one. */
    private int spokenStage;
    private int spokenStep = -1;
    private String spokenText = "";

    private final Runnable trafficRefresh = new Runnable() {
        @Override
        public void run() {
            main.postDelayed(this, TRAFFIC_REFRESH_MS);
            if (navigating && route != null && route.traffic && !routePending
                    && guidance.state() == Guidance.State.TRACKING) {
                requestRoute(true);
            }
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = new Prefs(this);
        pendingStops=Itinerary.read(prefs,"remainingStops");
        io.execute(()->Region.load(getFilesDir()));
        planner = new TripPlanner(prefs);
        archive = RouteArchive.forCache(getCacheDir());
        io.execute(archive::prune);
        current = this;
        Usage.init(this);
        Context windowContext = this;
        if (Build.VERSION.SDK_INT >= 30) {
            Display display = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
            windowContext = createDisplayContext(display)
                    .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
        }
        Context ui = new ContextThemeWrapper(windowContext, R.style.AppTheme);
        wm = windowContext.getSystemService(WindowManager.class);
        window = new MapWindow(ui, wm, prefs, this);
        hud = new Hud(this, prefs, window);
        ha = new HaLink(this, prefs, this);
        positions = new PositionSource(getSystemService(LocationManager.class), this::onLocationChanged);
        traffic = new TrafficMonitor(prefs, window, main, io, this::say);
        goForeground();
        main.postDelayed(themeTick, 60000);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        goForeground();
        String action = intent == null || intent.getAction() == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            if(navigating)endNav();
            prefs.setEnabled(false);
            // Claude lives on the map's button, so it goes too (and comes back with the map).
            dev.claudedrive.OverlayService.stop(this);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!Settings.canDrawOverlays(this)) {
            Log.w(TAG, "No permission to draw over other apps");
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!running) {
            running = true;
            prefs.setEnabled(true);
            if(ACTION_NAVIGATE.equals(action))suggested=true;
            int[] size = screenSize();
            window.open(size[0], size[1]);
        }
        dev.claudedrive.OverlayService.startIfWanted(this);
        if (ACTION_RESET_POSITION.equals(action)) window.resetPosition();
        if (ACTION_HUD_TEST.equals(action)) hud.test();
        // Start and refresh both pick up whatever changed: permissions and settings.
        Router.provider=prefs.number("provider",0);
        Region.local=Router.provider==2;
        pendingStops=Itinerary.read(prefs,"remainingStops");   // gone if the history was cleared
        if (pendingStops.isEmpty()) itinerarySummary="";
        startLocation();
        updateBattery();
        window.refresh();
        hud.refresh();
        ha.refresh();
        reportToHa();
        applyTheme();
        if (prefs.voice() && speaker == null) speaker = new Speaker(this);
        if (!prefs.voice() && speaker != null) {
            speaker.release();
            speaker = null;
        }
        if (ACTION_NAVIGATE.equals(action)) navigateTo(intent);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        current = null;
        evStatus = "Off";
        guideStatus = "Idle";
        routeStatus = "No active route";
        routeSeq++;
        if (vehicle != null) vehicle.stop();
        running = false;
        Usage.flush();
        gpsStatus = "Not started";
        Hud.status = "Not started";
        main.removeCallbacksAndMessages(null);
        positions.close();
        traffic.close();
        io.shutdownNow();
        window.destroy();
        hud.release();
        ha.release();
        if (speaker != null) speaker.release();
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        int[] size = screenSize();
        window.onScreenChanged(size[0], size[1]);
        applyTheme();   // the car may have just switched between its day and night looks
    }

    private int[] screenSize() {
        if (Build.VERSION.SDK_INT >= 30) {
            Rect b = wm.getCurrentWindowMetrics().getBounds();
            return new int[]{b.width(), b.height()};
        }
        DisplayMetrics m = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(m);
        return new int[]{m.widthPixels, m.heightPixels};
    }

    private boolean hasLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void goForeground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Floating map",
                NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_nav)
                .setContentTitle("Car Maps is running")
                .setContentText("Tap to open settings")
                .setContentIntent(open)
                .setOngoing(true)
                .build();
        int type = 0;
        if (hasLocationPermission()) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
        if (Build.VERSION.SDK_INT >= 34) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
        try {
            startForeground(NOTIFICATION_ID, n, type);
        } catch (RuntimeException e) {
            // Started in the background without "allow all the time": run without the location type.
            Log.w(TAG, "Foreground with location refused", e);
            try {
                startForeground(NOTIFICATION_ID, n,
                        Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0);
            } catch (RuntimeException e2) {
                Log.e(TAG, "Couldn't become a foreground service", e2);
            }
        }
    }

    // ------------------------------------------------------------------ position

    private void startLocation() {
        if (positions.listening()) return;
        if (!hasLocationPermission()) {
            gpsStatus = "Location permission not granted";
            return;
        }
        String source = positions.start();
        if (last != null) return;
        gpsStatus = source;
        // Indoors there may be no fix for a while: show, and plan from, where the car last was.
        Location known = positions.lastKnown();
        if (known == null) return;
        last = known;
        if (known.hasBearing()) bearing = known.getBearing();
        window.setCar(known.getLatitude(), known.getLongitude(), bearing);
        hud.setCar(known.getLatitude(), known.getLongitude(), (float) bearing);
    }

    private int stopSearch;
    private long chargeSince,weatherAt;
    private boolean breakAsked;
    static volatile String chargingStatus="No charging data", tripStatus="No trip", weatherStatus="Off";
    private List<Router.Dest> pendingStops=new ArrayList<>();
    private String itinerarySummary="";
    private boolean continuing;
    private void weather() {
        if (!prefs.option("weather") || route==null || Region.local) return;
        long now=SystemClock.elapsedRealtime();
        if (weatherAt!=0 && now-weatherAt<900000) return;
        weatherAt=now;
        Nav.Route r=route;
        double at=lastProgress==null?0:lastProgress.along;
        io.execute(()-> {
            try {
                String result=TripContext.weather(r,at);
                main.post(()->{
                    if(current!=this || !navigating || route!=r || !prefs.option("weather"))return;
                    weatherStatus=result;
                    if (prefs.option("alerts") && (result.contains("thunderstorm")||result.contains("heavy showers")||result.contains("fog"))) say(result);
                });
            } catch(Exception e){weatherStatus="Weather unavailable";}
        });
    }

    private String planTrip(){
        if (navigating) return "End guidance before starting another itinerary.";
        if(!fresh(last,SystemClock.elapsedRealtime()))return "Wait for a GPS position first.";
        List<Router.Dest> list=Itinerary.read(prefs);
        if(list.isEmpty())return "Add at least one place.";
        int id=++linkSeq;
        Location origin=last;
        window.expand();
        window.showMessage("Calculating trip",list.size()+" stops");
        io.execute(()->{
            try{
                String summary=Itinerary.total(origin,list,prefs);
                main.post(()->{
                    if(id!=linkSeq || current!=this || navigating)return;
                    Router.Dest first=list.remove(0);
                    pendingStops=list;
                    continuing=true;
                    pick(first);
                    itinerarySummary=summary;
                });
            }catch(Exception ex){main.post(()->{
                if(current==this && id==linkSeq)window.showMessage("Trip unavailable","Check stop order and coverage");
            });}
        });
        return "Calculating all legs. Review the first leg on the map.";
    }

    private String calendar(){
        if(checkSelfPermission(Manifest.permission.READ_CALENDAR)!=PackageManager.PERMISSION_GRANTED)
            return "Allow calendar access under Assistant first.";
        if(navigating)return "End guidance before previewing a calendar trip.";
        int id=++linkSeq;
        io.execute(()->{
            String result=null;
            try {result=TripContext.appointment(this);} catch(RuntimeException ignored){}
            final String address=result;
            main.post(()->{
                if(current!=this || linkSeq!=id || navigating)return;
                window.expand();
                if(address==null)window.showMessage("No upcoming address","Checked the next 24 hours");
                else navigateTo(new Intent().putExtra(EXTRA_QUERY,address).putExtra(EXTRA_START,false));
            });
        });
        return "Looking up the next appointment for a route preview.";
    }

    @Override public String findStops(boolean charging) { return findStops(charging?"charger":"food"); }
    private String findStops(String kind) {
        boolean charging=kind.equals("charger")||kind.equals("cheap");
        if (!navigating || lastProgress == null || !fresh(last, SystemClock.elapsedRealtime())) {
            return "Start guidance and wait for GPS first.";
        }
        int request = ++stopSearch;
        Nav.Route path = route;
        Nav.Progress progress = lastProgress;
        Router.Dest goal = dest;
        Location origin = last;
        double range = charging && prefs.option("ev") ? planner.reserveKm() : Double.POSITIVE_INFINITY;
        double charge=planner.batteryNow();
        int usage=planner.usage();
        if (range <= 0) return "Already at or below your reserve. Check the car's range and search nearby.";
        io.execute(() -> {
            try {
                List<Router.Dest> stops = StopFinder.find(kind, path, progress, origin, goal, range, prefs, charge,usage);
                main.post(() -> {
                    if (current != this || !navigating || route != path || request != stopSearch) return;
                    window.stopResults(charging ? "CHARGERS · VERIFY AVAILABILITY" : "FOOD · EXTRA DRIVE TIME", stops);
                });
            } catch (Exception e) {
                main.post(() -> {
                    if (current == this && navigating && route == path && request == stopSearch)
                        window.stopResults("SEARCH UNAVAILABLE", java.util.Collections.emptyList());
                });
            }
        });
        return "Checking detours. Choose a stop on the map.";
    }

    /** Only the in-process voice service calls this, on the main thread. */
    public static String tripCommand(String action) {
        MapService service = current;
        if (service == null || !running) return "Open the floating map first.";
        return service.handleTrip(action);
    }

    private String handleTrip(String action) {
        switch (action) {
            case "itinerary": return planTrip();
            case "calendar": return prefs.option("calendarOn")?calendar():"Turn on appointment previews in Assistant.";
            case "accept": return acceptAlternative();
            case "reject": declineAlternative(); return "Keeping your current route.";
            case "traffic": return lastProgress==null?"No active route.":traffic.ahead(lastProgress);
            case "cheap": case "halfway": case "coffee": return findStops(action);
            case "quiet": prefs.until("quietUntil",System.currentTimeMillis()+1800000); return "Spoken guidance paused for thirty minutes.";
            case "weather": weather(); return weatherStatus;
            case "cost":
                if(route==null)return "Choose a destination first.";
                return planner.cost((lastProgress==null?route.totalDist:lastProgress.remainDist)/1000,
                    alerts==null?0:alerts.tolls,route.hasTolls && (alerts==null||!alerts.hasTolls));
            case "remember":
                if(!fresh(last,SystemClock.elapsedRealtime()))return "Wait for GPS.";
                prefs.setFavourite(new Router.Dest("Saved "+Geo.clock(System.currentTimeMillis()),"",last.getLatitude(),last.getLongitude()),true);
                window.refresh();
                return "Added this location to favourites.";
            case "scenic": case "tollfree":
                if(dest==null)return "Choose a destination first.";
                if(action.equals("scenic"))scenic=true; else tripTollFree=true;
                requestRoute(false);
                return scenic?"Requesting a route avoiding motorways.":"Requesting a toll-free route for this trip.";
            case "compare": return navigating ? comparison : TripPlanner.comparison(routes);
            case "charger": return findStops(true);
            case "food": return findStops(false);
            case "park":
                if (!fresh(last, SystemClock.elapsedRealtime()) || last.getAccuracy() > 25) return "Waiting for a precise position.";
                planner.saveParking(last);
                ha.parking(prefs.place("parked"));
                window.refresh();
                return "Saved your parking spot.";
            case "eta":
                if (lastProgress == null) return "No active arrival estimate.";
                return Geo.duration(lastProgress.remainSec) + " remaining." + planner.summary(lastProgress.remainDist);
            case "notify":
                if (lastProgress == null) return "No active arrival estimate.";
                return ha.event("driver_eta", (int)Math.ceil(lastProgress.remainSec / 60))
                        ? "Queued your current ETA for Home Assistant." : "Enable the Home Assistant link and arrival events first.";
            case "stop":
                if (!navigating) return "Guidance is already off.";
                stopNav();
                return "Guidance stopped.";
            case "mute": case "unmute":
                prefs.until("quietUntil",0);
                prefs.setVoice(action.equals("unmute"));
                if (prefs.voice() && speaker == null) speaker = new Speaker(this);
                return prefs.voice() ? "Directions unmuted." : "Directions muted.";
            case "home": case "work": case "parked": case "continue":
                Router.Dest place = prefs.place(action);
                if (place == null) return "No saved destination for that command.";
                window.expand();
                pick(place);
                fastest = true;
                startWhenRouted = true;
                return "Requesting the quickest route to " + place.name + ".";
            default: return "Unknown trip command.";
        }
    }

    private void updateBattery() {
        if (!prefs.option("ev") && !prefs.option("wheel")) {
            evStatus = "Off";
            if (vehicle != null) { vehicle.stop(); vehicle = null; }
            planner.battery(-1);
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (batteryPending || (vehicle != null && now - batteryAt < 30000)) return;
        if (vehicle == null) {
            vehicle = new dev.claudedrive.CarState(this);
            vehicle.start();
        }
        if(!prefs.option("ev"))return;
        final dev.claudedrive.CarState reader = vehicle;
        batteryPending = true;
        batteryAt = now;
        io.execute(() -> {
            java.util.Map<String,Object> readings=reader.vehicleReadings();
            Object value=readings.get("battery_percent");
            double home=value==null?ha.sensor(prefs.value("socEntity")):Double.NaN;
            double power=readings.get("charging_power_kw") instanceof Number ? ((Number)readings.get("charging_power_kw")).doubleValue():ha.sensor(prefs.value("powerEntity"));
            main.post(() -> {
                batteryPending = false;
                if (current != this || reader != vehicle) return;
                int level=value instanceof Number?((Number)value).intValue():home>=0 && home<=100?(int)Math.round(home):-1;
                planner.battery(level);
                evStatus=(level<0?"Manual ":value==null?"Home Assistant ":"Vehicle ")+Math.round(planner.batteryNow())+
                    "% · "+Math.round(planner.reserveKm())+" km to reserve · "+planner.usage()+" kWh/100 km";
                if(power>0 && power<1000 && level>=0){
                    if(chargeSince==0)chargeSince=SystemClock.elapsedRealtime();
                    int target=prefs.number("target",80);
                    chargingStatus=String.format(Locale.US,"%.1f kW · %d min observed · ~%d min to %d%%",power,
                        (SystemClock.elapsedRealtime()-chargeSince)/60000,
                        DriveLogic.minutesToCharge(level,target,prefs.number("capacity",75),power),target);
                }else {chargeSince=0;chargingStatus="No active charging reading";}
            });
        });
    }

    private boolean feed(Location l, long now) {
        return l != null && guidance.fix(now, stamp(l), l.getLatitude(), l.getLongitude(), PositionSource.accuracy(l),
                l.hasSpeed() ? l.getSpeed() : -1, l.hasBearing() ? l.getBearing() : Double.NaN);
    }

    private void onLocationChanged(Location l) {
        // A rough position will do to plan from, but not to guide by.
        boolean precise = fresh(l, SystemClock.elapsedRealtime());
        if (navigating && !precise) return;
        boolean gps = LocationManager.GPS_PROVIDER.equals(l.getProvider());
        long now = SystemClock.elapsedRealtime();
        last = l;
        updateBattery();
        if (planner.observe(l, now, navigating)) {window.refresh();ha.parking(prefs.place("parked"));}
        if (precise && !suggested && dest == null && !navigating) {
            suggested = true;
            Router.Dest suggestion = planner.suggestion(l);
            if(suggestion!=null && prefs.option("autoResume") && l.getAccuracy()<=25 && Prefs.same(suggestion,prefs.place("unfinished"))
                    && !routePending && !routeOnFix && System.currentTimeMillis()-prefs.time("departed")<7200000) {
                pick(suggestion);
                startWhenRouted=true;
            } else if (suggestion != null) window.suggest(suggestion,
                    Prefs.same(suggestion, prefs.place("unfinished")) ? "Resume interrupted trip" : "Frequent trip at this time");
        }
        gpsStatus = String.format(Locale.US, "%s fix, accurate to %.0f m", l.getProvider(), l.getAccuracy());
        boolean moving = l.hasSpeed() && l.getSpeed() > 1.5f;
        if (l.hasBearing() && moving) bearing = l.getBearing();
        hud.setBearing(bearing);

        double lat = l.getLatitude(), lng = l.getLongitude();
        hud.setCar(lat, lng, (float) bearing);
        if (navigating && feed(l, now)) {
            if(prefs.option("resume") && System.currentTimeMillis()-prefs.time("departed")>120000) prefs.mark("departed");
            if (gps && (!l.hasAccuracy() || l.getAccuracy() <= 40f) && driven.size() < 20000) {
                double[] prev = driven.isEmpty() ? null : driven.get(driven.size() - 1);
                if (prev == null || Geo.dist(prev[0], prev[1], lat, lng) >= 20) driven.add(new double[]{lat, lng});
            }
            Nav.Progress p = guidance.progress();
            if (!p.offRoute) {
                // On the route: show the car on the road, pointing along it.
                lat = p.snapLat;
                lng = p.snapLng;
                if (moving || !l.hasSpeed()) bearing = p.snapBearing;
            }
            if (guidance.state() == Guidance.State.ARRIVED) {
                window.setCar(lat, lng, bearing);
                say("You have arrived");
                arrived = true;
                String name = dest == null ? "" : dest.name;
                learnWay();
                endNav();
                Router.Dest continuation = prefs.place("continue");
                if (continuation == null) window.showMessage("You have arrived", name);
                else window.suggest(continuation, "Continue after this stop");
                reportToHa();
                return;
            }
            if (routePending && replacingMissedRoute && !p.offRoute) {
                // Already back on course. Ignore the late response from the detour.
                routeSeq++;
                routePending = false;
                guidance.cancelRequest();
            }
            if ((!routePending || refreshPending) && guidance.needsRoute(now) && now - lastRouteRequest >= 8000) {
                requestRoute(false);
            }
            showProgress(p);
            speakFor(p, l.hasSpeed() ? l.getSpeed() : 0f);
            traffic.warnIncidents(p);
        }
        window.setCar(lat, lng, bearing);
        if (!Region.local) traffic.checkIncidents(l);
        if (routeOnFix && precise && dest != null && !navigating && !routePending) {
            routeOnFix = false;
            Location start = roughStart;
            roughStart = null;
            // The old position was right after all: keep the route worked out from it.
            if (start != null && route != null
                    && Geo.dist(start.getLatitude(), start.getLongitude(), l.getLatitude(), l.getLongitude()) < 100) {
                offer();
                reportToHa();
                return;
            }
            window.showMessage("Finding a route…", dest.name);
            requestRoute(false);
        }
        reportToHa();
    }

    /** Dark or light map, by the setting: fixed, by the sun where the car is, or by the car's own theme. */
    private void applyTheme() {
        int mode = prefs.theme();
        boolean dark;
        if (mode == 0) {
            dark = false;
        } else if (mode == 1) {
            dark = true;
        } else if (mode == 3) {
            dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                    == Configuration.UI_MODE_NIGHT_YES;
        } else if (last != null) {
            dark = Geo.isNight(last.getLatitude(), last.getLongitude(), System.currentTimeMillis());
        } else {
            // No position yet to work the sun out from: go by the clock.
            int hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
            dark = hour < 6 || hour >= 19;
        }
        window.setDark(dark);
    }

    // ------------------------------------------------------------------ search and destination

    @Override
    public void search(String text, int id) {
        final Location near = last;
        final String key = prefs.tomtomKey();
        io.execute(() -> {
            try {
                List<Router.Dest> found = Router.search(text, near, key);
                main.post(() -> window.showResults(id, found, null));
            } catch (Exception e) {
                Log.w(TAG, "Search failed", e);
                main.post(() -> window.showResults(id, null, friendly(e)));
            }
        });
    }

    @Override
    public List<Router.Dest> recents() {
        return prefs.recents();
    }

    @Override
    public void pick(Router.Dest place) {
        fastest = false;
        boolean next=!continuing && Prefs.same(place,prefs.place("continue"));
        boolean resumeLeg=!navigating && Prefs.same(place,prefs.place("unfinished"));
        if (place.stop && navigating && dest!=null) pendingStops.add(0,dest);
        else if(next && !pendingStops.isEmpty()) pendingStops.remove(0);
        else if(!continuing && !resumeLeg) {pendingStops.clear();itinerarySummary="";}
        continuing=false;
        Itinerary.save(prefs,pendingStops,"remainingStops");
        prefs.setPlace("continue",pendingStops.isEmpty()?null:pendingStops.get(0));
        if(next)itinerarySummary="";
        if (navigating) endNav();
        tripTollFree=scenic=false;
        window.refresh();
        linkSeq++;
        startWhenRouted = false;
        dest = place;
        route = null;
        routes = new ArrayList<>();
        if (!"Dropped pin".equals(place.name)) prefs.addRecent(place);
        window.showPlace(place);
        window.showMessage("Finding a route…", place.name);
        requestRoute(false);
    }

    @Override
    public void clearDestination() {
        if (navigating) return;
        routeSeq++;
        routePending = false;
        routeOnFix = false;
        startWhenRouted = false;
        linkSeq++;
        dest = null;
        route = null;
        routes = new ArrayList<>();
        window.clearRoute();
        window.hideBar();
    }

    /** A destination from another app: find it, show the routes, and start guidance if asked to. */
    private void navigateTo(Intent intent) {
        window.expand();
        final boolean start = intent.getBooleanExtra(EXTRA_START, false);
        final String query = intent.getStringExtra(EXTRA_QUERY);
        if (query == null) {
            double lat = intent.getDoubleExtra(EXTRA_LAT, 0), lng = intent.getDoubleExtra(EXTRA_LNG, 0);
            String label = intent.getStringExtra(EXTRA_LABEL);
            String name = label == null || label.isEmpty()
                    ? String.format(Locale.US, "%.5f, %.5f", lat, lng) : label;
            pick(new Router.Dest(name, "", lat, lng));
            startWhenRouted = start;
            return;
        }
        final int seq = ++linkSeq;
        final Location near = last;
        final String key = prefs.tomtomKey();
        window.showMessage("Searching…", query);
        io.execute(() -> {
            try {
                List<Router.Dest> found = Router.search(query, near, key);
                main.post(() -> {
                    if (seq != linkSeq) return;
                    if (found.isEmpty()) {
                        window.showMessage("Couldn't find that place", query);
                        return;
                    }
                    pick(found.get(0));
                    startWhenRouted = start;
                });
            } catch (Exception e) {
                Log.w(TAG, "Search for a handed-over destination failed", e);
                main.post(() -> {
                    if (seq == linkSeq) window.showMessage("Couldn't search for " + query, friendly(e));
                });
            }
        });
    }

    @Override
    public void startNav() {
        if (route == null || dest == null) {
            // "Start" on a failed request: try for the route again.
            if (dest != null && !routePending) {
                window.showMessage("Finding a route…", dest.name);
                requestRoute(false);
            }
            return;
        }
        // From here on, leaving the route is what asks for a new one.
        routeOnFix = false;
        roughStart = null;
        guidance = new Guidance(route);
        planner.begin(dest,last);
        weatherAt=0;
        weatherStatus=prefs.option("weather")?"Updating weather":"Weather disabled";
        weather();
        breakAsked=false;
        declinedSaving=0;
        comparison = TripPlanner.comparison(routes);
        alerted = sentEta = sentNearby = arrived = false;
        if (prefs.option("cacheRoutes") && !route.cached && !route.offline) {
            Nav.Route selected = route;
            Router.Dest goal = dest;
            boolean tolls = tripTollFree || prefs.avoidTolls(), highways = scenic || prefs.avoidHighways();
            io.execute(() -> {
                try { archive.save(selected, goal, tolls, highways); }
                catch (Exception e) { Log.w(TAG, "Route could not be cached", e); }
            });
        }
        navigating = true;
        main.removeCallbacks(gpsWatch);
        main.postDelayed(gpsWatch, 1000);
        usualWay = route.usual;
        driven.clear();
        if (fresh(last, SystemClock.elapsedRealtime())) driven.add(new double[]{last.getLatitude(), last.getLongitude()});
        spokenStep = -1;
        spokenStage = 0;
        main.removeCallbacks(trafficRefresh);
        main.postDelayed(trafficRefresh, TRAFFIC_REFRESH_MS);
        window.showRoute(route, false);   // just the chosen route: the others on offer go
        window.setGuiding(true);
        hud.setRoute(route);
        traffic.follow(route);
        Location l = last;
        if (feed(l, SystemClock.elapsedRealtime())) showProgress(guidance.progress());
        else showStatus();
        say((route.cached ? "Starting saved route to " : "Starting route to ") + dest.name + ". "
                + Geo.duration(lastProgress == null ? route.durationSec : lastProgress.remainSec)
                        .replace(" h ", " hours ").replace("min", "minutes") + ".");
        reportToHa();
    }

    @Override
    public void stopNav() {
        // Ended within sight of the destination: that's still the way to get there.
        Location l = last;
        if (l != null && dest != null && Geo.dist(l.getLatitude(), l.getLongitude(), dest.lat, dest.lng) < 300) {
            learnWay();
        }
        endNav();
        // Back to the overview of the same route, ready to start again.
        if (route != null && dest != null) {
            window.showRoutes(routes, Math.max(0, routes.indexOf(route)), true);
            offer();
        } else {
            window.hideBar();
        }
    }

    @Override
    public void tollsChanged() {
        final String now = prefs.avoidTolls() ? "Avoiding tolls" : "Tolls allowed";
        if (dest == null) {
            window.showMessage(now, "Used for the next route");
            main.postDelayed(() -> {
                if (dest == null) window.hideBar();
            }, 2500);
            return;
        }
        // A route is showing or being followed: work it out again with the new choice.
        if (!navigating) window.showMessage("Finding a route…", now + "  ·  " + dest.name);
        requestRoute(false);
    }

    @Override
    public void chooseRoute(int index) {
        if (navigating || index < 0 || index >= routes.size()) return;
        route = routes.get(index);
        loadAlerts();
        window.showRoutes(routes, index, false);
        offer();
    }

    private void endNav() {
        traffic.follow(null);
        dismissAlternative();
        tripStatus="No trip";
        tripTollFree=scenic=false;
        planner.finish(dest, arrived);
        guideStatus = "Idle";
        window.setSpeed(0, false);
        window.setLanes(null);
        routeSeq++;
        routePending = false;
        navigating = false;
        guidance = null;
        main.removeCallbacks(gpsWatch);
        usualWay = null;
        driven.clear();
        main.removeCallbacks(trafficRefresh);
        window.setGuiding(false);
        hud.setNav(null);
        hud.setRoute(null);
        lastProgress = null;
        reportToHa();
    }

    private void offer() {
        String traffic = !route.traffic ? (prefs.tomtomKey().isEmpty() ? "" : "  ·  no traffic data")
                : route.trafficDelaySec >= 60 ? "  ·  +" + Geo.duration(route.trafficDelaySec) + " traffic"
                : "  ·  live traffic";
        String usual = "";
        if (route.usual != null) {
            usual = "  ·  your usual way";
        } else {
            for (Nav.Route r : routes) {
                if (r.usual == null) continue;
                double slower = r.durationSec - route.durationSec;
                if (slower >= 60) usual = "  ·  usual way +" + Geo.duration(slower) + " today";
            }
        }
        double remaining = route.totalDist - route.resumeAt;
        double seconds = route.cached ? new Nav(route).update(last.getLatitude(), last.getLongitude(), last.getAccuracy(),
                stamp(last), -1, Double.NaN).remainSec : route.durationSec;
        window.showOffer((route.cached || route.offline ? "Offline · " : "") + dest.name,
                (routeOnFix && roughStart != null ? "From the last known position · " : "")
                + (itinerarySummary.isEmpty()?"":itinerarySummary+" · first leg ")+Geo.duration(seconds) + "  ·  " + Geo.distance(remaining)
                + planner.summary(remaining) + "  ·  arrive " + Geo.clock(System.currentTimeMillis() + (long) (seconds * 1000))
                + traffic + (route.hasTolls ? "  ·  tolls" : "") + usual);
    }

    /** Files the way the car went on the journey just finished. */
    private void learnWay() {
        if (!prefs.usualRoutes() || dest == null || driven.size() < 2) return;
        final List<double[]> path = new ArrayList<>(driven);
        final Router.Dest to = dest;
        io.execute(() -> UsualRoutes.get(this).remember(path, to.lat, to.lng, to.name));
    }

    /**
     * Puts the route that follows the usual way first and drops any other that is really the same way.
     *
     * @return the index to choose: the usual way, unless it's a good deal slower today than the best
     */
    private static int withUsual(List<Nav.Route> found, Nav.Route usual) {
        if (usual == null) return 0;
        Nav.Route best = found.isEmpty() ? null : found.get(0);
        for (int i = found.size() - 1; i >= 0; i--) {
            Nav.Route r = found.get(i);
            double[][] a = thinned(r), b = thinned(usual);
            if (UsualRoutes.overlap(a[0], a[1], usual.lat, usual.lng) > 0.9
                    && UsualRoutes.overlap(b[0], b[1], r.lat, r.lng) > 0.9) {
                found.remove(i);
            }
        }
        found.add(0, usual);
        if (best == null || best == usual || !found.contains(best)) return 0;
        double margin = Math.max(300, best.durationSec * 0.2);
        return usual.durationSec > best.durationSec + margin ? found.indexOf(best) : 0;
    }

    /** About one point every 100 m of a route's line, enough to compare two routes. */
    private static double[][] thinned(Nav.Route r) {
        List<double[]> pts = new ArrayList<>();
        double lastAt = -1e9;
        for (int i = 0; i < r.lat.length; i++) {
            if (r.cum[i] - lastAt >= 100 || i == r.lat.length - 1) {
                pts.add(new double[]{r.lat[i], r.lng[i]});
                lastAt = r.cum[i];
            }
        }
        double[][] out = new double[2][pts.size()];
        for (int i = 0; i < pts.size(); i++) {
            out[0][i] = pts.get(i)[0];
            out[1][i] = pts.get(i)[1];
        }
        return out;
    }

    // ------------------------------------------------------------------ routes

    private boolean previewSaved(int seq, Location from, Router.Dest to, boolean tolls, boolean highways) {
        if (!prefs.option("cacheRoutes") || from.getAccuracy() > 25) return false;
        Nav.Route saved = archive.find(from.getLatitude(), from.getLongitude(), to, tolls, highways);
        if (saved == null) return false;
        main.post(() -> {
            if (seq != routeSeq) return;
            startWhenRouted = false;
            onRoute(java.util.Collections.singletonList(saved), false, 0);
        });
        return true;
    }

    /** @param refresh a routine re-check for traffic while driving, rather than a new or changed journey */
    private void requestRoute(boolean refresh) {
        final Router.Dest to = dest;
        final Location from = last;
        if (to == null) return;
        boolean precise = fresh(from, SystemClock.elapsedRealtime());
        if (navigating && !precise) {
            guidance.tick(SystemClock.elapsedRealtime());
            showStatus();
            return;
        }
        if (from == null) {
            // A result requested for a previous destination must not start this trip.
            routeSeq++;
            routePending = false;
            routeOnFix = true;
            window.showOffer("Waiting for GPS", hasLocationPermission()
                    ? "Tap Start once the car has a position." : "Allow location in the Car Maps app first.");
            return;
        }
        // From an old or rough position: plan now, and check again once there is a good one.
        routeOnFix = !precise;
        roughStart = precise ? null : from;
        final int seq = ++routeSeq;
        dismissAlternative();
        final boolean tolls = tripTollFree || prefs.avoidTolls(), highways = scenic || prefs.avoidHighways();
        final String key = prefs.tomtomKey();
        // Before setting off, ask for a couple of other routes to choose between.
        final int others = !navigating && !refresh ? 2 : 0;
        // The way the driver usually goes: looked up before setting off; while driving, the rest of the
        // one being followed, as long as the car is still on it.
        Nav.Way way = null;
        if (!Region.local && prefs.usualRoutes() && !scenic && !tripTollFree) {
            if (!navigating) {
                way = UsualRoutes.get(this).find(from.getLatitude(), from.getLongitude(), to.lat, to.lng);
            } else if (usualWay != null) {
                way = UsualRoutes.rest(usualWay, from.getLatitude(), from.getLongitude());
                if (way == null) usualWay = null;   // gone another way: the router's choice from here
            }
        }
        final Nav.Way along = way;
        final boolean driving = navigating;
        final Nav.Route currentRoute = route;
        final Nav.Progress atRequest = lastProgress;
        routePending = true;
        refreshPending = refresh;
        lastRouteRequest = SystemClock.elapsedRealtime();
        replacingMissedRoute = navigating && !refresh && guidance.offRoute();
        if (navigating && !refresh) guidance.requested(lastRouteRequest);
        io.execute(() -> {
            if (Region.local) Region.load(getFilesDir());
            if (!driving && prefs.option("preferSaved") && previewSaved(seq, from, to, tolls, highways)) return;
            try {
                Nav.Route usual = null;
                if (along != null && !refresh) {
                    try {
                        usual = Router.find(from, to, tolls, highways, key, 0, along).get(0);
                        usual.usual = along;
                        // Much longer than the way itself means the router looped round to meet a point.
                        double wayLength = UsualRoutes.length(along.lat, along.lng);
                        if (usual.totalDist > wayLength * 1.25 + 500) {
                            Log.w(TAG, "Usual route came back too long: " + usual.totalDist + " m for " + wayLength);
                            usual = null;
                        }
                    } catch (Exception e) {
                        Log.w(TAG, "Usual route failed", e);
                    }
                }
                final List<Nav.Route> found = new ArrayList<>();
                // While driving, the usual way is the only route wanted, if there is one.
                if (usual == null || !driving) found.addAll(Router.find(from, to, tolls, highways, key, others));
                if (refresh) {
                    final Nav.Route best = found.get(TripPlanner.quickest(found));
                    best.samePath = DriveLogic.sameRoad(currentRoute, atRequest, best);
                    final Nav.Route current = best.traffic && !best.samePath && atRequest != null
                            ? timeNow(currentRoute, atRequest, from, to, tolls, highways, key) : null;
                    main.post(() -> {
                        if (seq == routeSeq) onRefresh(best, current);
                    });
                    return;
                }
                final int chosen = withUsual(found, usual);
                main.post(() -> {
                    if (seq == routeSeq) onRoute(found, false, chosen);
                });
            } catch (Exception e) {
                Log.w(TAG, "Route failed", e);
                if (!driving && previewSaved(seq, from, to, tolls, highways)) return;
                main.post(() -> {
                    if (seq != routeSeq) return;
                    routePending = false;
                    startWhenRouted = false;
                    if (navigating && !refresh) {
                        guidance.requestFailed(SystemClock.elapsedRealtime());
                        if (guidance.offRoute()) showStatus();
                    }
                    if (!navigating) window.showOffer("Couldn't get a route", friendly(e) + " Tap Start to try again.");
                });
            }
        });
    }

    /** The rest of the way being followed, timed with the traffic there is now; null if that can't be had. */
    private static Nav.Route timeNow(Nav.Route route, Nav.Progress p, Location from, Router.Dest to,
                                     boolean tolls, boolean highways, String key) {
        try {
            Nav.Route r = Router.find(from, to, tolls, highways, key, 0, DriveLogic.rest(route, p)).get(0);
            if (!r.traffic || !DriveLogic.sameRoad(route, p, r)) return null;
            r.samePath = true;
            return r;
        } catch (Exception e) {
            Log.w(TAG, "Couldn't time the current route", e);
            return null;
        }
    }

    /**
     * A traffic re-check came back while driving. Keeps the time on the current way up to date, and
     * offers (or, by the setting, takes) the quicker way if it saves enough.
     *
     * @param current the way being followed with today's traffic, or null if it is the best one or unknown
     */
    private void onRefresh(Nav.Route best, Nav.Route current) {
        routePending = false;
        // A re-check that had to fall back to the router without traffic tells us nothing new, and one
        // that arrives after the car has left the route is already out of date.
        if (!navigating || !best.traffic || guidance.state() != Guidance.State.TRACKING) return;
        Nav.Route same = best.samePath ? best : current;
        if (same != null) {
            same.usual = route.usual;
            onRoute(java.util.Collections.singletonList(same), true, 0);
        }
        if (best.samePath || guidance.state() != Guidance.State.TRACKING
                || !DriveLogic.worthOffering(lastProgress, current, best, prefs.number("saving", 3))) return;
        double saved = DriveLogic.saving(lastProgress, current, best);
        String message = Geo.duration(saved) + (best.hasTolls ? " · tolls" : "");
        if (prefs.option("autoSwitch")) {
            usualWay = null;
            onRoute(java.util.Collections.singletonList(best), true, 0);
            say("Taking a faster route. It saves " + spokenTime(saved) + ".");
            return;
        }
        if (declinedSaving > 0 && saved < declinedSaving + 180) return;
        alternative = best;
        alternativeAt = SystemClock.elapsedRealtime();
        offeredSaving = saved;
        window.proposal("Save " + message, this::acceptAlternative, this::declineAlternative);
        // Always spoken: the offer is easy to miss on the map, and only stands for a short while.
        say("There's a faster route, saving " + spokenTime(saved) + (best.hasTolls ? ", with tolls" : "") + ". Switch routes?");
        main.postDelayed(() -> { if (alternative == best) dismissAlternative(); }, 45000);
    }

    private static String spokenTime(double seconds) {
        return Geo.duration(seconds).replace(" h ", " hours ").replace("min", "minutes");
    }

    private void onRoute(List<Nav.Route> all, boolean refresh, int chosen) {
        if (fastest && !navigating) chosen = TripPlanner.quickest(all);
        Nav.Route found = all.get(navigating ? 0 : chosen);
        routePending = false;
        routeStatus = found.offline ? "Local road network" : found.cached ? "Offline route · no live traffic" : found.traffic ? "TomTom · live traffic" : "Valhalla · no traffic";
        route = found;
        loadAlerts();
        if (!navigating) {
            routes = all;
            window.showRoutes(all, chosen, true);
            offer();
            if (startWhenRouted) {
                startWhenRouted = false;
                startNav();
            }
            return;
        }
        if (found.usual != null) usualWay = found.usual;
        routes = new ArrayList<>();
        routes.add(found);
        // A new route while driving: carry straight on with it.
        guidance = new Guidance(found);
        int stage = spokenStage;
        spokenStep = -1;
        spokenStage = 0;
        window.showRoute(found, false);
        hud.setRoute(found);
        traffic.follow(route);
        Location l = last;
        if (feed(l, SystemClock.elapsedRealtime())) {
            Nav.Progress p = guidance.progress();
            // The same turn is still coming up on the re-checked route: don't announce it a second time.
            if (refresh && !p.spoken.isEmpty() && p.spoken.equals(spokenText)) {
                spokenStep = p.stepIndex + 1;
                spokenStage = stage;
            }
            showProgress(p);
        } else showStatus();
    }

    private void showStatus() {
        dismissAlternative();
        if (alerts!=null) alerts.reset();
        Guidance.State state = guidance.state();
        guideStatus = state.title;
        if (state == Guidance.State.LOST) gpsStatus = state.title;
        window.setSpeed(0, false);
        window.setLanes(null);
        lastProgress = null;
        hud.setStatus(state);
        window.showTurn(null, state.title, state.detail);
    }

    private void showProgress(Nav.Progress p) {
        if (p.offRoute) {
            showStatus();
            return;
        }
        Location l = last;
        float kmh = l != null && l.hasSpeed() ? l.getSpeed() * 3.6f : 0f;
        p.over = p.speedLimit > 0 && kmh > p.speedLimit + 3;
        window.setSpeed(p.speedLimit, p.over);
        window.setLanes(p.lanes);
        tripStatus=planner.dashboard();
        if(!breakAsked && prefs.option("alerts") && planner.elapsed()>=7200000) {
            breakAsked=true; say("Two hours on this trip. Ask for a coffee stop when convenient.");
        }
        weather();
        window.adapt(p);
        if (alerts!=null) {
            long now=SystemClock.elapsedRealtime();
            p.alert=alerts.check(p,now,prefs.option("cameras"),prefs.option("speedWarn"));
            if (prefs.option("alertSound") && alerts.speak(p.alert,now)) say(p.alert);
        }
        int drop=DriveLogic.reduction(route,p);
        if (drop!=0 && prefs.option("speedWarn")) {
            String warning="Limit drops to "+drop+" km/h";
            if (p.alert.isEmpty()) p.alert=warning;
            if (drop!=lastReduction && prefs.option("alertSound")) say(warning);
        }
        lastReduction=drop;
        if (prefs.option("ev")) p.energy=planner.shortCharge(p.remainDist);
        hud.setNav(p);
        lastProgress = p;
        guideStatus = "Tracking · " + Math.round(p.offBy) + " m from route";
        if (p.distToManeuver>500 && prefs.option("ev") && prefs.option("alerts") && !alerted && p.remainDist > planner.reserveKm()*1000) {
            alerted = true;
            say("Arrival charge below reserve. Ask for a charger on the way.");
        }
        Router.Dest home = prefs.place("home");
        if (prefs.option("homeEvents") && home != null && Geo.dist(home.lat, home.lng, dest.lat, dest.lng) < 75) {
            if (!sentEta && p.remainSec <= 600 && p.remainSec >= 480) sentEta = ha.event("eta", (int)Math.ceil(p.remainSec/60));
            if (!sentNearby && p.remainDist < 150 && last.getAccuracy() <= 20
                    && Geo.dist(home.lat, home.lng, last.getLatitude(), last.getLongitude()) < 150) {
                sentNearby = ha.event("near_home", (int)Math.ceil(p.remainSec/60));
            }
        }
        String title = Geo.distance(p.distToManeuver) + "  ·  " + p.text;
        String sub = Geo.clock(p.eta) + " arrival  ·  " + Geo.duration(p.remainSec) + "  ·  " + Geo.distance(p.remainDist);
        window.showTurn(Maneuvers.of(p.maneuver), title, (p.alert.isEmpty() ? "" : p.alert+" · ")+(route.cached || route.offline ? "Offline · " : "") + sub + planner.summary(p.remainDist));
    }

    // ------------------------------------------------------------------ Home Assistant

    private void reportToHa() {
        if (ha != null) ha.report(last, trip());
    }

    /** The trip as the Car Maps integration reads it. */
    private org.json.JSONObject trip() {
        org.json.JSONObject t = new org.json.JSONObject();
        try {
            t.put("active", navigating);
            if (navigating) t.put("state", guidance.state().name());
            if (dest != null && navigating) {
                t.put("destination", dest.name).put("latitude", dest.lat).put("longitude", dest.lng);
                Nav.Progress p = lastProgress;
                if (p != null && !p.offRoute) {
                    t.put("arrival", p.eta / 1000).put("distance", Math.round(p.remainDist))
                            .put("duration", Math.round(p.remainSec)).put("next", p.text);
                }
            }
        } catch (org.json.JSONException ignored) {
            // Only from NaN or infinite numbers: send what there is.
        }
        return t;
    }

    @Override
    public void haNavigate(String query, double lat, double lng, String name, boolean start) {
        if (navigating) endNav();   // a new destination from home replaces the trip
        Intent go = new Intent().putExtra(EXTRA_START, start).putExtra(EXTRA_LABEL, name);
        if (query != null) go.putExtra(EXTRA_QUERY, query);
        else go.putExtra(EXTRA_LAT, lat).putExtra(EXTRA_LNG, lng);
        navigateTo(go);
    }

    @Override
    public void haStop() {
        if (navigating) endNav();
        clearDestination();
    }

    private static String friendly(Exception e) {
        if (e instanceof java.net.UnknownHostException || e instanceof java.net.SocketTimeoutException
                || e instanceof java.net.ConnectException) {
            return "No internet connection.";
        }
        String m = e.getMessage();
        return m == null || m.isEmpty() ? "Something went wrong." : m;
    }

    // ------------------------------------------------------------------ speech

    private void say(String text) {
        if (speaker != null && prefs.voice() && System.currentTimeMillis()>=prefs.time("quietUntil")) speaker.say(text);
    }

    /** An early prompt well before each turn, and a final one just before it. */
    private void speakFor(Nav.Progress p, float speed) {
        if (p.offRoute || p.spoken.isEmpty()) return;
        int turn = p.stepIndex + 1;
        if (turn != spokenStep) {
            spokenStep = turn;
            spokenStage = 0;
        }
        spokenText = p.spoken;
        double finalAt = Math.max(60, speed * 6);          // about six seconds out
        int detail=prefs.number("speech",1);
        double earlyAt = detail==2 ? Math.max(700,speed*36) : Math.max(350,speed*22);        // about twenty seconds out
        if (spokenStage < 2 && p.distToManeuver <= finalAt) {
            // Only the confirmed arrival path should announce arrival.
            if ("DESTINATION".equals(p.maneuver)) return;
            spokenStage = 2;
            say(p.spoken+(detail==2 && !p.following.isEmpty()?". Then "+p.following:""));
        } else if (detail>0 && spokenStage < 1 && p.distToManeuver <= earlyAt && p.distToManeuver > finalAt * 1.8) {
            spokenStage = 1;
            say("In " + Geo.spokenDistance(p.distToManeuver) + ", " + lowerFirst(p.spoken));
        }
    }

    private static String lowerFirst(String s) {
        return s.isEmpty() ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }
}
