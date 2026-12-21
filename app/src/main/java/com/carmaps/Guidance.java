package com.carmaps;

/** One route's guidance state, driven by monotonic milliseconds in the car and in replay. */
final class Guidance {
    static final long STALE_MS = 10_000;
    enum State {
        TRACKING("", ""), CHECKING("Off route", "Checking position"),
        REROUTING("Rerouting", "Finding a new route"),
        RETRY("Route unavailable", "Retrying automatically"),
        LOST("GPS lost", "Waiting for a reliable position"),
        ARRIVED("Arrived", "You have arrived");

        final String title, detail;
        State(String title, String detail) {
            this.title = title;
            this.detail = detail;
        }
    }

    private final Nav nav;
    private long lastFix = -1, nearSince = -1, parkingSince = -1, retryAt;
    /** Slowly moving about right by the destination, on the road or off it. */
    private boolean parking;
    private int misses;
    private boolean failed, pending;
    private int failureCount;
    private Nav.Progress progress;
    private double lastSpeed;
    private long integratedAt;
    private double coast;
    void wheelSpeed(long now,double speed) {
        if (lastFix<0 || now<=integratedAt || now-lastFix>=STALE_MS || speed<0 || speed>85 || !Double.isFinite(speed))return;
        coast+=(now-integratedAt)*(speed+Math.max(0,lastSpeed))/2000.0;
        lastSpeed=speed;
        integratedAt=now;
    }
    private State state = State.LOST;

    Guidance(Nav.Route route) {
        nav = new Nav(route);
    }

    static boolean usable(long now, long time, float accuracy) {
        return time >= 0 && now >= time && now - time < STALE_MS && accuracy > 0 && accuracy <= 50;
    }

    State state() { return state; }
    Nav.Progress progress() { return progress; }
    // Display only. Never advance a turn, trigger arrival or report a synthetic position.
    int estimatedTurnMetres(long now) {
        long age = now - lastFix;
        if (state != State.TRACKING || age < 3000 || age >= STALE_MS || (lastSpeed < 2 && coast<=0)) return -1;
        return (int) Math.max(0, progress.distToManeuver - coast - Math.max(0,lastSpeed) * (now-integratedAt) / 1000.0);
    }
    boolean offRoute() { return misses > 0; }

    void tick(long now) {
        if (lastFix >= 0 && now - lastFix >= STALE_MS && state != State.ARRIVED) {
            state = State.LOST;
            progress = null;
            nearSince = parkingSince = -1;
            parking = false;
            misses = 0;
        }
    }

    boolean fix(long now, long time, double lat, double lng, float accuracy, double speed, double heading) {
        tick(now);
        if (time <= lastFix || !usable(now, time, accuracy) || state == State.ARRIVED) return false;
        if (time - lastFix > 3000) nearSince = parkingSince = -1;
        lastFix = time;
        progress = nav.update(lat, lng, accuracy, time, speed, heading);
        integratedAt=time;
        coast=0;
        lastSpeed = speed;
        progress.speedKmh = speed < 0 ? -1 : (int) Math.round(speed * 3.6);
        progress.cruise = progress.speedKmh >= 85 && progress.distToManeuver > 1500;
        Nav.Route r = nav.route();
        int end = r.lat.length - 1;
        // Use the road endpoint, since a destination pin can be inside a building.
        double toEnd = Geo.dist(lat, lng, r.lat[end], r.lng[end]);
        // Pulling into a car park or drive takes the car off the road, and buildings spoil the reading:
        // near the end and at walking pace for a few seconds is arriving, not a wrong turn.
        boolean slow = speed >= 0 && speed < 3;
        boolean lastBit = progress.remainDist < 60;
        parking = slow && lastBit && toEnd < 60;
        if (slow && lastBit && toEnd < 40 && (progress.offBy > 20 || progress.remainDist < 35)) {
            if (parkingSince < 0) parkingSince = time;
            if (time - parkingSince >= 4000) {
                misses = 0;
                state = State.ARRIVED;
                return true;
            }
        } else {
            parkingSince = -1;
        }
        if (progress.offRoute) {
            nearSince = -1;
            misses++;
            state = pending ? State.REROUTING : failed ? State.RETRY : State.CHECKING;
            return true;
        }
        misses = 0;
        failed = false;
        failureCount = 0;
        state = State.TRACKING;
        if (progress.remainDist < 35 && accuracy <= 20 && progress.offBy <= 20
                && toEnd < 35) {
            if (nearSince < 0) nearSince = time;
            if (time - nearSince >= 1000) state = State.ARRIVED;
        } else {
            nearSince = -1;
        }
        return true;
    }

    boolean needsRoute(long now) {
        return misses >= 3 && !parking && !pending && now >= retryAt && state != State.LOST;
    }

    void requested(long now) {
        pending = true;
        retryAt = now + 8000;
        if (offRoute()) state = State.REROUTING;
    }

    void cancelRequest() { pending = false; }

    void requestFailed(long now) {
        pending = false;
        if (offRoute()) {
            failed = true;
            state = State.RETRY;
            retryAt = now + Math.min(60_000, 8000L << Math.min(3, failureCount++));
        }
    }
}
