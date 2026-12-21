package com.carmaps;

import android.content.Context;
import android.provider.CalendarContract.Instances;
import org.json.*;
import java.net.*;
import java.io.*;
import java.util.*;

/** Optional lookups. Call on a worker, and only after the user enables the relevant source. */
final class TripContext {
    static String appointment(Context context) {
        long now=System.currentTimeMillis();
        android.net.Uri.Builder builder=Instances.CONTENT_URI.buildUpon();
        android.content.ContentUris.appendId(builder,now);
        android.content.ContentUris.appendId(builder,now+86400000);
        try(android.database.Cursor c=context.getContentResolver().query(builder.build(),
                new String[]{Instances.EVENT_LOCATION},Instances.BEGIN+" >= ? AND "+Instances.ALL_DAY+"=0",
                new String[]{String.valueOf(now)},Instances.BEGIN+" ASC")) {
            while(c!=null && c.moveToNext()) {
                String address=c.getString(0);
                if(address!=null && !address.trim().isEmpty() && !address.contains("://")) return address.trim();
            }
        }
        return null;
    }

    static String weather(Nav.Route r,double along) throws Exception {
        DriveLogic.Point middle=DriveLogic.at(r,(r.totalDist+along)/2), end=DriveLogic.at(r,r.totalDist);
        String query=String.format(Locale.US,"https://api.open-meteo.com/v1/forecast?latitude=%.3f,%.3f&longitude=%.3f,%.3f&current=temperature_2m,precipitation,weather_code",
                middle.lat(),end.lat(),middle.lon(),end.lon());
        HttpURLConnection http=(HttpURLConnection)new URL(query).openConnection();
        http.setConnectTimeout(7000); http.setReadTimeout(8000);
        try(InputStream input=http.getInputStream()) {
            JSONArray places=new JSONArray(Region.read(input,65536));
            return "Now · halfway "+conditions(places.getJSONObject(0).getJSONObject("current"))
                    +" · destination "+conditions(places.getJSONObject(1).getJSONObject("current"))+" · Open-Meteo";
        } finally { http.disconnect(); }
    }

    private static String conditions(JSONObject o) throws JSONException {
        int code=o.getInt("weather_code");
        return Math.round(o.getDouble("temperature_2m"))+"°C, "+o.getDouble("precipitation")+" mm"
                +(code>=95?" · thunderstorm":code==45||code==48?" · fog":code==82?" · heavy showers":"");
    }
}
