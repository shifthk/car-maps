# Car Maps

Floating Android navigation for the Zeekr 7X, with on-screen and HUD directions, offline journey replay, voice commands and optional Home Assistant and TomTom integration.

## 5.0 preview

[Install and test the preview](docs/5.0.md) · [Desktop simulator and region builder](simulator/README.md)

Plan a multi-stop drive, compare route changes, customise the HUD and review energy use. Local routing is experimental and requires a small imported road network. The included network uses invented roads.

## 4.0 preview

[Setup, compatibility and test guide](docs/preview.md) · [Desktop simulator](simulator/README.md) · [Watch the replay](docs/journey.gif)

[HUD settings on Android 15](docs/hud-settings.png) · [Optional garage prompt](docs/garage.yaml)

This preview adds close-turn guidance, simpler HUD modes, saved route recovery, EV arrival estimates, stop comparisons, local commands and optional parking and trip suggestions. Tap the instruction text during guidance to find a stop. Enable optional features in **Map and directions**. This build still needs validation on the car.

![Desktop journey replay showing matched positions and remaining distance](docs/replay.png)

## 3.3 navigation and replay

The [desktop journey simulator](simulator/README.md) runs the same route matching and guidance logic as the Android app. It includes five offline examples and CSV replay. Run `./gradlew :app:testDebugUnitTest :simulator:test :simulator:jar :app:assembleDebug` to test and build both.

Guidance weighs heading and recent progress on adjacent roads. Arrival needs reliable readings at least one second apart within 35 m of the route endpoint and within 20 m of the road. After ten seconds without a usable position the HUD and floating window clear turn guidance until a fresh fix arrives. Failed off-route requests retry after 8, 16, 32 and then 60 seconds while positions keep arriving. These behaviours were checked with synthetic traces. Device, HUD and live driving validation are still outstanding.

An OpenStreetMap map in a floating window for an Android car screen (built for the Zeekr 7X), with turn-by-turn directions and a mini map on the head-up display. With your own free TomTom key, the map, search, routes and live traffic all come from TomTom. Without one, the map, search and routes come from OpenStreetMap, with nothing to sign up for and no traffic.

- **Floating window**: a map drawn over every other app, with a search box above it. Opening the app puts its round button on the screen.
  - Tap the round button on the window's top right corner to hide or show the map.
  - Hold the round button to talk to Claude (see below).
  - Drag the round button to move the window; drag the grip in the bottom left corner to resize it.
  - Drag the map to move it, pinch or double-tap to zoom. The ◎ button goes back to following the car.
  - The **N / ▲** button switches between north up and turning the map so the way ahead is up while it follows the car (place names on the map turn with it).
  - The **$** button switches between allowing and avoiding toll roads (crossed out in red while avoiding). If a route is showing or being followed, it is worked out again straight away.
