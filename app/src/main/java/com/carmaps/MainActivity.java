package com.carmaps;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Point;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Setup and settings, as tabs: down the left on a wide screen like the car's, across the top on a
 * narrow one. Each tab is a column of cards, one per group of settings. The map itself lives in the
 * floating window ({@link MapService}).
 */
public class MainActivity extends Activity {

    private interface IntSetter {
        void set(int value);
    }

    private interface BoolSetter {
        void set(boolean value);
    }

    // Colours
    private static final int BG = 0xFF0F1215, RAIL = 0xFF161A1E, CARD = 0xFF1B2026, LINE = 0xFF2A3038;
    private static final int TEXT = 0xFFF2F4F6, DIM = 0xFF9AA4AE, FAINT = 0xFF6C7681;
    private int ACCENT, PRIMARY;
    private static final int SECONDARY=0xFF2B323A;
    private final SettingsFinder finder=new SettingsFinder();
    private boolean hudAvailable;
    private static final int GOOD = 0xFF34C77B, WARN = 0xFFF2B33D, OFF = 0xFF5A6470;

    private static final String[] TABS = {"Driving","Display","Assistant","Vehicle","Advanced"};

    private Prefs prefs;
    private Updater updater;
    /** The card that helpers add rows to while the pages are being built. */
    private LinearLayout root;
    /** The page being built. */
    private LinearLayout page;
    private final List<View> pages = new ArrayList<>();
    private final List<TextView> tabs = new ArrayList<>();
    private ScrollView scroll;
    /** Things on the pages that show live state, updated every second and a half. */
    private final List<Runnable> live = new ArrayList<>();
    /** The HUD panel editor, redrawn when other HUD settings change (the circle, the mini map switch). */
    private HudLayoutView hudLayout;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refreshStatus();
            handler.postDelayed(this, 1500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        ACCENT=prefs.accent(true);
        PRIMARY=prefs.accent(false);
        hudAvailable=Hud.find(getSystemService(DisplayManager.class),prefs.hudDisplay())!=null;
        Usage.init(this);
        getWindow().getDecorView().setBackgroundColor(BG);

        new Thread(()->Region.load(getFilesDir())).start();
        buildOverview();
        buildMap();
        buildHud();
        buildClaude();
        buildSpotify();
        buildVehicle();
        buildHomeAssistant();
        buildAbout();
        buildTraffic();

        boolean wide = getResources().getConfiguration().screenWidthDp >= 720;
        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        shell.setFitsSystemWindows(true);
        shell.setBackgroundColor(BG);

        // ---- the tabs
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(wide ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(RAIL);
        bar.setPadding(dp(12), dp(wide ? 24 : 8), dp(12), dp(wide ? 24 : 8));
        if (wide) {
            TextView name = text("Car Maps", 24, true);
            name.setPadding(dp(12), 0, dp(12), dp(2));
            bar.addView(name);
            TextView ver = text("Version " + Updater.currentVersion(this), 13, false);
            ver.setTextColor(FAINT);
            ver.setPadding(dp(12), 0, dp(12), dp(20));
            bar.addView(ver);
        }
        TextView find=button("Search settings",false,v->finder.show(this,TABS,scroll,this::showTab));
        bar.addView(find);
        for (int i = 0; i < TABS.length; i++) {
            final int index = i;
            TextView t = text(TABS[i], 17, false);
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setPadding(dp(16), 0, dp(16), 0);
            t.setSingleLine(true);
            t.setMinHeight(dp(56));
            t.setOnClickListener(v -> showTab(index));
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    wide ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.setMargins(0, dp(2), wide ? 0 : dp(4), dp(2));
            bar.addView(t, tlp);
            tabs.add(t);
        }
        if (wide) {
            ScrollView rail = new ScrollView(this);
            rail.setBackgroundColor(RAIL);
            rail.addView(bar);
            shell.addView(rail, new LinearLayout.LayoutParams(dp(250), ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            hs.setBackgroundColor(RAIL);
            hs.addView(bar);
            shell.addView(hs, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        // ---- the page, centred and no wider than reads well
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        FrameLayout holder = new FrameLayout(this);
        int pad = dp(wide ? 32 : 16);
        holder.setPadding(pad, dp(wide ? 28 : 16), pad, dp(32));
        for (View p : pages) {
            FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER_HORIZONTAL);
            holder.addView(p, plp);
        }
        LinearLayout centre = new LinearLayout(this);
        centre.setGravity(Gravity.CENTER_HORIZONTAL);
        centre.addView(holder, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        holder.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        scroll.addView(centre);
        shell.addView(scroll, new LinearLayout.LayoutParams(
                wide ? 0 : ViewGroup.LayoutParams.MATCH_PARENT, wide ? ViewGroup.LayoutParams.MATCH_PARENT : 0, 1f));
        setContentView(shell);
        // Keep the text a comfortable width on very wide screens.
        holder.post(() -> {
            int max = dp(820);
            if (holder.getWidth() > max + 2 * pad) {
                LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(max + 2 * pad,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                holder.setLayoutParams(hlp);
            }
        });

        showTab(Math.max(0,Math.min(TABS.length-1,getIntent().getIntExtra("tab",prefs.settingsTab()))));
        if(!prefs.option("onboarded")) {
            prefs.option("onboarded",true);
            setup(0);
        }
        updater.autoCheck();

        // Opening the app puts the floating button on the screen.
        if (!MapService.running && Settings.canDrawOverlays(this)) MapService.start(this);
    }

    private void showTab(int index) {
        prefs.setSettingsTab(index);
        for (int i = 0; i < pages.size(); i++) {
            boolean on = i == index;
            pages.get(i).setVisibility(on ? View.VISIBLE : View.GONE);
            TextView t = tabs.get(i);
            t.setTextColor(on ? TEXT : DIM);
            t.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            GradientDrawable pill = new GradientDrawable();
            pill.setCornerRadius(dp(14));
            pill.setColor(on ? PRIMARY : 0x00000000);
            t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), pill, null));
        }
        if (scroll != null) scroll.scrollTo(0, 0);
    }

    // ------------------------------------------------------------------ the pages

    private void buildOverview() {
        newPage("Driving");

        // The floating map: what it's doing and the one button that matters.
        section(null);
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setPadding(dp(20), dp(18), dp(20), dp(6));
        View dot = dot();
        hero.addView(dot);
        TextView heroText = text("", 20, true);
        heroText.setPadding(dp(12), 0, 0, 0);
        hero.addView(heroText);
        root.addView(hero);
        TextView heroNote = note("Search for a place, or hold a finger on the map to drop a pin, and it works out "
                + "a driving route. Tap Start for turn-by-turn guidance on the map, on the HUD and by voice.");
        heroNote.setPadding(dp(20), 0, dp(20), dp(4));
        root.addView(heroNote);
        TextView startStop = button("", true, v -> {
            if (MapService.running) {
                startService(new Intent(this, MapService.class).setAction(MapService.ACTION_STOP));
            } else if (!Settings.canDrawOverlays(this)) {
                toast("Allow display over other apps first");
            } else {
                MapService.start(this);
            }
            handler.postDelayed(this::refreshStatus, 400);
        });
        padded(startStop);
        live.add(() -> {
            boolean on = MapService.running;
            heroText.setText(on ? "The floating map is running" : "The floating map is stopped");
            tint(dot, on ? GOOD : OFF);
            startStop.setText(on ? "Stop the floating map" : "Start the floating map");
        });

        section("Plan a journey");
        padded(button("Build a multi-stop trip",true,v->Itinerary.edit(this,prefs,Itinerary.read(prefs))));
        padded(button("End active guidance",false,v->toast(MapService.tripCommand("stop"))));
        statusRow("Current trip",()->MapService.tripStatus,s->OFF);
        statusRow("Weather",()->MapService.weatherStatus,s->OFF);
        TextView preview=button("Preview next appointment",false,v->appointment());
        padded(preview);
        live.add(()->((View)preview.getParent()).setVisibility(prefs.option("calendarOn")?View.VISIBLE:View.GONE));
        padded(button("Set up Car Maps",false,v->setup(0)));

        // Permissions still needed, only while some are.
        LinearLayout perms = section("Needs your permission");
        View permsTitle = page.getChildAt(page.getChildCount() - 2);
        TextView overlayButton = button("Allow display over other apps", true, v -> {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (RuntimeException e) {
                toast("This screen has no such setting. Grant it with: adb shell appops set com.carmaps SYSTEM_ALERT_WINDOW allow");
            }
        });
        padded(overlayButton);
        TextView locationButton = button("Allow location", true, v -> {
            String[] location={Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION};
            askOnce("location",location,1);
        });
        padded(locationButton);
        TextView backgroundButton = button("Allow location all the time (needed to start with the car)", true, v -> {
            if (Build.VERSION.SDK_INT >= 29) {
                askOnce("background",new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION},2);
            }
        });
        padded(backgroundButton);
        live.add(() -> {
            boolean overlay = Settings.canDrawOverlays(this);
            boolean location = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED;
            boolean background = Build.VERSION.SDK_INT < 29 || checkSelfPermission(
                    Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED;
            ((View) overlayButton.getParent()).setVisibility(overlay ? View.GONE : View.VISIBLE);
            ((View) locationButton.getParent()).setVisibility(location ? View.GONE : View.VISIBLE);
            boolean needsBackground=location && !background && prefs.startOnBoot();
            ((View) backgroundButton.getParent()).setVisibility(needsBackground ? View.VISIBLE : View.GONE);
            boolean any = !overlay || !location || needsBackground;
            perms.setVisibility(any ? View.VISIBLE : View.GONE);
            permsTitle.setVisibility(any ? View.VISIBLE : View.GONE);
        });

        // How each part is doing.
    }

    private void diagnostics() {
        section("Diagnostics");
        statusRow("Route", () -> MapService.routeStatus, s -> OFF);
        statusRow("Guidance", () -> MapService.guideStatus, s -> OFF);
        statusRow("EV", () -> MapService.evStatus, s -> OFF);
        statusRow("Home events", () -> HaLink.eventStatus, s -> OFF);
        statusRow("GPS", () -> MapService.gpsStatus, s -> s.contains("accurate") ? GOOD : WARN);
        statusRow("TomTom", this::trafficStatus, s -> prefs.tomtomKey().isEmpty() ? OFF
                : s.contains("didn't") || s.contains("couldn't") || s.contains("used up") ? WARN : GOOD);
        statusRow("HUD", () -> Hud.status, s -> s.startsWith("Showing") ? GOOD
                : s.equals("Off") || s.equals("Not started") ? OFF : WARN);
        statusRow("Spotify", this::spotifyStatus, s -> s.equals("not set up") || s.equals("Signed out") ? OFF
                : s.contains("signed in") || s.contains("Playing") || s.contains("playing") ? GOOD : WARN);
    }

    private void askOnce(String key,String[] permissions,int code) {
        if(prefs.option("requested_"+key) && !shouldShowRequestPermissionRationale(permissions[0])) {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));
            } catch(RuntimeException ex){toast("Open Android app permissions for Car Maps");}
            return;
        }
        prefs.option("requested_"+key,true);
        requestPermissions(permissions,code);
    }

