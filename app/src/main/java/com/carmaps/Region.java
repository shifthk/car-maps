package com.carmaps;

import java.util.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import org.json.*;

/** Immutable local road graph. Each directed segment has an independent travel time. */
final class Region {
    record Edge(int from,int to,String road,int speed,boolean toll,boolean motorway,double metres) {
        double seconds() { return metres*3.6/speed; }
    }
    record Visit(int vertex,double seconds) {}
    private static volatile Region installed;
    static volatile String status="No region installed";
    private static volatile boolean loading;
    static boolean local;
    final double[] lat,lon,x,y;
    final List<List<Edge>> roads=new ArrayList<>();
    final List<Router.Dest> places=new ArrayList<>();
    final JSONObject source;
    final String name;
    static Region get() { return installed; }
    static JSONArray data(String k) {
        Region r=installed;
        JSONArray a=r==null?null:r.source.optJSONArray(k);
        return a==null?new JSONArray():a;
    }

    static synchronized void load(File dir) {
        if (loading || installed!=null) return;
        File file=new File(dir,"region.json");
        if (!file.isFile()) return;
        loading=true;
        try (InputStream in=new FileInputStream(file)) {
            install(dir,read(in,12000000),false);
        } catch (Exception ex) {status="Cannot load region";}
        finally { loading=false; }
    }

    static String read(InputStream in,int limit) throws IOException {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        byte[] buf=new byte[16384];
        int n;
        while ((n=in.read(buf))!=-1) {
            if (out.size()+n>limit) throw new IOException("File too large");
            out.write(buf,0,n);
        }
        return out.toString("UTF-8");
    }

    static synchronized void install(File dir,String json,boolean write) throws Exception {
        Region region=new Region(new JSONObject(json));
        if (write) {
            File file=new File(dir,"pending-region.json");
            try (OutputStream out=new FileOutputStream(file)) { out.write(json.getBytes(StandardCharsets.UTF_8)); }
            if (!file.renameTo(new File(dir,"region.json"))) throw new IOException("Cannot replace region");
        }
        installed=region;
        status=region.name+" · "+region.lat.length+" nodes · "+region.places.size()+" places";
    }

    Region(JSONObject data) throws JSONException {
        if (data.optInt("format")!=1) throw new JSONException("Expected Car Maps region format 1");
        name=data.getString("name");
        JSONArray nodes=data.getJSONArray("nodes"), links=data.getJSONArray("roads");
        int n=nodes.length();
        if (n>100000 || links.length()>180000 || (n==0 && links.length()>0)) throw new JSONException("Region size");
        lat=new double[n]; lon=new double[n]; x=new double[n]; y=new double[n];
        for(int i=0;i<n;i++) {
            JSONArray a=nodes.getJSONArray(i);
            lat[i]=a.getDouble(0); lon[i]=a.getDouble(1);
            validate(lat[i],lon[i]);
            x[i]=(lon[i]+180)/360;
            double t=Math.sin(Math.toRadians(lat[i]));
            y[i]=.5-Math.log((1+t)/(1-t))/(4*Math.PI);
            roads.add(new ArrayList<>());
            String place=a.optString(2,"");
            if(!place.isBlank()) places.add(new Router.Dest(place,name,lat[i],lon[i]));
        }
        for(int i=0;i<links.length();i++) {
            JSONArray a=links.getJSONArray(i);
            int u=a.getInt(0),v=a.getInt(1),speed=a.getInt(3);
            if (u<0||v<0||u>=n||v>=n||u==v||speed<1||speed>160) throw new JSONException("Bad road "+i);
            String road=a.getString(2);
            boolean toll=a.optBoolean(5), highway=a.optBoolean(6);
            double m=Geo.dist(lat[u],lon[u],lat[v],lon[v]);
            roads.get(u).add(new Edge(u,v,road,speed,toll,highway,m));
            if(!a.optBoolean(4)) roads.get(v).add(new Edge(v,u,road,speed,toll,highway,m));
        }
        for(String key:new String[]{"alerts","chargers","places"}) {
            JSONArray items=data.optJSONArray(key);
            if(items==null) continue;
            if(items.length()>10000) throw new JSONException("Too many points");
            for(int i=0;i<items.length();i++){
                JSONObject o=items.getJSONObject(i);
                double a=o.getDouble("lat"),b=o.getDouble("lon");
                validate(a,b);
                if(o.optString("type").equals("zone")) validate(o.getDouble("endLat"),o.getDouble("endLon"));
                if(!key.equals("alerts")) places.add(new Router.Dest(o.getString("name"),o.optString("detail",name),a,b));
            }
        }
        source=new JSONObject();
        for(String key:new String[]{"alerts","chargers","places"}) if(data.has(key)) source.put(key,data.getJSONArray(key));
    }