- **Saved places**: buttons for Home, Work and your favourites sit under the search box. Tap ☆ beside any search result or recent place to save it; hold a saved button to change or clear it.
- **Finding somewhere**: type in the search box (results appear as you type, nearest first), pick one of your recent places, or hold a finger on the map to drop a pin.
- **Claude, the voice assistant** (merged in from [Claude Drive](https://github.com/shifthk/ClaudeDrive), in the package `dev.claudedrive`): hold the map's round button, or say "Hey Claude", and ask. The button turns clay coloured while Claude listens (the ring grows with your voice), thinks (a spinning arc) and talks; tap it then to finish listening or stop. Answers show in a card beside the button and are spoken. Claude can start guidance on this map, read the car's speed, battery and location, search the web, play and control Spotify, control Home Assistant and bring up a WireGuard VPN. Sign in and set it up under **Claude** in the settings.
- **From other apps**: Car Maps accepts map links (`geo:` and Google Maps `google.navigation:` links), so a calendar or a message can send it a destination. The map opens, finds the place and shows the routes; a navigation link also starts guidance straight away.
- **Route**: the app draws up to three driving routes, with a button for each showing its time, distance and whether it has tolls. Tap one to choose it, then **Start**.
- **Day and night**: the map goes dark at sunset and light at sunrise where the car is; settings can fix it light or dark, or follow the car's own theme.
- **Guidance**: the next turn shows in the bar under the map, on the HUD (arrow, distance, instruction, arrival time, and a mini map of the route ahead with the car pointing up), and is spoken if the car has a text-to-speech engine. Leave the route and it finds a new one.

- **TomTom (optional)**: enter a free TomTom key in the settings and:
  - the map is TomTom's (with its own night map when **Dark map** is on), with traffic colours along the roads (the 🚦 button on the map turns them on and off);
  - search results come from TomTom;
  - routes and arrival times come from TomTom and allow for current traffic;
  - while you drive, the route is re-checked every three minutes, so it changes if a faster way opens up.
  - the speed limit shows on the map, turning red when you are over it;
  - before junctions with marked lanes, a row of arrows on the map and the HUD shows which lanes to be in;
  - crashes, roadworks and closures show as markers on the map, and one on your route is announced a few kilometres ahead.
  - If TomTom turns the key away or its allowance runs out, each part falls back to its OpenStreetMap equivalent. With no key, arrival times assume clear roads.

## How it works

| Part | What it does |
| --- | --- |
| `TileMap` | The map itself: draws map tiles natively (TomTom's with a key, otherwise OpenStreetMap's standard tiles), with traffic, the route, destination and car on top. Tiles are kept on disk (OpenStreetMap's for two weeks, TomTom's for one). |
| `Router` | Place search and driving routes: TomTom (with traffic) when a key is set, otherwise Photon (run by Komoot) and the Valhalla server run by FOSSGIS. |
| `Nav` | Follows the route by GPS: snaps the position to the route line, finds the next turn, notices when the car leaves the route. |
| `Hud` | Finds the HUD display and draws on it. |
| `HudLayoutView` | The drag-to-place picture of the HUD in settings. |
| `Spotify`, `SpotifyLoginActivity`, `SpotifyShareProvider` | Signing in to Spotify (PKCE, loopback redirect), reading what's playing, and sharing one sign-in with Claude Drive (either app lends a short-lived token to the other, only if both are signed with the same key). |
| `UsualRoutes` | Remembers the way the car went on each route followed to the end, and gives it back for the router to follow next time. |
| `MapWindow` | The floating window: search box, results, map, and the bar under it. |
| `MapService` | Foreground service tying these together. |
| `MainActivity` | Permissions and settings, including where the panel sits on the HUD. |
| `Updater` | Checks this repository's releases and installs a newer APK. |

**The HUD.** The 7X exposes its HUD to Android as a second display, 1440 x 480 (display 3 on the cars checked). The app opens a see-through, full-size second-screen window on it (a `Presentation`), the same kind zeekr-shortcut-car uses for its camera pictures. A HUD is a projection, so black is unlit and only the arrow, text and route line show. While following a route, the HUD shows the directions and the mini map, each in a box placed on a small picture of the HUD in settings (drag a box to move it, drag its corner to resize it; the HUD follows live). The arrow and text size themselves to fit their box. The space between the boxes is left for the car's own speed readout. With no route, a setting picks what the HUD shows: nothing; what's playing on Spotify (album picture, title, artist and progress, in a box of its own placed in the same editor, from Spotify's Web API through a Spotify app the user registers, whose owner needs Premium); the time and date (in a box of its own too); both Spotify and the time and date together, each in its own box; or the roads around the car (TomTom's night map with a key, OpenStreetMap's without, reduced to their roads: main roads amber, others pale blue, the rest see-through; never TomTom's traffic layer), turned so the way ahead is up, with an empty circle in the middle for the speed readout; a slider sets the circle's size. If the second-screen window doesn't come out on top of what the car shows, a setting switches to a "display over other apps" window. How to find and draw on the HUD was learned from [zeekr-shortcut-car](https://github.com/dts88/zeekr-shortcut-car) (dts88) and CAMCORDER (FerixzTanz); no code was copied from either (both are GPL-3.0).

**Usual routes.** Each route followed to the end is remembered as the line the car actually drove, filed under its destination; a journey that mostly matches one already kept adds to its count, so the way taken most often wins. Asked for a route to the same place from somewhere along that line, the app also asks the router for a route that follows it (TomTom supporting points; through-points for the OpenStreetMap router), offers it first as "Usual" and picks it unless it is more than 5 minutes (or 20%) slower than the fastest that day. While driving, reroutes and traffic re-checks keep to it as long as the car is on it. Kept in a file on the device; a setting turns it off and another forgets them.

**Without a key, the services are free community ones**, meant for light personal use: [OpenStreetMap's tile servers](https://operations.osmfoundation.org/policies/tiles/), [Photon](https://photon.komoot.io) and the [FOSSGIS Valhalla server](https://valhalla.openstreetmap.de). The app identifies itself to each, fetches only the tiles on screen, and keeps them on disk. Map data © OpenStreetMap contributors.

**TomTom.** Everything uses TomTom's public APIs with the key you enter, which is stored only on the device: [raster map tiles](https://docs.tomtom.com/map-display-api/documentation/raster/map-tile), [Fuzzy Search](https://docs.tomtom.com/search-api/documentation/search-service/fuzzy-search), the [raster traffic flow tiles](https://docs.tomtom.com/traffic-api/documentation/tomtom-maps/traffic-flow/raster-flow-tiles) drawn over the map (kept in memory only, fetched only for the part of the map on screen, and refreshed every 5 minutes by default; a setting picks 2, 5, 10 or 15 minutes, or never) and [Calculate Route](https://docs.tomtom.com/routing-api/documentation/tomtom-maps/calculate-route) with text instructions. TomTom gives each key a free monthly allowance of requests. The settings screen shows the app's own count of this month's requests against it (`Usage`), and its status line says if the allowance has run out.

## Build

JDK 17+ (Android Studio's bundled one works) and Android SDK platform 35.

```bash
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Set up on the car

1. Install the APK and open **Car Maps**.
2. Tap **Allow display over other apps**, then **Allow location**, then **Allow location all the time** (needed for the map to come back by itself when the car starts).
3. Tap **Start the floating map**.
4. Under **Head-up display**, drag the Directions and Mini map boxes on the HUD picture to place them; the HUD shows a sample while you do. The status lines at the top list every display the car reports and which one looks like the HUD; pick one by hand under **HUD display** if the automatic choice is wrong.

**Live traffic**: make a free account at [developer.tomtom.com](https://developer.tomtom.com) (no card needed), copy the API key it gives you, type it under **TomTom** in the settings and tap **Save and test the key**.

**Updates**: the settings screen checks for a newer release when it opens, and **Check for updates** does it on demand. The first time, Android asks you to allow Car Maps to install apps.

## Home Assistant

Car Maps can share where the car is and the trip it's on with your Home Assistant, and take destinations sent from there. The integration is in this repository, under `custom_components/car_maps`.

1. In Home Assistant, open **HACS**, choose **Custom repositories**, and add `https://github.com/shifthk/car-maps` with the type **Integration**. Download **Car Maps**, then restart Home Assistant. Or copy `custom_components/car_maps` into your Home Assistant's `config/custom_components` folder and restart.
2. Go to **Settings › Devices & services › Add integration › Car Maps** and name the car. Add one entry per car.
3. In Car Maps, enter your Home Assistant's address and a long-lived access token in Claude's settings, if they aren't there already. Then check that **Connect to Home Assistant** is on, under the **Home Assistant** settings tab. The app pairs itself with the free entry the first time it connects.

**What you get**, on the car's device:
- A tracker on the map, so zones and automations work as they do for a phone.
- Speed, plus heading (turned off by default).
- While guiding: destination, arrival time, distance remaining, time remaining and the next instruction.
- **Navigating** and **Connected** binary sensors.
- A **Send destination** text box and a **Stop navigation** button.

**Sending a destination**: use the `car_maps.navigate` action with one of these:
- `destination`: an address or place, searched for near the car.
- `latitude` and `longitude`.
- `entity_id`: a zone, person or tracker.

Add `start: false` to show the routes without starting guidance. `car_maps.stop_navigation` ends guidance.

```yaml
action: car_maps.navigate
data:
  entity_id: zone.work
```

**How it talks to Home Assistant**:
- It uses the normal Home Assistant API with your token: `POST /api/car_maps/update` for reports, and `GET /api/car_maps/commands` for destinations.
- Home Assistant holds that request open for up to 25 seconds, so a destination arrives within a second or two while the map is running.
- A destination is held for up to 30 minutes for a car that isn't connected. It's lost if Home Assistant restarts before the car picks it up.
- Position goes every 10 seconds while moving and every 2 minutes when parked.

## Historical test notes for versions 2.x

Version 2.0 (the OpenStreetMap map, search, the on-top HUD window and the updater) compiles, and the services it calls were checked to answer, but it has not been run on any device yet. Version 2.7's additions (saved places, route choices, the turning map, speed limits, lanes, incidents, automatic night colours) and version 2.8's HUD map around the car have not been run on a device either; 2.8's road filter was only checked on downloaded tiles of inner Sydney. The TomTom parts (map, search, routes and traffic, versions 2.1 and 2.2, and 2.7's limits, lanes and incidents) were written from TomTom's documentation and have not been run with a real key: the only check made was that TomTom's server turns away a wrong key. The earlier Google-based version was run on a tablet with a simulated HUD display; the route following, HUD picture and floating window mechanics carried over from it.

Never tested: anything on the car itself (whether it gives the app a GPS position, the real HUD, starting with the car) or while driving (turn progress, rerouting, arrival, speech).
