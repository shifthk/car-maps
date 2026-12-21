package com.carmaps;

import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class DriveLogicTest {
    private Region region() throws Exception {
        return new Region(new JSONObject("{\"format\":1,\"name\":\"Synthetic loop · simulator only\",\"nodes\":[[0,0,\"Demo Start\"],[0,0.001,\"Demo Corner\"],[0.001,0.001,\"Demo Finish\"],[0.001,0,\"Demo Cafe\"],[0,0.002,\"Demo Charger\"]],\"roads\":[[0,1,\"East Street\",60,false,true],[1,2,\"North Street\",60,true],[0,3,\"West Lane\",30],[3,2,\"Hill Rd\",30],[1,4,\"Jetty\",30]],\"alerts\":[{\"type\":\"camera\",\"lat\":0,\"lon\":0.0008,\"limit\":60,\"bearing\":90},{\"type\":\"zone\",\"lat\":0,\"lon\":0,\"endLat\":0,\"endLon\":0.001,\"limit\":60},{\"type\":\"toll\",\"lat\":0,\"lon\":0.0005,\"price\":4.5}],\"chargers\":[{\"name\":\"Synthetic charger\",\"lat\":0,\"lon\":0.002,\"plug\":\"CCS2\",\"network\":\"Demo\",\"kw\":100,\"cents\":50,\"available\":false}],\"places\":[]}"));
    }
    private Router.Dest dest(double latitude,double longitude) {return new Router.Dest("Goal","",latitude,longitude);}
    @Test public void localRouteAndTolls() throws Exception {
        Region graph=region();
        Nav.Route r=graph.route(0,0,dest(.001,.001),false,false);
        assertTrue(r.offline && r.hasTolls);
        assertEquals(222,r.totalDist,1);
        assertEquals("TURN_LEFT",r.steps.get(1).maneuver);
        assertTrue(graph.route(0,0,dest(.001,.001),true,false).durationSec>r.durationSec);
        assertEquals(1,graph.search("finish").size());
        assertThrows(java.io.IOException.class,()->graph.route(1,1,dest(.001,.001),false,false));
    }
    @Test public void directionEnforced() throws Exception {
        assertTrue(region().route(.001,.001,dest(0,.001),false,false).totalDist>300);
    }
    @Test public void malformedImport() {
        assertThrows(JSONException.class,()->new Region(new JSONObject("{\"format\":1,\"name\":\"test\",\"nodes\":[[92,0]],\"roads\":[]}")));
    }
    @Test public void estimatedAverageResetsAfterGpsLoss() {
        DriveLogic.Section s=new DriveLogic.Section();
        s.sample(0,20,0,500); s.sample(4000,100,0,500);
        assertEquals(72,s.average());
        s.sample(10000,200,0,500);
        assertEquals(-1,s.average());
        s.sample(12000,500,0,500);
        assertEquals(-1,s.average());
    }
    @Test public void cameraDirectionAndPrice() throws Exception {
        Region graph=region();
        RoadAlerts a=new RoadAlerts(graph.route(0,0,dest(.001,.001),false,false),graph.source.getJSONArray("alerts"));
        assertEquals(4.5,a.tolls,.001);
        Nav.Progress p=new Nav.Progress();
        assertTrue(a.check(p,2000,true,false).startsWith("Average"));
        assertEquals("",a.check(p,3000,false,false));
        assertTrue(a.speak("Camera in 80 m",4000));
        assertFalse(a.speak("Camera in 50 m",25000));
    }
    @Test public void zoomAndSpeedLimit() {
        assertEquals(18,DriveLogic.zoom(80,90));
        assertEquals(14,DriveLogic.zoom(4000,95));
        Nav.Route r=new Nav.Route();
        r.limits=new double[][]{{0,500,90},{500,600,50}};
        Nav.Progress p=new Nav.Progress();
        p.speedLimit=90;p.along=430;
        assertEquals(50,DriveLogic.reduction(r,p));
    }
    @Test public void routeChoice() throws Exception {
        Nav.Route r=region().route(0,0,dest(.001,.001),false,false);
        Nav.Progress p=new Nav.Progress();p.remainDist=r.totalDist;p.remainSec=900;
        assertTrue(DriveLogic.sameRoad(r,p,r));
        assertFalse(DriveLogic.worthOffering(p,null,r,3));
        r.traffic=true;
        assertTrue(DriveLogic.worthOffering(p,null,r,3));
        p.offRoute=true;
        assertFalse(DriveLogic.worthOffering(p,null,r,3));
    }
    @Test public void chargeAndPrice() {
        assertEquals(36,DriveLogic.minutesToCharge(20,80,100,100));
        assertEquals(10.5,DriveLogic.price(100,20,30,4.5),.001);
        assertEquals(-1,DriveLogic.minutesToCharge(20,80,80,0));
    }
    @Test public void chargersNeedFreshAvailability() throws Exception {
        JSONObject o=region().source.getJSONArray("chargers").getJSONObject(0);
        assertFalse(StopFinder.matches(o,"CCS2","",100,60,true,true));
        o.put("checkedAt",System.currentTimeMillis()).put("available",true);
        assertTrue(StopFinder.matches(o,"CCS2","Demo",100,60,true,true));
        assertFalse(StopFinder.matches(o,"other","",100,60,true,true));
        assertFalse(StopFinder.matches(o,"CCS2","Demo",100,30,true,true));
    }
    @Test public void newJamOnCurrentRoute() throws Exception {
        Nav.Progress p=new Nav.Progress(); p.remainSec=30*60;   // from before the jam
        Nav.Route now=new Nav.Route(), detour=new Nav.Route();
        now.durationSec=55*60; detour.durationSec=38*60; detour.traffic=true;
        assertTrue(DriveLogic.worthOffering(p,now,detour,3));
        assertEquals(17*60,DriveLogic.saving(p,now,detour),.1);
        now.durationSec=39*60;
        assertFalse(DriveLogic.worthOffering(p,now,detour,3));
    }
    @Test public void restOfRoute() throws Exception {
        Nav.Route r=region().route(0,0,dest(.001,.001),false,false);
        Guidance g=new Guidance(r);
        g.fix(1000,1000,0,.0005,5,10,90);
        Nav.Progress p=g.progress();
        Nav.Way w=DriveLogic.rest(r,p);
        assertEquals(3,w.lat.length);
        assertEquals(.0005,w.lng[0],1e-6);
        assertEquals(.001,w.toLat,1e-9);
    }
    @Test public void homeAssistantTimes() {
        assertEquals(1000,HaLink.millis("1970-01-01T00:00:01+00:00"));
        assertEquals(1500,HaLink.millis("1970-01-01T00:00:01.500000+00:00"));
    }
}
