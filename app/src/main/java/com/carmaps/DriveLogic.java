package com.carmaps;

import java.util.*;

/** Calculations shared by guidance, the HUD and replay tests. */
final class DriveLogic {
    static int zoom(double metres, int kmh) {
        if (metres <= 160) return 18;
        if (metres <= 550) return 17;
        if (kmh >= 85 && metres >= 2500) return 14;
        if (kmh >= 65 || metres > 1400) return 15;
        return 16;
    }

    static int reduction(Nav.Route r, Nav.Progress p) {
        if (p.speedLimit <= 0) return 0;
        double horizon = Math.max(180, p.speedKmh * 4);
        for (double[] limit : r.limits) {
            double ahead = limit[0] - p.along;
            if (ahead > 0 && ahead <= horizon && limit[2] > 0 && limit[2] < p.speedLimit)
                return (int)limit[2];
        }
        return 0;
    }

    /**
     * Seconds the candidate saves. The way being followed must be timed with the same traffic: the
     * time left in guidance dates from before any new jam, so it is only used when nothing better came.
     */
    static double saving(Nav.Progress p, Nav.Route current, Nav.Route candidate) {
        return (current != null ? current.durationSec : p.remainSec) - candidate.durationSec;
    }

    static boolean worthOffering(Nav.Progress p, Nav.Route current, Nav.Route candidate, int minutes) {
        return p != null && !p.offRoute && candidate.traffic && saving(p, current, candidate) >= minutes * 60;
    }

    /** What is left of the route being followed, to ask the router how long that very way takes now. */
    static Nav.Way rest(Nav.Route r, Nav.Progress p) {
        int first = Math.min(r.lat.length - 1, p.segment + 1), n = r.lat.length - first;
        Nav.Way w = new Nav.Way();
        w.lat = new double[n + 1];
        w.lng = new double[n + 1];
        w.lat[0] = p.snapLat;
        w.lng[0] = p.snapLng;
        System.arraycopy(r.lat, first, w.lat, 1, n);
        System.arraycopy(r.lng, first, w.lng, 1, n);
        w.toLat = w.lat[n];
        w.toLng = w.lng[n];
        return w;
    }

    record Point(double lat, double lon) {}
    static Point at(Nav.Route r, double distance) {
        double at = Math.min(r.totalDist, Math.max(0,distance));
        int j = Arrays.binarySearch(r.cum, at);
        if (j < 0) j = -j-1;
        j = Math.min(r.lat.length-1,Math.max(1,j));
        double t = (at-r.cum[j-1])/Math.max(0.001,r.cum[j]-r.cum[j-1]);
        return new Point(r.lat[j-1]+t*(r.lat[j]-r.lat[j-1]), r.lng[j-1]+t*(r.lng[j]-r.lng[j-1]));
    }

    /** Compare geometry in both directions, ignoring small differences at the moving origin. */
    static boolean sameRoad(Nav.Route old, Nav.Progress p, Nav.Route next) {
        if (p == null || Math.abs(next.totalDist - p.remainDist) > Math.max(300,p.remainDist*.05)) return false;
        return follows(old,p.along,next) && follows(next,0,old);
    }
    private static boolean follows(Nav.Route a, double from, Nav.Route b) {
        double step = Math.max(100,(a.totalDist-from)/60);
        for (double m=from+100;m<a.totalDist;m+=step) {
            Point loc=at(a,m);
            if (Nav.offsetOf(b,loc.lat,loc.lon)[1]>60) return false;
        }
        return true;
    }

    static final class Section {
        private long start=-1, last=-1;
        private double distance;
        void reset() { start=last=-1; distance=0; }
        void sample(long ms, double along, double entry, double exit) {
            if (along<entry || along>=exit || (last>=0 && (ms-last>5000 || ms<=last))) reset();
            if (along<entry || along>=exit) return;
            if (start<0) { start=ms; distance=along; }
            last=ms; latest=along;
        }
        int average() {
            return last-start<3000 ? -1 : (int)Math.round(3600*(latest-distance)/(last-start));
        }
        private double latest;
    }

    static double kWh(double km, double consumption) { return km*consumption/100; }
    static int minutesToCharge(double battery, double target, double capacity, double kw) {
        return kw<=0 ? -1 : (int)Math.ceil(Math.max(0,target-battery)*capacity*.6/kw);
    }
    static double price(double km, double consumption, int cents, double tolls) {
        return kWh(km,consumption)*cents/100 + tolls;
    }
}
