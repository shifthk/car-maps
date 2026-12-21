package com.carmaps;

import android.location.Location;
import java.util.Calendar;
import java.util.List;

/** Per-drive estimates and optional history. Live battery data supersedes the manual departure value. */
final class TripPlanner {
    private final Prefs prefs;
    private long stoppedAt = -1;
    private boolean drove;
    private int live = -1;
    private double travelled;
    private Location prev;
    private String departureSlot;
    private int initial=-1;
    private long began;
    private int consumption() {
        return prefs.option("learnEnergy")?prefs.number("learnedUsage",prefs.number("usage",20)):prefs.number("usage",20);
    }

    String shortCharge(double metres) {
        double percent=charge(batteryNow(),metres/1000,prefs.number("capacity",75),consumption());
        return percent<0?"Charge needed":"~"+Math.round(percent)+"%";
    }
    String cost(double km,double tolls,boolean missing) {
        double total=DriveLogic.price(km,consumption(),prefs.number("cents",30),tolls);
        return String.format(java.util.Locale.US,"~%.1f kWh · $%.2f",DriveLogic.kWh(km,consumption()),total)
                +(missing?" plus unpriced tolls":tolls>0?" incl. listed tolls":" energy");
    }
    String dashboard() {
        return Geo.distance(travelled*1000)+" · "+Geo.duration((System.currentTimeMillis()-began)/1000d)
                +" · "+cost(travelled,0,false);
    }
    int usage() { return consumption(); }
    long elapsed() {return System.currentTimeMillis()-began;}

    TripPlanner(Prefs prefs) { this.prefs = prefs; }

    static double charge(double start, double km, double capacity, double consumption) {
        return start - km * consumption / capacity;
    }

    void battery(int percent) {
        live = percent >= 0 && percent <= 100 ? percent : -1;
    }

    void begin(Router.Dest dest,Location origin) {
        initial=live;
        began=System.currentTimeMillis();
        travelled = 0;
        prev = null;
        departureSlot=origin==null?null:slot(Calendar.getInstance(),origin);
        if (prefs.option("resume")) {
            prefs.setPlace("unfinished", dest);
            prefs.mark("departed");
        }
    }

    private static String slot(Calendar c,Location l) {
        int d = c.get(Calendar.DAY_OF_WEEK);
        return "trip_" + (d == Calendar.SATURDAY || d == Calendar.SUNDAY ? "we" : "wd")
                + c.get(Calendar.HOUR_OF_DAY) / 3+"_"+Math.round(l.getLatitude()*100)+"_"+Math.round(l.getLongitude()*100);
    }

    void finish(Router.Dest dest, boolean arrived) {
        if (prefs.option("history") && dest!=null && travelled>0.05) {
            String line=java.text.DateFormat.getDateTimeInstance(3,3).format(new java.util.Date(began))+
                    " · "+dest.name.replace('\n',' ')+" · "+dashboard();
            String[] entries=(line+"\n"+prefs.value("history")).split("\n");
            prefs.value("history",String.join("\n",java.util.Arrays.copyOf(entries,Math.min(entries.length,40))));
        }
        if (prefs.option("learnEnergy") && initial>=0 && live>=0 && travelled>=15 && initial-live>=5) {
            double observed=(initial-live)*prefs.number("capacity",75)/travelled;
            if(observed>=8 && observed<=45) prefs.numberSet("learnedUsage",(int)Math.round(.7*consumption()+.3*observed));
        }
        prefs.setPlace("unfinished", null);
        prev = null;
        travelled = 0;
        if (arrived && departureSlot != null && prefs.option("predict")) {
            Router.Dest old = prefs.place(departureSlot);
            int count = Prefs.same(old, dest) ? prefs.number(departureSlot, 0) : 0;
            prefs.numberSet(departureSlot, count + 1);
            prefs.setPlace(departureSlot, dest);
        }
    }

    Router.Dest suggestion(Location l) {
        long age = System.currentTimeMillis() - prefs.time("departed");
        Router.Dest d = prefs.option("resume") && age >= 0 && age < 86400000 ? prefs.place("unfinished") : null;
        String slot = slot(Calendar.getInstance(),l);
        if (d == null && prefs.option("predict") && prefs.number(slot, 0) >= 2) d = prefs.place(slot);
        return d != null && Geo.dist(l.getLatitude(), l.getLongitude(), d.lat, d.lng) > 150 ? d : null;
    }

    boolean observe(Location l, long now, boolean navigating) {
        if (!l.hasSpeed() || l.getAccuracy() > 25) return false;
        if (navigating && prev != null && l.getSpeed() > 1) {
            double metres = Geo.dist(l.getLatitude(), l.getLongitude(), prev.getLatitude(), prev.getLongitude());
            if (metres < 500) travelled += metres / 1000;
        }
        prev = l;
        if (l.getSpeed() > 5) drove = true;
        if (l.getSpeed() > 0.6 || navigating || !drove || !prefs.option("park")) {
            stoppedAt = -1;
        } else if (stoppedAt < 0) {
            stoppedAt = now;
        } else if (now - stoppedAt >= 180000) {
            drove = false;
            saveParking(l);
            return true;
        }
        return false;
    }

    void saveParking(Location l) {
        prefs.mark("parkingAt");
        prefs.setPlace("parked", new Router.Dest("Parked car", Geo.clock(System.currentTimeMillis()),
                l.getLatitude(), l.getLongitude()));
    }

    double batteryNow() {
        if (live >= 0) return live;
        return charge(prefs.number("departure", 80), travelled, prefs.number("capacity", 75), consumption());
    }

    double reserveKm() {
        return Math.max(0, (batteryNow() - prefs.number("reserve", 15)) * prefs.number("capacity", 75)
                / consumption());
    }

    String summary(double metres) {
        if (!prefs.option("ev")) return "";
        double arrival = charge(batteryNow(), metres / 1000, prefs.number("capacity", 75), consumption());
        return "  ·  " + (live < 0 ? "Manual " : "EV ") + (arrival < 0 ? "charge needed" : "~" + Math.round(arrival) + "% at arrival")
                + (arrival < prefs.number("reserve", 15) ? " · charge within " + Geo.distance(reserveKm()*1000) : "");
    }

    static int quickest(List<Nav.Route> routes) {
        int i = 0;
        for (int j=1; j<routes.size(); j++) if (routes.get(j).durationSec < routes.get(i).durationSec) i=j;
        return i;
    }

    static String comparison(List<Nav.Route> routes) {
        for (Nav.Route r : routes) {
            if (r.usual == null) continue;
            double other = Double.POSITIVE_INFINITY;
            for (Nav.Route o : routes) if (o != r) other = Math.min(other, o.durationSec);
            if (!Double.isFinite(other)) return "Only your usual route is available.";
            double delta = other - r.durationSec;
            return (Math.abs(delta) < 60 ? "The times are within one minute." :
                    "Your usual route is " + Geo.duration(Math.abs(delta)) + (delta > 0 ? " faster." : " slower."))
                    + (routes.stream().allMatch(o -> o.traffic) ? " Based on traffic at selection." : " Traffic data is incomplete.");
        }
        return "No usual route was available for comparison.";
    }
}
