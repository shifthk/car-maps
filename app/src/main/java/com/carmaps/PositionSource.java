package com.carmaps;

import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.util.function.Consumer;

/** Accept only fresh, ordered fixes. Prefer satellite readings over network positions. */
final class PositionSource implements LocationListener {
    private final LocationManager locations;
    private final Consumer<Location> consumer;
    private boolean listening;
    private Location last;
    private long lastGpsAt;

    PositionSource(LocationManager locations, Consumer<Location> consumer) {
        this.locations = locations;
        this.consumer = consumer;
    }

    void close() {
        if (listening) locations.removeUpdates(this);
        listening = false;
    }

    String start() {
        StringBuilder used = new StringBuilder();
        for (String provider : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, "fused"}) {
            try {
                if (!locations.getAllProviders().contains(provider)) continue;
                locations.requestLocationUpdates(provider, 1000L, 0f, this, Looper.getMainLooper());
                used.append(used.length() > 0 ? ", " : "").append(provider);
                Location known = locations.getLastKnownLocation(provider);
                if (fresh(known, SystemClock.elapsedRealtime()) && (last == null || stamp(known) > stamp(last))) last = known;
            } catch (RuntimeException e) {
                Log.w("PositionSource", "Provider " + provider + " unavailable", e);
            }
        }
        listening = used.length() > 0;

        if (last != null) consumer.accept(last);
        return listening ? "Waiting for a position (" + used + ")" : "This device offers no location source";
    }

    boolean listening() { return listening; }

    static long stamp(Location l) {
        return l.getElapsedRealtimeNanos() / 1_000_000L;
    }

    static boolean fresh(Location l, long now) {
        return l != null && Guidance.usable(now, stamp(l), l.getAccuracy());
    }

    @Override
    public void onLocationChanged(Location l) {
        if (!listening) return;
        boolean gps = LocationManager.GPS_PROVIDER.equals(l.getProvider());
        long now = SystemClock.elapsedRealtime();
        if (!fresh(l, now) || (last != null && stamp(l) <= stamp(last))) return;
        // Once the satellites are giving positions, ignore the rougher network ones.
        if (gps) lastGpsAt = stamp(l);
        else if (lastGpsAt != 0 && now - lastGpsAt < 10000) return;
        last = l;
        consumer.accept(l);
    }

    @Override
    public void onStatusChanged(String provider, int status, Bundle extras) {
        // needed on older Android versions, where this method has no default
    }

    @Override
    public void onProviderEnabled(String provider) {
    }

    @Override
    public void onProviderDisabled(String provider) {
    }
}
