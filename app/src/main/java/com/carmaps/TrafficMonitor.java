package com.carmaps;

import android.location.Location;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

/** Owns incident queries, road matching and once-per-incident warnings. */
final class TrafficMonitor {
    private final Prefs prefs;
    private final MapWindow window;
    private final Handler main;
    private final ExecutorService io;
    private final Consumer<String> speak;
    private Nav.Route route;
    private boolean closed;
    /** Incidents are asked for again after this long, or sooner once the car has moved this far. */
    private static final long INCIDENT_GAP_MS = 10 * 60 * 1000;
    private static final double INCIDENT_MOVE_M = 12000;
    private List<Router.Incident> incidents = new ArrayList<>();
    private final HashSet<String> warned = new HashSet<>();
    private boolean incidentPending;
    private long incidentsAt;
    private double incidentLat, incidentLng;


    TrafficMonitor(Prefs prefs, MapWindow window, Handler main, ExecutorService io, Consumer<String> speak) {
        this.prefs = prefs;
        this.window = window;
        this.main = main;
        this.io = io;
        this.speak = speak;
    }

    void follow(Nav.Route route) {
        this.route = route;
        matchIncidents();
    }

    void close() { closed = true; }

    /** Fetches TomTom's incidents around the car now and then, while the map is in use. */
    void checkIncidents(Location l) {
        final String key = prefs.tomtomKey();
        if (key.isEmpty() || !prefs.incidents()) {
            if (!incidents.isEmpty()) {
                incidents = new ArrayList<>();
                window.setIncidents(incidents);
            }
            return;
        }
        if (incidentPending || (window.isCollapsed() && route == null)) return;
        long now = SystemClock.elapsedRealtime();
        final double lat = l.getLatitude(), lng = l.getLongitude();
        if (incidentsAt != 0) {
            long age = now - incidentsAt;
            boolean moved = Geo.dist(incidentLat, incidentLng, lat, lng) > INCIDENT_MOVE_M;
            if (age < 60000 || (age < INCIDENT_GAP_MS && !moved)) return;
        }
        incidentPending = true;
        incidentsAt = now;
        incidentLat = lat;
        incidentLng = lng;
        io.execute(() -> {
            try {
                final List<Router.Incident> found = Router.incidents(lat, lng, key);
                main.post(() -> {
                    incidentPending = false;
                    if (closed || !prefs.incidents() || !prefs.tomtomKey().equals(key)) return;
                    incidents = found;
                    window.setIncidents(found);
                    matchIncidents();
                });
            } catch (Exception e) {
                Log.w("TrafficMonitor", "Incidents failed: " + e.getMessage());
                main.post(() -> incidentPending = false);
            }
        });
    }

    /** Works out which incidents lie on the route being followed, and how far along it. */
    private void matchIncidents() {
        Nav.Route r = route;
        for (Router.Incident inc : incidents) {
            inc.routeDist = -1;
            if (r == null || inc.line.length < 2) continue;
            double[] start = Nav.offsetOf(r, inc.line[0], inc.line[1]);
            boolean startOn = start[1] < 30;
            if (inc.line.length >= 4) {
                double[] end = Nav.offsetOf(r, inc.line[2], inc.line[3]);
                boolean endOn = end[1] < 30;
                // It runs the opposite way to the route: it is on the other side of the road.
                if (startOn && endOn && start[0] > end[0] + 20) continue;
                if (!startOn && endOn) inc.routeDist = end[0];
            }
            if (startOn) inc.routeDist = start[0];
        }
    }

    /** Says once, a couple of kilometres out, that there is something on the route ahead. */
    String ahead(Nav.Progress p) {
        Router.Incident closest=null;
        for (Router.Incident i:incidents) if(i.routeDist>=p.along && (closest==null || i.routeDist<closest.routeDist)) closest=i;
        return closest==null?"No matching incident in the latest nearby data.":
            Router.incidentName(closest.category)+" in "+Geo.distance(closest.routeDist-p.along)+".";
    }

    void warnIncidents(Nav.Progress p) {
        if (p.offRoute) return;
        for (Router.Incident inc : incidents) {
            if (inc.routeDist < 0 || warned.contains(inc.id)) continue;
            double ahead = inc.routeDist - p.along;
            if (ahead > 150 && ahead < 3000) {
                if (warned.size() > 500) warned.clear();
                warned.add(inc.id);
                speak.accept(Router.incidentName(inc.category) + " ahead, in " + Geo.spokenDistance(ahead));
            }
        }
    }
}
