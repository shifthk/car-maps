package com.carmaps;

import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.util.function.Consumer;

/**
 * Passes on recent, ordered fixes, satellite readings before network positions. Rough ones come through
 * only while there is nothing better; {@link #fresh} tells which are good enough to guide by.
 */
final class PositionSource implements LocationListener {
    private final LocationManager locations;
    private final Consumer<Location> consumer;
    private boolean listening;
    private Location last;
    private long lastGpsAt, lastPreciseAt;
    private Location known;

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
                Location before = locations.getLastKnownLocation(provider);
                if (before == null) continue;
                if (known == null || stamp(before) > stamp(known)) known = before;
                if (fresh(before, SystemClock.elapsedRealtime()) && (last == null || stamp(before) > stamp(last))) last = before;
            } catch (RuntimeException e) {
                Log.w("PositionSource", "Provider " + provider + " unavailable", e);
            }
        }
        listening = used.length() > 0;

        if (last != null) consumer.accept(last);
        return listening ? "Waiting for a position (" + used + ")" : "This device offers no location source";
    }

    boolean listening() { return listening; }

    /** Where the car was when {@link #start} was called, however long ago that was; may be null. */
    Location lastKnown() { return known; }

    /** Metres; a middling value when the car doesn't say. */
    static float accuracy(Location l) {
        return l.hasAccuracy() && l.getAccuracy() > 0 ? l.getAccuracy() : 20f;
    }

    static long stamp(Location l) {
        return l.getElapsedRealtimeNanos() / 1_000_000L;
    }

    static boolean fresh(Location l, long now) {
        return l != null && Guidance.usable(now, stamp(l), accuracy(l));
    }

    @Override
    public void onLocationChanged(Location l) {
        if (!listening) return;
        boolean gps = LocationManager.GPS_PROVIDER.equals(l.getProvider());
        long now = SystemClock.elapsedRealtime();
        long age = now - stamp(l);
        if (age < 0 || age >= Guidance.STALE_MS || (last != null && stamp(l) <= stamp(last))) return;
        boolean precise = fresh(l, now);
        if (!precise && lastPreciseAt != 0 && now - lastPreciseAt < 10000) return;
        // Once the satellites are giving positions, ignore the rougher network ones.
        if (gps && precise) lastGpsAt = stamp(l);
        else if (lastGpsAt != 0 && now - lastGpsAt < 10000) return;
        if (precise) lastPreciseAt = stamp(l);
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
