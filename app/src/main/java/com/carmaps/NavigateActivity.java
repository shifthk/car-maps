package com.carmaps;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.widget.Toast;

/**
 * Takes a map link from another app (a voice assistant, a calendar, a message) and hands the
 * destination to the floating map. Never shows a screen of its own.
 */
public class NavigateActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent in = getIntent();
        NavLink link = NavLink.parse(in == null ? null : in.getDataString());
        if (link == null) {
            Toast.makeText(this, "Car Maps: no destination in that link", Toast.LENGTH_SHORT).show();
        } else if (!Settings.canDrawOverlays(this)) {
            // The map can't appear yet: open the settings screen, which asks for the permission.
            startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } else {
            Intent go = new Intent(this, MapService.class).setAction(MapService.ACTION_NAVIGATE)
                    .putExtra(MapService.EXTRA_QUERY, link.query)
                    .putExtra(MapService.EXTRA_LAT, link.lat)
                    .putExtra(MapService.EXTRA_LNG, link.lng)
                    .putExtra(MapService.EXTRA_LABEL, link.label)
                    .putExtra(MapService.EXTRA_START, link.start);
            try {
                startForegroundService(go);
            } catch (RuntimeException e) {
                Log.e("NavigateActivity", "Couldn't start the map", e);
            }
        }
        finish();
    }
}
