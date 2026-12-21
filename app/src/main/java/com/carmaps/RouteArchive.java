package com.carmaps;

import org.json.JSONObject;
import java.io.*;
import java.util.Arrays;
import java.util.Comparator;

/** Last eight routes actually started. All disk access belongs on a worker. */
final class RouteArchive {
    private static final long MAX_AGE = 7L * 86400000;
    private final File dir;
    private static RouteArchive shared;
    static synchronized RouteArchive forCache(File root) {
        if (shared == null) shared = new RouteArchive(root);
        return shared;
    }

    synchronized void prune() {
        long now = System.currentTimeMillis();
        for (File f : files()) if (now - f.lastModified() > MAX_AGE) f.delete();
    }
    RouteArchive(File root) { dir = new File(root, "journeys"); }

    private File[] files() {
        File[] all = dir.listFiles((d, n) -> n.endsWith(".route"));
        if (all == null) return new File[0];
        Arrays.sort(all, Comparator.comparingLong(File::lastModified).reversed());
        return all;
    }

    synchronized void clear() {
        for (File f : files()) f.delete();
        new File(dir, "writing.tmp").delete();
    }

    synchronized void save(Nav.Route r, Router.Dest dest, boolean tolls, boolean highways) throws Exception {
        if (r.cached || r.lat.length > 150000) return;
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Route storage unavailable");
        File temp = new File(dir, "writing.tmp");
        try {
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(temp)))) {
                out.writeUTF(dest.json().toString());
                out.writeBoolean(tolls);
                out.writeBoolean(highways);
                out.writeBoolean(r.hasTolls);
                out.writeInt(r.lat.length);
                for (int i = 0; i < r.lat.length; i++) {
                    out.writeDouble(r.lat[i]);
                    out.writeDouble(r.lng[i]);
                }
                out.writeInt(r.steps.size());
                for (Nav.Step s : r.steps) {
                    out.writeUTF(s.maneuver);
                    out.writeUTF(s.text);
                    out.writeUTF(s.spoken);
                    out.writeDouble(s.startDist);
                    out.writeDouble(s.endDist);
                    out.writeDouble(s.seconds);
                }
            }
            if (!temp.renameTo(new File(dir, System.currentTimeMillis()+".route"))) throw new IOException("Save failed");
            File[] all = files();
            for (int i = 8; i < all.length; i++) all[i].delete();
        } finally { temp.delete(); }
    }

    synchronized Nav.Route find(double lat, double lon, Router.Dest dest, boolean tolls, boolean highways) {
        for (File f : files()) {
            long age = System.currentTimeMillis() - f.lastModified();
            if (age < 0 || age > MAX_AGE) { f.delete(); continue; }
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f)))) {
                Router.Dest saved = Router.Dest.from(new JSONObject(in.readUTF()));
                if (Geo.dist(saved.lat, saved.lng, dest.lat, dest.lng) > 25 ||
                        tolls != in.readBoolean() || highways != in.readBoolean()) continue;
                Nav.Route r = new Nav.Route();
                r.hasTolls = in.readBoolean();
                int n = in.readInt();
                if (n < 2 || n > 150000) continue;
                r.lat = new double[n]; r.lng = new double[n]; r.cum = new double[n];
                for (int i = 0; i < n; i++) {
                    r.lat[i] = in.readDouble();
                    r.lng[i] = in.readDouble();
                    if (i > 0) r.cum[i] = r.cum[i-1] + Geo.dist(r.lat[i-1], r.lng[i-1], r.lat[i], r.lng[i]);
                }
                r.totalDist = r.cum[n-1];
                double[] at = Nav.offsetOf(r, lat, lon);
                if (!(at[1] <= 25)) continue;
                r.resumeAt = at[0];
                int count = in.readInt();
                if (count < 1 || count > 20000) continue;
                for (int i = 0; i < count; i++) {
                    Nav.Step step = new Nav.Step();
                    step.maneuver = in.readUTF();
                    step.text = in.readUTF();
                    step.spoken = in.readUTF();
                    step.startDist = in.readDouble();
                    step.endDist = in.readDouble();
                    step.seconds = in.readDouble();
                    r.steps.add(step);
                }
                r.finish();
                r.cached = true;
                return r;
            } catch (Exception invalid) { f.delete(); }
        }
        return null;
    }
}
