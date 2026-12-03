package com.carmaps;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;

/**
 * Lends Car Maps' Spotify sign-in to Claude Drive, so signing in to either app is enough. Answers only
 * apps signed with the same certificate (the driver's own apps) and hands over a short-lived access
 * token, never the refresh token, so only Car Maps ever renews it. Runs on a binder thread, so the
 * network work of renewing is fine here.
 */
public final class SpotifyShareProvider extends ContentProvider {

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Context context = getContext();
        if (context == null) return null;
        int uid = Binder.getCallingUid();
        if (uid != Process.myUid()
                && context.getPackageManager().checkSignatures(uid, Process.myUid()) != PackageManager.SIGNATURE_MATCH) {
            throw new SecurityException("Only the driver's own apps can use this");
        }
        Prefs prefs = new Prefs(context);
        boolean signedIn = Spotify.signedIn(prefs);
        Bundle b = new Bundle();
        b.putBoolean("signed_in", signedIn);
        if ("status".equals(method)) {
            if (signedIn) b.putString("scope", Spotify.scope(prefs));
            return b;
        }
        if ("token".equals(method)) {
            if (!signedIn) {
                b.putString("error", "Car Maps isn't signed in to Spotify");
                return b;
            }
            try {
                b.putString("access_token", Spotify.token(prefs, "refresh".equals(arg)));
                b.putLong("expires_at", prefs.spotifyExpiry());
                b.putString("scope", Spotify.scope(prefs));
            } catch (Exception e) {
                b.putString("error", "Car Maps couldn't renew its Spotify sign-in: " + e.getMessage());
            }
            return b;
        }
        return null;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] args) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] args) {
        return 0;
    }
}
