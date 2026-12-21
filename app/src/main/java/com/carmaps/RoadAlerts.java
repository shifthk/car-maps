package com.carmaps;

import java.util.*;
import org.json.*;

/** Imported points are projected once per route, never on every frame. */
final class RoadAlerts {
    record Marker(String type, double from, double to, int limit, double price, String name) {}
    final List<Marker> markers = new ArrayList<>();
    private final DriveLogic.Section average = new DriveLogic.Section();
    private Marker section;
    private String announced = "";
    private double nextAt;
    double tolls;
    boolean hasTolls;

    RoadAlerts(Nav.Route route, JSONArray data) {
        for (int i=0;i<data.length();i++) {
            JSONObject o=data.optJSONObject(i);
            if (o==null) continue;
            double[] a=Nav.offsetOf(route,o.optDouble("lat"),o.optDouble("lon"));
            if (!(a[1]<35)) continue;
            double end=a[0];
            String type=o.optString("type");
            if (type.equals("zone")) {
                double[] b=Nav.offsetOf(route,o.optDouble("endLat"),o.optDouble("endLon"));
                if (!(b[1]<35 && b[0]>a[0])) continue;
                end=b[0];
            }
            if (o.has("bearing")) {
                DriveLogic.Point at=DriveLogic.at(route,a[0]), after=DriveLogic.at(route,a[0]+30);
                if (Math.cos(Math.toRadians(Geo.bearing(at.lat(),at.lon(),after.lat(),after.lon())-o.optDouble("bearing")))<.65) continue;
            }
            double cost=Math.max(0,o.optDouble("price",0));
            if ("toll".equals(type) && a[0]>=route.resumeAt) { tolls+=cost; hasTolls=true; }
            markers.add(new Marker(type,a[0],end,o.optInt("limit"),cost,o.optString("name","Incident")));
        }
        markers.sort(Comparator.comparingDouble(Marker::from));
    }

    String check(Nav.Progress p, long now, boolean cameras, boolean limits) {
        if (p==null || p.offRoute) { reset(); return ""; }
        if (cameras) for (Marker m: markers) {
            if (m.to<p.along) continue;
            if (m.from-p.along>Math.max(450,p.speedKmh*6)) break;
            if (m.type.equals("zone") && p.along>=m.from) {
                if (section!=m) { average.reset(); section=m; }
                average.sample(now,p.along,m.from,m.to);
                int avg=average.average();
                return "Average "+(avg>=0?avg+" km/h":"…")+" · "+Geo.distance(m.to-p.along)+" left"+limit(m);
            }
            if (m.type.equals("camera") || m.type.equals("zone"))
                return (m.type.equals("zone")?"Average speed zone":"Camera")+" in "+Geo.distance(m.from-p.along)+limit(m);
        }
        if (limits && p.speedLimit>0 && p.speedKmh>p.speedLimit+3) return "Speed limit "+p.speedLimit+" km/h";
        return "";
    }

    private static String limit(Marker m) { return m.limit>0?" · limit "+m.limit:""; }
    void reset() { average.reset(); section=null; announced=""; }
    boolean speak(String alert, long now) {
        if (alert.isEmpty()) { announced=""; return false; }
        String key=alert.split(" in | · |[0-9]",2)[0];
        if (key.equals(announced) || now<nextAt || alert.startsWith("Average ") && !alert.startsWith("Average speed")) return false;
        announced=key;
        nextAt=now+15000;
        return true;
    }
}
