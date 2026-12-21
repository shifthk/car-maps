package com.carmaps;

import org.junit.Test;
import java.nio.file.Files;
import static org.junit.Assert.*;
import static com.carmaps.Guidance.State.*;

public class ReplayTest {
    @Test public void estimateCannotCrossTurnOrTriggerArrival() {
        Replay t = Replay.demo(0);
        var g = new Guidance(t.route());
        var start = t.road.get(0);
        g.fix(0,0,start.lat(),start.lon(),5,20,90);
        assertEquals(-1,g.estimatedTurnMetres(2000));
        assertEquals(400,g.estimatedTurnMetres(5000));
        assertEquals(0,g.progress().along,.01);
        assertEquals(-1,g.estimatedTurnMetres(10000));
        g.tick(10000);
        assertNull(g.progress());
    }

    @Test public void closeTurnPreview() {
        var p = Replay.demo(1).frames.get(45).progress();
        assertEquals("Turn left on King St",p.text);
        assertEquals("Turn left on York St",p.following);
    }
    @Test public void turnsAndArrival() {
        var frames = Replay.demo(0).frames;
        assertEquals("Turn left on King St", frames.get(10).progress().text);
        assertEquals("Turn left on York St", frames.get(51).progress().text);
        assertEquals(TRACKING, frames.get(115).state());
        assertEquals(ARRIVED, frames.get(116).state());
    }

    @Test public void noisyReturnLeg() {
        var frames = Replay.demo(1).frames;
        assertEquals(20, frames.get(2).progress().along, 0.1);
        assertEquals(1000, frames.get(2).progress().remainDist, 0.1);
        assertEquals(ARRIVED, frames.get(100).state());
    }

    @Test public void nearbyRoadCannotEndTrip() {
        var frames = Replay.demo(4).frames;
        assertEquals(10, frames.get(117).progress().remainDist, .1);
        assertEquals(45, frames.get(117).progress().offBy, .1);
        assertTrue(frames.get(117).progress().offRoute);
        assertFalse(frames.stream().anyMatch(f -> f.state() == ARRIVED));
    }

    @Test public void lostAndRecovered() {
        var frames = Replay.demo(2).frames;
        assertEquals(TRACKING, frames.get(23).state());
        assertEquals(LOST, frames.get(24).state());
        assertNull(frames.get(24).progress());
        assertEquals(TRACKING, frames.get(35).state());
        assertEquals(350, frames.get(35).progress().along, .1);
    }

    @Test public void offlineRetryAndRejoin() {
        var frames = Replay.demo(3).frames;
        assertEquals(CHECKING, frames.get(56).state());
        assertEquals(REROUTING, frames.get(58).state());
        assertEquals(RETRY, frames.get(60).state());
        assertEquals(RETRY, frames.get(67).state());
        assertEquals(REROUTING, frames.get(68).state());
        assertEquals(TRACKING, frames.get(80).state());
        assertEquals(ARRIVED, frames.get(frames.size()-1).state());
    }

    @Test public void longTunnelAllowsReacquisition() {
        var trip = Replay.demo(0);
        var g = new Guidance(trip.route());
        var start = trip.road.get(0);
        var after = trip.road.get(2);
        g.fix(0, 0, start.lat(), start.lon(), 5, 10, 90);
        g.tick(31000);
        assertEquals(LOST, g.state());
        g.fix(68000, 68000, after.lat(), after.lon(), 5, 10, 270);
        assertEquals(TRACKING, g.state());
        assertEquals(680, g.progress().along, .1);
    }

    @Test public void inaccurateFixBreaksConfirmation() {
        var trip = Replay.demo(0);
        var g = new Guidance(trip.route());
        var end = trip.road.get(3);
        g.fix(0, 0, end.lat(), end.lon(), 5, 0, Double.NaN);
        g.fix(1000, 1000, end.lat(), end.lon(), 30, 0, Double.NaN);
        g.fix(2000, 2000, end.lat(), end.lon(), 5, 0, Double.NaN);
        assertEquals(TRACKING, g.state());
        g.fix(3000, 3000, end.lat(), end.lon(), 5, 0, Double.NaN);
        assertEquals(ARRIVED, g.state());
    }

    private static final double M = 1 / 111195.0;   // a metre of latitude, in degrees

    /** The end of the demo road, moved off by some metres, for a number of seconds. */
    private static Guidance stop(double north, double east, float accuracy, double speed, int seconds) {
        var trip = Replay.demo(0);
        var g = new Guidance(trip.route());
        var end = trip.road.get(3);
        for (int i = 0; i <= seconds; i++) {
            g.fix(i * 1000L, i * 1000L, end.lat() + north * M, end.lon() + east * M, accuracy, speed, Double.NaN);
        }
        return g;
    }

    @Test public void parkingWithPoorReceptionArrives() {
        assertEquals(TRACKING, stop(0, 0, 25, 0, 3).state());
        assertEquals(ARRIVED, stop(0, 0, 25, 0, 4).state());
    }

    @Test public void carParkBesideTheRoadArrives() {
        for (double[] at : new double[][]{{28, 0}, {-28, 0}, {0, 28}, {0, -28}, {20, 20}}) {
            assertFalse(stop(at[0], at[1], 8, 1, 3).needsRoute(60000));
            assertEquals(ARRIVED, stop(at[0], at[1], 8, 1, 4).state());
        }
    }

    @Test public void drivingPastOnAnotherRoadDoesNotArrive() {
        assertNotEquals(ARRIVED, stop(28, 0, 8, 12, 6).state());
    }

    @Test public void sparseOrRepeatedFixesCannotConfirmArrival() {
        var t = Replay.demo(0);
        var g = new Guidance(t.route());
        var end = t.road.get(3);
        for (long time : new long[]{0, 0, 5000, 5100}) {
            g.fix(time, time, end.lat(), end.lon(), 5, 0, Double.NaN);
            assertFalse(g.state() == ARRIVED);
        }
        assertFalse(g.fix(5200, 5000, end.lat(), end.lon(), 5, 0, 0));
        assertFalse(g.fix(6000, 6000, end.lat(), end.lon(), 80, 0, 0));
        assertFalse(g.fix(20000, 9000, end.lat(), end.lon(), 5, 0, 0));
        assertEquals(LOST, g.state());
    }

    @Test public void csvGapAndOutOfOrder() throws Exception {
        var path = Files.createTempFile("journey", ".csv");
        try {
            Files.writeString(path, "route,0,0\nroute,0,0.01\nfix,0,0,0,5,10,90\nfix,12,0,0.001,5,10,90\n");
            assertEquals(LOST, Replay.read(path).frames.get(10).state());
            Files.writeString(path, "fix,11,0,0,5,10,90\n", java.nio.file.StandardOpenOption.APPEND);
            assertThrows(java.io.IOException.class, () -> Replay.read(path));
        } finally { Files.deleteIfExists(path); }
    }
}