    private void buildClaude() {
        newPage("Assistant");
        pageNote("Your voice assistant, on the floating map's round button. Hold the button to ask, or say "
                + "\"Hey Claude\" if that's switched on. While Claude is listening or talking, tap the button to "
                + "finish or stop. It can navigate here in Car Maps, check the car, search the web, play Spotify "
                + "and control your Home Assistant.");

        section("Navigation voice");
        toggle("Spoken directions", null, prefs.voice(), prefs::setVoice);
        toggle("Lower music during directions","Uses Android audio focus where supported",!prefs.option("noDuck"),on->prefs.option("noDuck",!on));
        option("alertSound","Speak speed and camera alerts","Requires spoken directions.");
        choice("Spoken detail",new String[]{"Quiet","Balanced","Detailed"},prefs.number("speech",1),i->prefs.numberSet("speech",i));
        section("Voice assistant");
        toggle("Hold map button to speak",null,!prefs.option("noAssistantButton"),on->prefs.option("noAssistantButton",!on));
        statusRow("Claude", this::claudeStatus, s -> s.startsWith("On") ? GOOD
                : s.startsWith("Not signed") ? OFF : WARN);
        padded(button("Open Claude's settings", true, v ->
                startActivity(new Intent(this, dev.claudedrive.LoginActivity.class))));
        padded(button("Local voice and microphone settings", false, v ->
                startActivity(new Intent(this, dev.claudedrive.MainActivity.class))));
        rowNote("For local commands without a connection, download and select offline speech recognition. Try “ETA”, “mute directions”, “pause music” or “remember where I parked”.");
        section("Calendar");
        toggle("Appointment previews","Ask for calendar access only when previewing an appointment",
                prefs.option("calendarOn"),on->prefs.option("calendarOn",on));
    }

