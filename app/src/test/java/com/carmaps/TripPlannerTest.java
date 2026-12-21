package com.carmaps;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.util.Arrays;
import static org.junit.Assert.*;

public class TripPlannerTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    @Test public void stableReleaseReplacesPreview() {
        assertTrue(Updater.compare("4.0","4.0-preview") > 0);
        assertTrue(Updater.compare("4.0-preview","4.0") < 0);
        assertEquals(0,Updater.compare("4.0","4.0.0"));
    }

    @Test public void constantConsumptionAndShortfall() {
        assertEquals(55, TripPlanner.charge(80,100,80,20), .001);
        assertEquals(-5, TripPlanner.charge(20,100,80,20), .001);
    }

    @Test public void fastestIncludesUsual() {
        Nav.Route usual = new Nav.Route(), alternate = new Nav.Route();
        usual.usual = new Nav.Way();
        usual.durationSec = 1200;
        alternate.durationSec = 900;
        var routes = Arrays.asList(usual,alternate);
        assertEquals(1,TripPlanner.quickest(routes));
        assertTrue(TripPlanner.comparison(routes).contains("slower"));
        usual.durationSec = 700;
        assertEquals(0,TripPlanner.quickest(routes));
        assertTrue(TripPlanner.comparison(routes).contains("faster"));
    }

    @Test public void offlineRouteRequiresMatchingRoadAndPreferences() throws Exception {
        RouteArchive archive = new RouteArchive(folder.getRoot());
        Router.Dest goal = new Router.Dest("End","",0,.01);
        Nav.Route route = new Nav.Route();
        route.lat = new double[]{0,0,0};
        route.lng = new double[]{0,.005,.01};
        route.traffic = true;
        Nav.Step step = new Nav.Step();
        step.text = "Continue"; step.seconds = 100; step.endDist = 1112;
        route.steps.add(step);
        archive.save(route,goal,true,false);
        assertNull(archive.find(0,.005,goal,false,false));
        assertNull(archive.find(.001,.005,goal,true,false));
        assertNull(archive.find(0,.005,new Router.Dest("Other","",0,.02),true,false));
        Nav.Route restored = archive.find(0,.005,goal,true,false);
        assertTrue(restored.cached);
        assertFalse(restored.traffic);
        assertEquals(556,restored.resumeAt,1);
        assertEquals(50,new Nav(restored).update(0,.005,5,0,10,90).remainSec,1);
        File file = new File(folder.getRoot(),"journeys").listFiles()[0];
        assertTrue(file.setLastModified(System.currentTimeMillis()-8L*86400000));
        assertNull(archive.find(0,.005,goal,true,false));
        archive.save(route,goal,true,false);
        archive.clear();
        assertNull(archive.find(0,.005,goal,true,false));
    }
}
