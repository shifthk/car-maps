package com.carmaps;

import android.location.Location;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Bound the number of network requests. Check road travel time for at most three candidates. */
final class StopFinder {
    static boolean matches(org.json.JSONObject o,String plug,String network,int power,int cap,boolean available,boolean cost) {
        long age=System.currentTimeMillis()-o.optLong("checkedAt");
        return (plug.isEmpty() || plug.equalsIgnoreCase(o.optString("plug"))) &&
            (network.isEmpty() || network.equalsIgnoreCase(o.optString("network"))) &&
            o.optInt("kw")>=power && (!cost || o.has("cents")) &&
            (cap==0 || o.optInt("cents",Integer.MAX_VALUE)<=cap) &&
            (!available || (age>=0 && age<900000 && o.optBoolean("available")));
    }
    private record Candidate(Router.Dest stop, double extra) {}

    static List<Router.Dest> find(String kind, Nav.Route route, Nav.Progress p, Location from,
                                  Router.Dest destination, double rangeKm, Prefs prefs,double battery,int use) throws Exception {
        boolean charging=kind.equals("charger")||kind.equals("cheap");
        double lookAhead = charging ? Math.min(150000, Double.isFinite(rangeKm)?rangeKm*800:15000) : kind.equals("halfway")?p.remainDist/2:10000;
        double target = Math.min(route.totalDist, p.along + lookAhead);
        int i = Math.max(0, p.segment);
        while (i + 2 < route.cum.length && route.cum[i+1] < target) i++;
        double part = Math.max(0, Math.min(1, (target-route.cum[i])/Math.max(1,route.cum[i+1]-route.cum[i])));
        Location near = new Location(from);
        near.setLatitude(route.lat[i]+part*(route.lat[i+1]-route.lat[i]));
        near.setLongitude(route.lng[i]+part*(route.lng[i+1]-route.lng[i]));
        String key = prefs.tomtomKey();
        boolean tolls = prefs.avoidTolls(), highways = prefs.avoidHighways();
        List<Router.Dest> places=new ArrayList<>();
        java.util.Map<Router.Dest,org.json.JSONObject> local=new java.util.HashMap<>();
        if(charging) {
            org.json.JSONArray data=Region.data("chargers");
            String plug=prefs.value("connector"), network=prefs.value("network");
            for(int j=0;j<data.length();j++) {
                org.json.JSONObject o=data.getJSONObject(j);
                if(!matches(o,plug,network,prefs.number("minPower",0),prefs.number("maxPrice",0),
                        prefs.option("availableOnly"),kind.equals("cheap"))) continue;
                Router.Dest d=new Router.Dest(o.getString("name"),o.optString("network")+" "+o.optString("plug")+
                        " · "+o.optInt("kw")+" kW · "+(o.has("cents")?o.optInt("cents")+"¢/kWh":"price unknown"),
                        o.getDouble("lat"),o.getDouble("lon"));
                places.add(d);local.put(d,o);
            }
            places.sort(Comparator.comparingDouble(d->kind.equals("cheap")?local.get(d).optDouble("cents",999):
                    Geo.dist(near.getLatitude(),near.getLongitude(),d.lat,d.lng)));
            if(places.isEmpty() && (!plug.isEmpty() || !network.isEmpty() || prefs.number("minPower",0)>0 ||
                prefs.number("maxPrice",0)>0 || prefs.option("availableOnly") || kind.equals("cheap")))return places;
        }
        if(places.isEmpty()) places.addAll(Router.search(charging ? "EV charging station" : kind.equals("coffee")?"cafe":"restaurant", near, key));
        List<Candidate> ranked = new ArrayList<>();
        int count = 0;
        for (Router.Dest d : places) {
            double[] at = Nav.offsetOf(route,d.lat,d.lng);
            if(kind.equals("halfway") && Math.abs(at[0]-target)>Math.max(3000,p.remainDist*.2))continue;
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
                if(charging && prefs.option("ev")){
                    int cap=prefs.number("capacity",75);
                    double arrival=TripPlanner.charge(battery,first.totalDist/1000,cap,use);
                    double targetPct=Math.ceil(prefs.number("reserve",15)+rest.totalDist/1000*use/cap);
                    int power=local.containsKey(d)?local.get(d).optInt("kw"):0;
                    int mins=DriveLogic.minutesToCharge(arrival,Math.min(100,targetPct),cap,power);
                    d=new Router.Dest(d.name,d.detail+" · arrive ~"+Math.round(arrival)+"% · "+
                            (targetPct>100?"more stops needed":targetPct<=arrival?"reserve met":"leave at "+(int)targetPct+"%")+
                            (mins>0?" · at least "+mins+" min":""),d.lat,d.lng);
                    d.distance=Geo.distance(first.totalDist)+" · +"+(int)Math.ceil(extra/60)+" min";
                }
                d.stop = true;
                ranked.add(new Candidate(d, extra));
            } catch (Exception ignored) { /* Skip unreachable places. */ }
        }
        if(!kind.equals("cheap")) ranked.sort(Comparator.comparingDouble(Candidate::extra));
        List<Router.Dest> result = new ArrayList<>();
        for (Candidate c : ranked) result.add(c.stop);
        return result;
    }
}