    private void buildHomeAssistant() {
        section("Home Assistant");
        rowNote("Connect using the address in assistant settings to share journeys and receive destinations.");
        option("parkingShare","Share saved parking","Send parking time, coordinates and a walking link to your connected Home Assistant");
        option("homeEvents", "Home arrival events", "Report a ten-minute ETA and approach to saved Home. No door is controlled directly.");
        statusRow("Link", () -> HaLink.status, s -> s.startsWith("Connected") ? GOOD
                : s.equals("Off") ? OFF : WARN);
        toggle("Connect to Home Assistant", "Uses the address and token in Claude's settings", prefs.haLink(),
                prefs::setHaLink);

        section("Setting it up");
        rowNote("1. In Home Assistant, open HACS, choose Custom repositories and add "
                + "https://github.com/shifthk/car-maps as an Integration. Download Car Maps, then restart "
                + "Home Assistant.\n\n"
                + "2. Settings, Devices & services, Add integration, Car Maps. Name the car.\n\n"
                + "3. Here, enter your Home Assistant's address and a long-lived token in Claude's settings, "
                + "if they aren't there already. The link above turns green once it's paired.\n\n"
                + "The car then shows up as a tracker with its speed, destination, arrival time and distance "
                + "left. Send it somewhere with the car_maps.navigate action or the car's Send destination box. "
                + "Position updates go every 10 seconds while driving and every 2 minutes when parked, only to "
                + "your own Home Assistant.");
    }

