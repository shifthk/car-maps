package com.carmaps;

import android.app.*;
import android.location.Location;
import java.util.*;
import org.json.*;

/** A confirmed list of destinations. Each new leg uses a fresh position. */
final class Itinerary {
    static List<Router.Dest> read(Prefs prefs) {
        return read(prefs,"itinerary");
    }
    static List<Router.Dest> read(Prefs prefs,String key) {
        List<Router.Dest> items=new ArrayList<>();
        try {
            JSONArray array=new JSONArray(prefs.value(key));
            for(int i=0;i<array.length();i++) items.add(Router.Dest.from(array.getJSONObject(i)));
        } catch(JSONException ignored) { items.clear(); }
        return items;
    }

    static void save(Prefs prefs,List<Router.Dest> items) {
        save(prefs,items,"itinerary");
    }
    static void save(Prefs prefs,List<Router.Dest> items,String key) {
        JSONArray array=new JSONArray();
        try {for (Router.Dest d:items) array.put(d.json());} catch(JSONException e){return;}
        prefs.value(key,array.toString());
    }

    static void edit(Activity owner,Prefs prefs,List<Router.Dest> stops) {
        List<String> rows=new ArrayList<>();
        for(int i=0;i<stops.size();i++) rows.add((i+1)+". "+stops.get(i).name);
        rows.add("+ Add saved or recent place");
        new AlertDialog.Builder(owner).setTitle("Trip stops · tap to reorder")
            .setItems(rows.toArray(new String[0]),(dialog,index)->{
                if(index==stops.size()){
                    List<Router.Dest> pool=new ArrayList<>(prefs.favourites());
                    for(String slot:new String[]{"home","work","parked"}) if(prefs.place(slot)!=null) pool.add(prefs.place(slot));
                    pool.addAll(prefs.recents());
                    if(pool.isEmpty() || stops.size()>=10) {
                        android.widget.Toast.makeText(owner,pool.isEmpty()?"Choose a place on the map first":"Ten stops maximum",1).show();
                        edit(owner,prefs,stops);return;
                    }
                    String[] names=new String[pool.size()];
                    for(int j=0;j<names.length;j++) names[j]=pool.get(j).name+"  "+pool.get(j).detail;
                    new AlertDialog.Builder(owner).setTitle("Add stop").setItems(names,(d,j)->{
                        stops.add(pool.get(j)); edit(owner,prefs,stops);
                    }).setNegativeButton("Back",(d,j)->edit(owner,prefs,stops)).show();
                } else {
                    new AlertDialog.Builder(owner).setTitle(stops.get(index).name)
                        .setItems(new String[]{"Move earlier","Move later","Remove"},(d,j)->{
                            if(j==2) stops.remove(index);
                            else Collections.swap(stops,index,Math.min(stops.size()-1,Math.max(0,index+(j==0?-1:1))));
                            edit(owner,prefs,stops);
                        }).show();
                }
            }).setNeutralButton("Save",(d,i)->save(prefs,stops))
              .setNegativeButton("Cancel",null)
              .setPositiveButton("Calculate trip",(d,i)->{
                  save(prefs,stops);
                  android.widget.Toast.makeText(owner,MapService.tripCommand("itinerary"),1).show();
              }).show();
    }

    static String total(Location origin,List<Router.Dest> stops,Prefs prefs) throws Exception {
        Location at=new Location(origin);
        double metres=0,seconds=0;
        for(Router.Dest stop:stops){
            Nav.Route r=Router.find(at,stop,prefs.avoidTolls(),prefs.avoidHighways(),prefs.tomtomKey(),0).get(0);
            metres+=r.totalDist; seconds+=r.durationSec;
            at=new Location("stop");
            at.setLatitude(stop.lat); at.setLongitude(stop.lng);
        }
        return stops.size()+" stops · "+Geo.distance(metres)+" · "+Geo.duration(seconds)+" driving";
    }
}
