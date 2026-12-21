package com.carmaps;

import android.location.Location;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Bound the number of network requests. Check road travel time for at most three candidates. */
final class StopFinder {
    private record Candidate(Router.Dest stop, double extra) {}

    static List<Router.Dest> find(boolean charging, Nav.Route route, Nav.Progress p, Location from,
                                  Router.Dest destination, double rangeKm, Prefs prefs) throws Exception {
        double lookAhead = charging ? Math.min(150000, rangeKm * 800) : 10000;
        double target = Math.min(route.totalDist, p.along + lookAhead);
        int i = Math.max(0, p.segment);
        while (i + 2 < route.cum.length && route.cum[i+1] < target) i++;
        double part = Math.max(0, Math.min(1, (target-route.cum[i])/Math.max(1,route.cum[i+1]-route.cum[i])));
        Location near = new Location(from);
        near.setLatitude(route.lat[i]+part*(route.lat[i+1]-route.lat[i]));
        near.setLongitude(route.lng[i]+part*(route.lng[i+1]-route.lng[i]));
        String key = prefs.tomtomKey();
        boolean tolls = prefs.avoidTolls(), highways = prefs.avoidHighways();
        List<Router.Dest> places = Router.search(charging ? "EV charging station" : "restaurant", near, key);
        List<Candidate> ranked = new ArrayList<>();
        int count = 0;
        for (Router.Dest d : places) {
            double[] at = Nav.offsetOf(route,d.lat,d.lng);
            if (at[0] < p.along || at[1] > 5000 || at[0] - p.along > rangeKm * 1000) continue;
            if (++count > 3 || Thread.currentThread().isInterrupted()) break;
            try {
                Nav.Route first = Router.find(from,d,tolls,highways,key,0).get(0);
                if (first.totalDist > rangeKm*1000) continue;
                Location stop = new Location(near);
                stop.setLatitude(d.lat);
                stop.setLongitude(d.lng);
                Nav.Route rest = Router.find(stop,destination,tolls,highways,key,0).get(0);
                double extra = Math.max(0, first.durationSec + rest.durationSec - p.remainSec);
                d.distance = Geo.distance(first.totalDist) + " · +" + (int)Math.ceil(extra / 60) + " min";
                d.stop = true;
                ranked.add(new Candidate(d, extra));
            } catch (Exception ignored) { /* Skip unreachable places. */ }
        }
        ranked.sort(Comparator.comparingDouble(Candidate::extra));
        List<Router.Dest> result = new ArrayList<>();
        for (Candidate c : ranked) result.add(c.stop);
        return result;
    }
}