    private static void validate(double a,double b) throws JSONException {
        if(!(Math.abs(a)<=85 && Math.abs(b)<=180)) throw new JSONException("Invalid coordinates");
    }

    List<Router.Dest> search(String query) {
        List<Router.Dest> result=new ArrayList<>();
        for(Router.Dest d:places) {
            if((d.name+" "+d.detail).toLowerCase(Locale.ROOT).contains(query.trim().toLowerCase(Locale.ROOT))) result.add(d);
            if(result.size()==24) break;
        }
        return result;
    }

    int nearest(double a,double b) throws IOException {
        int best=-1; double metres=150;
        for(int i=0;i<lat.length;i++){
            if(Math.abs(lat[i]-a)>.002) continue;
            double m=Geo.dist(lat[i],lon[i],a,b);
            if(m<metres){metres=m;best=i;}
        }
        if(best<0) throw new IOException("Outside road coverage. Choose a closer road or another region.");
        return best;
    }

    Nav.Route route(double a,double b,Router.Dest dest,boolean avoidTolls,boolean avoidHighways) throws IOException {
        int start=nearest(a,b), end=nearest(dest.lat,dest.lng);
        if(start==end) throw new IOException("Both points match the same intersection");
        double[] best=new double[lat.length];
        Arrays.fill(best, Double.POSITIVE_INFINITY);
        best[start]=0;
        Edge[] previous=new Edge[lat.length];
        PriorityQueue<Visit> queue=new PriorityQueue<>(Comparator.comparingDouble(Visit::seconds));
        queue.add(new Visit(start,0));
        while(!queue.isEmpty()){
            Visit v=queue.remove();
            if(v.seconds>best[v.vertex]) continue;
            if(v.vertex==end) break;
            for(Edge edge:roads.get(v.vertex)) {
                if((avoidTolls && edge.toll)||(avoidHighways && edge.motorway)) continue;
                double time=v.seconds+edge.seconds();
                if(time<best[edge.to]){
                    previous[edge.to]=edge;
                    best[edge.to]=time;
                    queue.add(new Visit(edge.to,time));
                }
            }
        }
        if(previous[end]==null) throw new IOException("No connected local route with these preferences");
        List<Edge> path=new ArrayList<>();
        for(int v=end;v!=start;v=previous[v].from) path.add(previous[v]);
        Collections.reverse(path);
        Nav.Route r=new Nav.Route();
        r.offline=true;
        int n=path.size()+1;
        r.lat=new double[n]; r.lng=new double[n]; r.cum=new double[n];
        r.lat[0]=lat[start]; r.lng[0]=lon[start];
        Nav.Step step=null;
        double bearing=0;
        for(int i=0;i<path.size();i++) {
            Edge e=path.get(i);
            r.lat[i+1]=lat[e.to]; r.lng[i+1]=lon[e.to];
            r.cum[i+1]=r.cum[i]+e.metres;
            r.hasTolls |= e.toll;
            double next=Geo.bearing(lat[e.from],lon[e.from],lat[e.to],lon[e.to]);
            double turn=(next-bearing+540)%360-180;
            if(i==0 || !e.road.equals(path.get(i-1).road) || Math.abs(turn)>50 && roads.get(e.from).size()>2) {
                step=new Nav.Step();
                step.startDist=r.cum[i];
                boolean straight=i==0 || Math.abs(turn)<25;
                step.maneuver=straight?"STRAIGHT":turn>0?"TURN_RIGHT":"TURN_LEFT";
                step.spoken=step.text=(straight?"Continue on ":turn>0?"Turn right onto ":"Turn left onto ")+e.road;
                r.steps.add(step);
            }
            step.endDist=r.cum[i+1];
            step.seconds+=e.seconds();
            bearing=next;
        }
        r.totalDist=r.cum[n-1];
        Nav.Step arrival=new Nav.Step();
        arrival.startDist=arrival.endDist=r.totalDist;
        arrival.maneuver="DESTINATION";
        arrival.text=arrival.spoken="Arrive at destination";
        r.steps.add(arrival);
        r.finish();
        return r;
    }
}