    private String claudeStatus() {
        dev.claudedrive.Prefs claude = new dev.claudedrive.Prefs(this);
        if (!claude.isLoggedIn()) return dev.claudedrive.OverlayService.getRunning() ? "On · local commands" : "Not signed in";
        if (!claude.getAssistantOn()) return "Turned off";
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return "Needs the microphone (open Claude's settings)";
        }
        if (dev.claudedrive.OverlayService.getRunning()) return "On";
        return MapService.running ? "Starting" : "Starts with the floating map";
    }

    private void buildMap() {
        section("Route changes");
        option("autoSwitch","Change routes automatically","Off by default. Otherwise tap Switch or say “switch routes” to accept an offer.");
        slider("Minimum saving",1,15,prefs.number("saving",3)," min",v->prefs.numberSet("saving",v));
        option("weather","Weather along the route","Send rounded midpoint and destination coordinates to Open-Meteo every 15 minutes. Current conditions only.");
        option("speedWarn","Speed warnings","Show speed-limit reductions and overspeed alerts where limits are available.");
        option("cameras","Camera and section alerts","Uses imported points only. Check local restrictions before enabling.");

        section("Map");
        choice("Map colours", new String[]{"Light", "Dark", "Dark from sunset to sunrise",
                "Follow the car's day and night theme"}, prefs.theme(), prefs::setTheme);
        toggle("Turn the map to face the way ahead", "While following the car", prefs.headingUp(),
                prefs::setHeadingUp);

        section("Directions");
        toggle("Avoid tolls", null, prefs.avoidTolls(), prefs::setAvoidTolls);
        toggle("Avoid highways", null, prefs.avoidHighways(), prefs::setAvoidHighways);

        section("Trip recovery");
        option("cacheRoutes", "Keep recent routes offline", "Eight started routes for seven days. Only previously viewed map tiles are cached.");
        option("preferSaved", "Prefer saved routes", "When a matching route is cached, preview it without asking a router. Live traffic will be unavailable.");
        option("autoResume","Restart interrupted guidance","Requires unfinished trips. Restarts after a fresh position within two hours of the last journey update.");
        option("resume", "Offer unfinished trips", "Suggest interrupted destinations for 24 hours");
        option("predict", "Suggest familiar trips", "After two matching trips in the same departure time slot");
        option("park", "Remember likely parking", "After driving and then stopping for three minutes outside guidance");
        option("alerts", "Spoken trip alerts", "One alert for a low arrival charge or a significantly faster route");
        padded(button("Clear trip history and parking", false, v -> {
            prefs.clearTrips();
            new Thread(() -> RouteArchive.forCache(getCacheDir()).clear()).start();
            changed();
            toast("Trip history cleared");
        }));
        section("Your usual routes");
        toggle("Learn and use my usual routes", "Each route you follow to the end is remembered. Next time you go "
                + "there from along the way, it's offered first.", prefs.usualRoutes(), prefs::setUsualRoutes);
        statusRow("Learned", () -> {
            int n = UsualRoutes.get(this).size();
            return n == 0 ? "None yet" : n == 1 ? "1 route" : n + " routes";
        }, s -> s.startsWith("None") ? OFF : GOOD);
        rowNote("If you usually take a different way, it wins after you've driven it a couple of times. "
                + "Kept on this device only.");
        padded(button("Forget my usual routes", false, v -> {
            UsualRoutes.get(this).forgetAll();
            toast("Usual routes forgotten");
        }));

        section("Floating window");
        choice("During guidance",new String[]{"Standard","Compact","Expanded","HUD and voice only","Automatic"},prefs.number("windowMode",0),i->prefs.numberSet("windowMode",i));
        String[] shared=getPackageManager().getSystemSharedLibraryNames();
        if(getPackageManager().hasSystemFeature("android.hardware.type.automotive") ||
                (shared!=null && java.util.Arrays.asList(shared).contains("android.car")))
            option("wheel","Use vehicle speed during GPS gaps","Estimate turn distance for up to ten seconds");
        option("fixedZoom","Keep manual zoom","When off, zoom follows speed and distance to the next turn");
        option("keepTools","Always show map controls","Otherwise tap the map to reveal them");
        toggle("Start with the car", "Opens the floating map when the car starts (needs location all the time)",
                prefs.startOnBoot(), prefs::setStartOnBoot);
        padded(button("Put the map back in its starting place", false, v ->
                MapService.send(this, MapService.ACTION_RESET_POSITION)));
    }

    private void buildTraffic() {
        section("TomTom traffic");
        toggle("Use TomTom","Turn off to keep the saved key and use standard routing",!prefs.option("noTomTom"),on->{
            prefs.option("noTomTom",!on);
            recreate();
        });
        if(prefs.option("noTomTom"))return;
        rowNote("Get one at developer.tomtom.com (free account, no card needed) and paste it here. "
                + "It's kept only on this device.");
        EditText keyBox = field("TomTom API key", prefs.tomtomKey());
        padded(button("Save and test the key", true, v -> {
            final String key = keyBox.getText().toString().trim();
            prefs.setTomtomKey(key);
            changed();
            if (key.isEmpty()) {
                toast("Key removed. Back to OpenStreetMap.");
                return;
            }
            toast("Testing the key…");
            new Thread(() -> {
                final String problem = Router.testKey(key);
                handler.post(() -> toast(problem == null ? "The key works. TomTom is on." : problem));
            }).start();
        }));
        statusRow("Status", this::trafficStatus, s -> prefs.tomtomKey().isEmpty() ? OFF
                : s.contains("didn't") || s.contains("couldn't") || s.contains("used up") ? WARN : GOOD);
        section("On the map");
        toggle("Show traffic", "Colours along the roads (also the 🚦 button on the map)", prefs.traffic(),
                prefs::setTraffic);
        choice("Update the traffic", new String[]{"Every 2 minutes", "Every 5 minutes", "Every 10 minutes",
                        "Every 15 minutes", "Never: only load traffic for new areas"},
                prefs.trafficRefresh(), prefs::setTrafficRefresh);
        rowNote("Less often uses less of the free allowance.");
        toggle("Show incidents", "And warn about those on the route", prefs.incidents(), prefs::setIncidents);

        section("This month's requests");
        for (int i = 0; i < Usage.kinds(); i++) usageRow(i);
        rowNote("Counted by this app on this device, from the 1st of each month. TomTom's own dashboard "
                + "is the final word.");
    }

    private void buildHud() {
        newPage("Display");
        section("Map appearance");
        choice("Accent colour",new String[]{"Ocean","Jade","Iris","Copper"},prefs.number("accent",0),i->{
            prefs.numberSet("accent",i);
            recreate();
        });
        choice("Window layout",new String[]{"Floating","Left split","Right split"},prefs.number("dock",0),i->prefs.numberSet("dock",i));
        slider("Split width",35,75,prefs.number("split",50),"%",v->prefs.numberSet("split",v));
        slider("Panel opacity",55,100,prefs.number("glass",100),"%",v->prefs.numberSet("glass",v));
        if(Build.VERSION.SDK_INT>=31 && getWindowManager().isCrossWindowBlurEnabled())
            option("blur","Blur behind panels","Applies to translucent controls");
        toggle("Quick destination shortcuts","Home, work, parking and favourites",!prefs.option("noShortcuts"),on->prefs.option("noShortcuts",!on));
        rowNote("Tap the expand button to fill the screen. Tap it again to restore your layout.");
        if(!hudAvailable){
            rowNote("No active HUD detected. You can still arrange the panels below.");
        }

        section("Head-up display");
        toggle("Use the HUD", "Directions and the mini map while following a route", prefs.hud(), prefs::setHud);
        toggle("Mini map of the route ahead", null, prefs.hudMap(), prefs::setHudMap);
        slider("Brightness", 20, 100, prefs.hudOpacity(), "%", prefs::setHudOpacity);
        slider("Mini map opacity", 15, 100, prefs.number("mapAlpha", 100), "%", v -> prefs.numberSet("mapAlpha", v));
        choice("Layout",new String[]{"Navigation","Minimal","Cruise"},prefs.number("layout",prefs.option("minimal")?1:0),i->prefs.numberSet("layout",i));
        if(getSystemService(android.hardware.SensorManager.class).getDefaultSensor(android.hardware.Sensor.TYPE_LIGHT)!=null)
            option("autoLight","Adapt to ambient light","Uses the light sensor when available. The brightness slider sets the maximum.");
        option("cruise", "Simplify at cruising speed", "Above 85 km/h when the next turn is over 1.5 km away");
        if(hudAvailable)padded(button("Show a sample on the HUD for 20 seconds", false, v -> {
            if (!MapService.running) {
                toast("Start the floating map first");
                return;
            }
            MapService.send(this, MapService.ACTION_HUD_TEST);
        }));

        section("When not following a route");
        choice("The HUD shows", new String[]{"Nothing", "Map of the roads around the car",
                "Now playing on Spotify", "Time and date", "Now playing, and time and date"}, prefs.hudIdle(), i -> {
            prefs.setHudIdle(i);
            if (hudLayout != null) hudLayout.reload();
        });
        section("Factory speedometer");
        slider("Reserved centre width",30,60,prefs.centreWidth(),"%",value->{
            prefs.numberSet("centreWidth",value);
            if(hudLayout!=null)hudLayout.reload();
        });
        rowNote("The shaded strip always stays clear, including on the idle map. Check the width while parked.");

        section("Panel layout");
        rowNote("Drag a panel to move it or use the corner to resize. Drag across the centre to swap sides.");
        final HudLayoutView layout = new HudLayoutView(this, prefs, new HudLayoutView.Listener() {
            @Override
            public void onStart() {
                if (!MapService.running) {
                    toast("Start the floating map to see the panels on the HUD");
                } else if (!hudLayout.isIdle()) {
                    MapService.send(MainActivity.this, MapService.ACTION_HUD_TEST);
                } else {
                    // The card itself is already on the HUD while no route is being followed.
                    if (!prefs.hudMusic() && !prefs.hudClock()) {
                        toast("Choose Now playing or Time and date above to see them on the HUD");
                    }
                }
            }

            @Override
            public void onChange() {
                changed();
            }
        });
        hudLayout = layout;
        boolean startIdle = prefs.hudMusic() || prefs.hudClock();
        layout.setIdle(startIdle);
        segmented(new String[]{"Following a route", "Not following a route"}, startIdle ? 1 : 0,
                i -> layout.setIdle(i == 1));
        LinearLayout.LayoutParams layoutLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        layoutLp.setMargins(dp(16), dp(10), dp(16), dp(4));
        root.addView(layout, layoutLp);
        padded(button("Put the panels back where they started", false, v -> {
            prefs.resetHudBoxes();
            layout.reload();
            changed();
        }));

    }

    private void hudDiagnostics(){
        section("HUD diagnostics");
        statusRow("Status", () -> Hud.status, s -> s.startsWith("Showing") ? GOOD
                : s.equals("Off") || s.equals("Not started") ? OFF : WARN);
        choice("Kind of window", new String[]{"Second-screen window (as Zeekr Shortcut uses)",
                "Display-over-apps window"}, prefs.hudOverlay() ? 1 : 0, i -> prefs.setHudOverlay(i == 1));
        rowNote("Change it if the directions don't appear on top of what the car shows.");
        final List<Integer> displayIds = new ArrayList<>();
        List<String> displayNames = new ArrayList<>();
        displayIds.add(-1);
        displayNames.add("Find it automatically");
        for (Display d : getSystemService(DisplayManager.class).getDisplays()) {
            if (d.getDisplayId() == Display.DEFAULT_DISPLAY) continue;
            Point size = Hud.realSize(d);
            displayIds.add(d.getDisplayId());
            displayNames.add("Display " + d.getDisplayId() + " (" + size.x + " x " + size.y + ")");
        }
        int chosen = Math.max(0, displayIds.indexOf(prefs.hudDisplay()));
        choice("HUD display", displayNames.toArray(new String[0]), chosen,
                i -> prefs.setHudDisplay(displayIds.get(i)));
        rowNote("Black is unlit on a HUD, so only the arrow, text and route line show.");
    }

    private void buildSpotify() {
        section("Spotify");
        toggle("Spotify on the map and HUD","Keep your sign-in when disabled",!prefs.option("noSpotify"),enabled->{
            prefs.option("noSpotify",!enabled);
            recreate();
        });
        if(prefs.option("noSpotify"))return;
        option("miniPlayer","Spotify mini-player","Album artwork and controls appear in map windows at least 430 dp tall. Uses the active Spotify device.");
        rowNote("The map, idle HUD and assistant share one Spotify sign-in.");
        statusRow("Status", this::spotifyStatus, s -> s.equals("not set up") || s.equals("Signed out") ? OFF
                : s.contains("signed in") || s.contains("Playing") || s.contains("playing") ? GOOD : WARN);
        if (Spotify.oldSignIn(prefs)) {
            rowNote("You signed in before Car Maps 2.24, so Claude Drive can only see what's playing with "
                    + "this sign-in. Sign in again to let Claude Drive control your music too.");
        }
        EditText spotifyBox = field("Spotify Client ID", prefs.spotifyClientId());
        padded(button("Save the Client ID and sign in", true, v -> {
            String id = spotifyBox.getText().toString().trim();
            if (!id.equals(prefs.spotifyClientId())) prefs.signOutSpotify();
            prefs.setSpotifyClientId(id);
            if (id.isEmpty()) {
                toast("Client ID removed");
                changed();
                return;
            }
            startActivity(new Intent(this, SpotifyLoginActivity.class));
        }));
        LinearLayout pair = new LinearLayout(this);
        pair.setOrientation(LinearLayout.HORIZONTAL);
        pair.setPadding(dp(16), dp(4), dp(16), dp(12));
        TextView browser = button("Sign in using the browser", false, v -> {
            String id = spotifyBox.getText().toString().trim();
            if (!id.equals(prefs.spotifyClientId())) prefs.signOutSpotify();
            prefs.setSpotifyClientId(id);
            if (id.isEmpty()) {
                toast("Type the Client ID first");
                return;
            }
            startActivity(new Intent(this, SpotifyLoginActivity.class)
                    .putExtra(SpotifyLoginActivity.EXTRA_BROWSER, true));
        });
        TextView signOut = button("Sign out", false, v -> {
            prefs.signOutSpotify();
            Spotify.status = "Signed out";
            toast("Signed out of Spotify");
            changed();
        });
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        pair.addView(browser, half);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        half2.leftMargin = dp(10);
        pair.addView(signOut, half2);
        root.addView(pair);

        section("Setting up (once)");
        step(1, "At developer.spotify.com/dashboard, create an app and choose Web API.");
        step(2, "Add this redirect URI to the app: " + Spotify.REDIRECT);
        step(3, "Copy the app's Client ID into the box above and sign in.");
        rowNote("Since February 2026 Spotify requires the app's owner to have Premium. If you sign in with a "
                + "different account, add it under the app's User Management.");
    }

    private void setup(int step) {
        String[] titles={"1 of 3 · Floating map","2 of 3 · Location","3 of 3 · Make it yours"};
        String[] messages={"Use Allow display over other apps on Driving. This lets the map stay above other apps.",
            "Allow precise location for guidance. Background access is optional for starting with the car.",
            "Choose a HUD layout in Display, set up local voice in Assistant and enter battery settings in Vehicle. Privacy-sensitive options start off."};
        new android.app.AlertDialog.Builder(this).setTitle(titles[step]).setMessage(messages[step])
            .setNegativeButton("Skip",null).setPositiveButton(step==2?"Done":"Next",(d,i)->{if(step<2)setup(step+1);}).show();
    }

    private void appointment() {
        if(checkSelfPermission(Manifest.permission.READ_CALENDAR)!=PackageManager.PERMISSION_GRANTED) {
            askOnce("calendar",new String[]{Manifest.permission.READ_CALENDAR},52);
            return;
        }
        new android.app.AlertDialog.Builder(this).setMessage("Search for the next calendar address using the selected routing provider?")
            .setNegativeButton("Cancel",null).setPositiveButton("Preview",(d,i)->toast(MapService.tripCommand("calendar"))).show();
    }

    private void openFile(int code) {
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),code);
    }

    private void saveFile(int code,String name) {
        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(code==62?"text/plain":"application/json")
            .putExtra(Intent.EXTRA_TITLE,name),code);
    }

    private void downloadRegion(String url) {
        if(!url.startsWith("https://")) {toast("Enter an HTTPS URL");return;}
        toast("Downloading region");
        new Thread(()->{
            try {
                java.net.HttpURLConnection c=(java.net.HttpURLConnection)new java.net.URL(url).openConnection();
                c.setConnectTimeout(10000); c.setReadTimeout(30000); c.setInstanceFollowRedirects(false);
                try(java.io.InputStream in=c.getInputStream()){
                    Region.install(getFilesDir(),Region.read(in,12000000),true);
                } finally { c.disconnect(); }
                runOnUiThread(()->{changed();toast(Region.status);});
            } catch(Exception e){runOnUiThread(()->toast("Download failed. Check the region URL and format."));}
        }).start();
    }

    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK || data==null || data.getData()==null || request<61 || request>64)return;
        Uri file=data.getData();
        new Thread(()->{
            try {
                if(request==61 || request==64) {
                    try(java.io.InputStream in=getContentResolver().openInputStream(file)){
                        if(request==61) Region.install(getFilesDir(),Region.read(in,12000000),true);
                        else prefs.restore(new org.json.JSONObject(Region.read(in,65536)));
                    }
                } else {
                    String content=request==62?"Car Maps "+Updater.currentVersion(this)+"\nAndroid "+Build.VERSION.SDK_INT+
                        "\nGPS "+MapService.gpsStatus+"\nHUD "+Hud.status+"\nRoute "+MapService.routeStatus+
                        "\nGuidance "+MapService.guideStatus+"\nEnergy "+MapService.evStatus+"\n":prefs.backup().toString(2);
                    try(java.io.OutputStream out=getContentResolver().openOutputStream(file,"wt")){
                        out.write(content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                }
                runOnUiThread(()->{toast("Done");changed();if(request==64)recreate();});
            } catch(Exception ex){runOnUiThread(()->toast("Could not read or write this file. Check the format."));}
        }).start();
    }

    private void buildVehicle() {
        newPage("Vehicle");
        section("Energy and charging");
        statusRow("Battery",()->MapService.evStatus,s->OFF);
        statusRow("Charging",()->MapService.chargingStatus,s->OFF);
        option("learnEnergy","Learn average consumption","Use drives of 15 km or more with a measured battery drop of five percentage points or more");
        slider("Charge target",40,100,prefs.number("target",80),"%",v->prefs.numberSet("target",v));
        slider("Energy price",0,150,prefs.number("cents",30)," ¢/kWh",v->prefs.numberSet("cents",v));
        section("Electric vehicle");
        option("ev", "Estimate charge at arrival", "Use a vehicle reading if available. Otherwise set departure charge before each trip.");
        slider("Manual departure charge", 0, 100, prefs.number("departure", 80), "%", v -> prefs.numberSet("departure", v));
        slider("Usable capacity", 20, 160, prefs.number("capacity", 75), " kWh", v -> prefs.numberSet("capacity", v));
        slider("Average consumption", 8, 45, prefs.number("usage", 20), " kWh/100 km", v -> prefs.numberSet("usage", v));
        slider("Arrival reserve", 5, 40, prefs.number("reserve", 15), "%", v -> prefs.numberSet("reserve", v));
        rowNote("Estimates assume constant consumption. Check the car's range and verify charging access and availability.");


        section("Charger filters");
        slider("Minimum power",0,350,prefs.number("minPower",0)," kW",v->prefs.numberSet("minPower",v));
        slider("Maximum price (0 for any)",0,150,prefs.number("maxPrice",0)," ¢/kWh",v->prefs.numberSet("maxPrice",v));
        option("availableOnly","Recently reported available","Requires charger data updated within 15 minutes");
        EditText plug=field("Connector, e.g. CCS2",prefs.value("connector"));
        EditText network=field("Network",prefs.value("network"));
        EditText battery=field("Home Assistant battery sensor (%)",prefs.value("socEntity"));
        EditText power=field("Home Assistant charge power sensor (kW)",prefs.value("powerEntity"));
        padded(button("Save filters and sensors",false,v->{
            prefs.value("connector",plug.getText().toString().trim());
            prefs.value("network",network.getText().toString().trim());
            prefs.value("socEntity",battery.getText().toString().trim());
            prefs.value("powerEntity",power.getText().toString().trim());
            changed(); toast("Saved");
        }));
        section("Journey log");
        option("history","Save trip summaries","Keep up to 40 completed or stopped legs on this device");
        padded(button("View trip history",false,v->new android.app.AlertDialog.Builder(this).setTitle("Recent trips")
            .setMessage(prefs.value("history").isEmpty()?"No recorded trips":prefs.value("history")).setPositiveButton("Done",null).show()));
        statusRow("Parked",()->prefs.place("parked")==null?"No saved position":Geo.duration(Math.max(0,System.currentTimeMillis()-prefs.time("parkingAt"))/1000)+" ago",s->OFF);
        padded(button("Share walking directions to parked car",false,v->{
            Router.Dest d=prefs.place("parked");
            if(d==null){toast("No saved position");return;}
            startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,
                    "https://www.google.com/maps/dir/?api=1&travelmode=walking&destination="+d.lat+","+d.lng),"Walking directions"));
        }));
    }

    private void buildAbout() {
        newPage("Advanced");
        section("Routing and storage");
        choice("Routing provider",new String[]{"Automatic","Valhalla","Local region"},prefs.number("provider",0),i->prefs.numberSet("provider",i));
        statusRow("Region",()->Region.status,s->OFF);
        padded(button("Import a region or road alerts",false,v->openFile(61)));
        EditText url=field("HTTPS region JSON address","");
        padded(button("Download region",false,v->downloadRegion(url.getText().toString().trim())));
        rowNote("Local mode uses the imported graph. Verify coverage and restrictions before relying on a route.");
        slider("Tile cache",50,1000,prefs.number("diskMB",150)," MB",v->prefs.numberSet("diskMB",v));
        section("Connectivity");
        padded(button("WireGuard settings",false,v->startActivity(new Intent(this,dev.claudedrive.MainActivity.class).putExtra("vpn",true))));
        hudDiagnostics();
        diagnostics();
        padded(button("Export diagnostics",false,v->saveFile(62,"car-maps-diagnostics.txt")));
        section("Backup and updates");
        padded(button("Back up settings",false,v->saveFile(63,"car-maps-settings.json")));
        padded(button("Restore settings",false,v->openFile(64)));
        rowNote("Backups contain display, navigation and energy preferences. Accounts, locations, automation permissions and credentials are excluded.");
        choice("Update channel",new String[]{"Stable","Include previews"},prefs.number("channel",0),v->prefs.numberSet("channel",v));
        section("Car Maps");
        statusRow("Version", () -> Updater.currentVersion(this), s -> ACCENT);
        updater = new Updater(this, prefs);
        padded(button("Check for updates", true, v -> updater.checkNow()));

        section("Screens this car has");
        TextView displays = rowNote("");
        displays.setTextColor(TEXT);
        live.add(() -> displays.setText(Hud.describeDisplays(this)));
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onDestroy() {
        if (updater != null) updater.shutdown();
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(tick);
        // In front now, so Android lets Claude have the microphone.
        if (MapService.running) dev.claudedrive.OverlayService.startIfWanted(this);
        dev.claudedrive.OverlayService.regainMicrophoneIfBlocked(this);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        super.onPause();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        changed();
        refreshStatus();
    }

    /** A setting changed: tell the running service. */
    private void option(String key, String title, String detail) {
        toggle(title, detail, prefs.option(key), value -> prefs.option(key, value));
    }

    private void changed() {
        if (hudLayout != null) hudLayout.invalidate();
        MapService.send(this, MapService.ACTION_REFRESH);
    }

    private void refreshStatus() {
        for (Runnable r : live) r.run();
    }

    private String spotifyStatus() {
        if (!Spotify.status.isEmpty()) return Spotify.status;
        if (Spotify.signedIn(prefs)) return "signed in";
        return Spotify.claudeDriveSignedIn(this) ? "signed in through Claude Drive" : "not set up";
    }

    private String trafficStatus() {
        if (prefs.tomtomKey().isEmpty()) return "Off (no key), using OpenStreetMap";
        String traffic = !prefs.traffic() ? "Map traffic: switched off"
                : TileMap.trafficStatus.isEmpty() ? "Map traffic: not started" : TileMap.trafficStatus;
        StringBuilder out = new StringBuilder();
        for (String part : new String[]{TileMap.mapStatus, traffic, Router.searchStatus, Router.trafficStatus}) {
            if (!part.isEmpty()) out.append(out.length() > 0 ? "\n" : "").append(part);
        }
        return out.toString();
    }

    // ------------------------------------------------------------------ building blocks

    private void newPage(String title) {
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        pages.add(page);
        TextView t = text(title, 28, true);
        t.setPadding(dp(4), 0, 0, dp(8));
        page.addView(t);
    }

    /** A note under the page title, outside any card. */
    private void pageNote(String s) {
        TextView t = note(s);
        t.setPadding(dp(4), 0, dp(4), dp(4));
        page.addView(t);
    }

    /** Starts a new card on the page, with an optional small title above it. @return the card */
    private LinearLayout section(String title) {
        if (title != null) {
            TextView t = text(title.toUpperCase(Locale.getDefault()), 13, true);
            t.setTextColor(ACCENT);
            t.setLetterSpacing(0.08f);
            t.setPadding(dp(8), dp(22), 0, dp(8));
            page.addView(t);
        }
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(18));
        card.setBackground(bg);
        card.setPadding(0, dp(4), 0, dp(4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (title == null) lp.topMargin = dp(10);
        page.addView(card, lp);
        if(title!=null && !title.equals("Needs your permission")){
            TextView heading=(TextView)page.getChildAt(page.getChildCount()-2);
            String name=heading.getText().toString();
            card.setTag(heading);
            heading.setOnClickListener(v->{
                boolean expand=card.getVisibility()==View.GONE;
                card.setVisibility(expand?View.VISIBLE:View.GONE);
                heading.setText(name+(expand?"  −":"  +"));
            });
            heading.setText(name+"  −");
            finder.add(title,pages.size()-1,heading,card);
            if(title.contains("diagnostics") || title.equals("Diagnostics") || title.startsWith("Setting")
                    || title.startsWith("Screens") || title.equals("This month's requests")
                    || title.equals("Panel layout") || title.equals("Charger filters"))heading.performClick();
        }
        root = card;
        return card;
    }

    /** Adds a row to the current card, with a thin line above it if it isn't the first. */
    private void row(View v) {
        if (root.getChildCount() > 0) {
            View line = new View(this);
            line.setBackgroundColor(LINE);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
            lp.setMargins(dp(16), 0, dp(16), 0);
            root.addView(line, lp);
        }
        root.addView(v);
    }

    private TextView text(String s, int sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(TEXT);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView note(String s) {
        TextView t = text(s, 14, false);
        t.setTextColor(DIM);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    /** Small grey text inside the current card, without a line above it. */
    private TextView rowNote(String s) {
        TextView t = note(s);
        t.setPadding(dp(16), dp(6), dp(16), dp(12));
        root.addView(t);
        return t;
    }

    private View dot() {
        View d = new View(this);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(OFF);
        d.setBackground(g);
        d.setLayoutParams(new LinearLayout.LayoutParams(dp(12), dp(12)));
        return d;
    }

    private static void tint(View dot, int colour) {
        ((GradientDrawable) dot.getBackground()).setColor(colour);
    }

    private interface Source {
        String get();
    }

    private interface Colour {
        int of(String s);
    }

    /** A label, a coloured dot and a live value. */
    private void statusRow(String label, Source value, Colour colour) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(dp(16), dp(14), dp(16), dp(14));
        TextView l = text(label, 16, false);
        l.setMinWidth(dp(110));
        r.addView(l);
        View d = dot();
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(10), dp(10));
        dlp.setMargins(0, dp(6), dp(10), 0);
        r.addView(d, dlp);
        TextView v = text("", 15, false);
        v.setTextColor(DIM);
        r.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row(r);
        live.add(() -> {
            String s = value.get();
            v.setText(s);
            tint(d, colour.of(s));
        });
    }

    private void usageRow(int kind) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout top = new LinearLayout(this);
        TextView l = text(Usage.name(kind), 16, false);
        top.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView n = text("", 14, false);
        n.setTextColor(DIM);
        top.addView(n);
        r.addView(top);
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8));
        blp.topMargin = dp(8);
        r.addView(bar, blp);
        row(r);
        live.add(() -> {
            int used = Usage.count(kind), free = Usage.free(kind);
            double part = used / (double) free;
            n.setText(String.format(Locale.US, "%,d of %,d", used, free));
            bar.setProgress((int) Math.min(1000, Math.round(part * 1000)));
            bar.setProgressTintList(ColorStateList.valueOf(part >= 0.9 ? 0xFFE5534B : part >= 0.6 ? WARN : ACCENT));
        });
    }

    private void step(int number, String s) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(dp(16), dp(12), dp(16), dp(12));
        TextView n = text(String.valueOf(number), 14, true);
        n.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(0xFF243A57);
        n.setBackground(g);
        n.setTextColor(ACCENT);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(dp(28), dp(28));
        nlp.rightMargin = dp(14);
        r.addView(n, nlp);
        TextView t = text(s, 15, false);
        t.setTextIsSelectable(true);
        r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row(r);
    }

    private TextView button(String label, boolean primary, View.OnClickListener l) {
        TextView b = text(label, 16, true);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(56));
        b.setPadding(dp(18), dp(8), dp(18), dp(8));
        b.setTextColor(primary ? 0xFFFFFFFF : TEXT);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(primary ? PRIMARY : SECONDARY);
        bg.setCornerRadius(dp(14));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), bg, null));
        b.setClickable(true);
        b.setOnClickListener(l);
        return b;
    }

    /** Adds a full-width button to the current card, with room around it. */
    private void padded(TextView b) {
        FrameLayout f = new FrameLayout(this);
        f.setPadding(dp(16), dp(8), dp(16), dp(10));
        f.addView(b, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(f);
        if(b.length()>0)finder.add(b.getText().toString(),pages.size()-1,f,root);
    }

    private EditText field(String hint, String value) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setTextSize(17);
        e.setTextColor(TEXT);
        e.setHintTextColor(FAINT);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        e.setTypeface(Typeface.DEFAULT);   // that input type otherwise switches to a typewriter font
        e.setText(value);
        e.setMinHeight(dp(56));
        e.setPadding(dp(16), 0, dp(16), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF12161A);
        bg.setCornerRadius(dp(12));
        bg.setStroke(1, LINE);
        e.setBackground(bg);
        FrameLayout f = new FrameLayout(this);
        f.setPadding(dp(16), dp(6), dp(16), dp(4));
        f.addView(e, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));
        root.addView(f);
        finder.add(hint,pages.size()-1,f,root);
        return e;
    }

    private void toggle(String label, String hint, boolean value, BoolSetter setter) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(64));
        r.setPadding(dp(16), dp(10), dp(16), dp(10));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(text(label, 17, false));
        if (hint != null) {
            TextView h = note(hint);
            h.setPadding(0, dp(2), 0, 0);
            texts.addView(h);
        }
        r.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch s = new Switch(this);
        s.setChecked(value);
        s.setOnCheckedChangeListener((v, on) -> {
            setter.set(on);
            changed();
        });
        r.addView(s);
        // The whole row flips the switch, not just the switch itself.
        r.setOnClickListener(v -> s.toggle());
        r.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), null,
                new android.graphics.drawable.ColorDrawable(0xFFFFFFFF)));
        finder.add(label,pages.size()-1,r,root);
        row(r);
    }

    private void choice(String label, String[] options, int value, IntSetter setter) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(64));
        r.setPadding(dp(16), dp(6), dp(8), dp(6));
        r.addView(text(label, 17, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Spinner sp = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, options);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sp.setAdapter(adapter);
        sp.setSelection(Math.max(0, Math.min(options.length - 1, value)));
        sp.setMinimumHeight(dp(56));
        sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            private boolean first = true;

            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (view instanceof TextView) {
                    ((TextView) view).setTextColor(ACCENT);
                    ((TextView) view).setTextSize(16);
                }
                if (first) {
                    first = false;   // the spinner reports its starting value once
                    return;
                }
                setter.set(position);
                changed();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        // Long option names would squash the label, so the list takes at most a bit over half the row.
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        r.addView(sp, slp);
        r.post(() -> {
            int max = Math.round(r.getWidth() * 0.58f);
            if (max>0 && sp.getWidth() > max) {
                slp.width = max;
                sp.setLayoutParams(slp);
            }
        });
        finder.add(label,pages.size()-1,r,root);
        row(r);
    }

    private void slider(String label, int min, int max, int value, String unit, IntSetter setter) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(dp(16), dp(12), dp(16), dp(6));
        LinearLayout top = new LinearLayout(this);
        top.addView(text(label, 17, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView v = text(value + unit, 16, true);
        v.setTextColor(ACCENT);
        top.addView(v);
        r.addView(top);
        SeekBar bar = new SeekBar(this);
        bar.setMax(max - min);
        bar.setProgress(value - min);
        bar.setMinimumHeight(dp(48));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser) return;
                v.setText((progress + min) + unit);
                setter.set(progress + min);
                changed();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        r.addView(bar);
        finder.add(label,pages.size()-1,r,root);
        row(r);
    }

    /** A row of buttons of which one is chosen, like tabs within a card. */
    private void segmented(String[] options, int value, IntSetter setter) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(dp(4), dp(4), dp(4), dp(4));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF12161A);
        bg.setCornerRadius(dp(14));
        r.setBackground(bg);
        final TextView[] parts = new TextView[options.length];
        final Runnable[] paint = new Runnable[1];
        final int[] chosen = {value};
        for (int i = 0; i < options.length; i++) {
            final int index = i;
            TextView t = text(options[i], 15, true);
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(dp(48));
            t.setOnClickListener(x -> {
                chosen[0] = index;
                paint[0].run();
                setter.set(index);
            });
            parts[i] = t;
            r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        paint[0] = () -> {
            for (int i = 0; i < parts.length; i++) {
                boolean on = i == chosen[0];
                GradientDrawable g = new GradientDrawable();
                g.setColor(on ? PRIMARY : 0x00000000);
                g.setCornerRadius(dp(11));
                parts[i].setBackground(g);
                parts[i].setTextColor(on ? 0xFFFFFFFF : DIM);
            }
        };
        paint[0].run();
        FrameLayout f = new FrameLayout(this);
        f.setPadding(dp(16), dp(4), dp(16), 0);
        f.addView(r, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(f);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
