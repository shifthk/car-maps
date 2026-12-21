package com.carmaps;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Deterministic offline replay. Route points and observations are independent. */
final class Replay {
    record Point(double lat, double lon) {
        Point {
            if (!(Math.abs(lat) <= 90 && Math.abs(lon) <= 180)) throw new IllegalArgumentException("Invalid coordinates");
        }
    }
    record Fix(int second, Point point, float accuracy, double speed, double heading) {}
    record Frame(int second, Fix fix, Nav.Progress progress, Guidance.State state, int estimate) {}
    final List<Point> road = new ArrayList<>();
    final List<Fix> fixes = new ArrayList<>();
    final List<Frame> frames = new ArrayList<>();
    private final List<String> turns = new ArrayList<>();

    private void vertex(Point point, String turn) {
        road.add(point);
        turns.add(turn);
    }

    Nav.Route route() {
        Nav.Route r = new Nav.Route();
        int n = road.size();
        r.lat = new double[n];
        r.lng = new double[n];
        r.cum = new double[n];
        for (int i = 0; i < n; i++) {
            Point p = road.get(i);
            r.lat[i] = p.lat;
            r.lng[i] = p.lon;
            if (i > 0) r.cum[i] = r.cum[i-1] + Geo.dist(r.lat[i-1], r.lng[i-1], p.lat, p.lon);
            if (i > 0 && i < n - 1 && turns.get(i).isBlank()) continue;
            Nav.Step step = new Nav.Step();
            step.startDist = r.cum[i];
            step.text = i == n - 1 ? "Arrive at destination" : turns.get(i);
            if (i > 0) r.steps.get(r.steps.size()-1).endDist = step.startDist;
            r.steps.add(step);
        }
        r.totalDist = r.cum[n-1];
        r.steps.get(r.steps.size()-1).endDist = r.totalDist;
        r.secondsAfter = new double[r.steps.size()];
        for (int i = 0; i < r.steps.size(); i++) {
            Nav.Step step = r.steps.get(i);
            step.seconds = (step.endDist - step.startDist) / 10;
            r.secondsAfter[i] = (r.totalDist - step.endDist) / 10;
        }
        return r;
    }

    void run() {
        frames.clear();
        Guidance g = new Guidance(route());
        int index = 0, failAt = -1;
        Fix last = null;
        for (int s = 0; s <= fixes.get(fixes.size()-1).second; s++) {
            long now = 1000L * s;
            g.tick(now);
            // The desktop router is deliberately offline. Fail each request after two seconds.
            if (s == failAt) g.requestFailed(now);
            if (index < fixes.size() && fixes.get(index).second == s) {
                Fix f = fixes.get(index++);
                if (g.fix(now, now, f.point.lat, f.point.lon, f.accuracy, f.speed, f.heading)) last = f;
                if (failAt > s && g.state() == Guidance.State.TRACKING) {
                    failAt = -1;
                    g.cancelRequest();
                }
                if (g.needsRoute(now)) {
                    g.requested(now);
                    failAt = s + 2;
                }
            }
            frames.add(new Frame(s, last, g.progress(), g.state(), g.estimatedTurnMetres(now)));
            if (g.state() == Guidance.State.ARRIVED) break;
        }
    }

    static Replay read(Path path) throws IOException {
        Replay trip = new Replay();
        int line = 0, previous = -1;
        try (var in = Files.newBufferedReader(path)) {
            for (String row; (row = in.readLine()) != null;) {
                line++;
                if (row.isBlank() || row.startsWith("#")) continue;
                String[] c = row.strip().split(",", 7);
                if (c[0].equals("route") && c.length >= 3) {
                    trip.vertex(point(c, 1), c.length > 3 ? c[3] : "");
                } else if (c[0].equals("fix") && c.length == 7) {
                    int t = Integer.parseInt(c[1]);
                    if (t <= previous || t > 86400) throw new IllegalArgumentException();
                    previous = t;
                    float accuracy = Float.parseFloat(c[4]);
                    double speed = Double.parseDouble(c[5]), heading = Double.parseDouble(c[6]);
                    if (!(accuracy > 0 && Float.isFinite(accuracy) && speed >= -1 && Double.isFinite(speed)
                            && heading >= -1 && heading <= 360)) throw new IllegalArgumentException();
                    trip.fixes.add(new Fix(t, point(c, 2), accuracy, speed, heading < 0 ? Double.NaN : heading));
                } else throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException ex) {
            throw new IOException("Invalid journey CSV at line " + line + ". Check columns and increasing seconds.");
        }
        if (trip.road.size() < 2 || trip.fixes.isEmpty()) throw new IOException("Include at least two route points and one fix.");
        trip.run();
        return trip;
    }

    private static Point point(String[] c, int i) {
        return new Point(Double.parseDouble(c[i]), Double.parseDouble(c[i+1]));
    }

    private static Point xy(double x, double y) {
        double degree = Math.toDegrees(1 / Geo.R);
        return new Point(-33.86 + y * degree, 151.2 + x * degree / Math.cos(Math.toRadians(-33.86)));
    }

    static final String[] DEMOS = {"City turns", "Parallel roads", "Tunnel", "Missed turn", "Near destination"};

    static Replay demo(int id) {
        Replay trip = new Replay();
        int height = id == 1 ? 20 : 180;
        trip.vertex(xy(0,0), "");
        trip.vertex(xy(500,0), "Turn left on King St");
        trip.vertex(xy(500,height), "Turn left on York St");
        trip.vertex(xy(0,height), "");
        int end = 100 + height / 10;
        for (int t = 0; t <= end + 2 + (id == 3 ? 30 : 0); t++) {
            if (id == 2 && t > 14 && t < 35) continue;
            int d = Math.min(t, end) * 10;
            int x = Math.min(500, Math.min(d, end * 10 - d));
            int y = Math.max(0, Math.min(height, d-500));
            int heading = d < 500 ? 90 : d < 500 + height ? 0 : 270;
            if (id == 1 && t == 2) y = 11;
            if (id == 3 && t > 50) {
                x = 500 + Math.min(t-50, 80-t) * 10;
                y = 0;
                heading = t < 65 ? 90 : 270;
                if (t >= 80) {
                    x = 500;
                    y = Math.min(height, (t-80)*10);
                    heading = 0;
                    if (t >= 98) { x = Math.max(0, 500 - (t-98)*10); heading = 270; }
                }
            }
            if (id == 4 && t > end - 10) y += 45;
            trip.fixes.add(new Fix(t, xy(x,y), id == 1 ? 12 : 5, 10, heading));
        }
        trip.run();
        return trip;
    }
}
