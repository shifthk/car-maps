# Car Maps 4.0 preview

This is a test build for a parked vehicle or an emulator. The Android package is `com.carmaps`. In-place updates require the same signing certificate as the installed build. Use a separate test device if certificates differ.

## First drive setup

![HUD settings verified on an Android 15 landscape emulator](hud-settings.png)

1. Open **Map and directions**. Enable **Keep recent routes offline** to save the next routes you start. The app stores up to eight routes in its private cache and rejects entries older than seven days. Android may clear the cache.
2. Turn on **Offer unfinished trips** to see a preview after an interruption of under 24 hours. Explicitly ending guidance clears the unfinished trip. **Suggest familiar trips** requires two completed journeys to the same place within a matching three-hour departure slot. Weekends and weekdays are separate. Tap **Preview** to inspect the route.
3. To try EV guidance, enable **Estimate charge at arrival**. Enter usable capacity, expected consumption, reserve and starting charge. The example defaults of 75 kWh, 20 kWh/100 km, 15% and 80% are placeholders. Replace them with your own values. A vehicle charge reading takes priority when available. Check the **EV** row on the overview. Without a reading, update manual charge before each leg, including after charging.
4. Use **Head-up display** to move and resize the map and directions. Set overall brightness and mini map opacity separately. **Minimal HUD** hides the footer and map. **Simplify at cruising speed** uses 85 km/h and 1.5 km to the next manoeuvre as thresholds. Near turns enlarge within 150 m. Lane arrows take priority over a second instruction. A second turn within 180 m is previewed for the last 300 m of the approach.
5. **Remember likely parking** saves a location after three stationary minutes outside guidance following motion over 5 m/s. A long stop can be mistaken for parking. Tap **Parked** to review the location. The manual voice command works separately.

### Offline scope

**Prefer saved routes** checks the archive before using the router. Otherwise a failed route request triggers the lookup. The car must be within 25 m of the saved line with an accuracy reading of 25 m or better, with matching avoidance options and destination. Confirm the preview before starting. Cached guidance includes route geometry and instructions. It omits live traffic, lanes and speed limits. The app reuses previously viewed tiles. Search, new routes, detours and stop lookups still need connectivity. There is no regional offline routing engine.

For gaps of 3–10 seconds the display estimates distance using the last speed. Estimated movement cannot complete a trip or issue a new manoeuvre. At 10 seconds guidance clears until GPS recovers. To remove optional saved routes, trip suggestions and parking, use **Clear trip history and parking**. Recents, learned routes, saved Home and Work, tiles and assistant history are separate.

## Stops and voice

Tap the instruction text during guidance, then **Find a charger** or **Find food**. The app checks up to three candidates near a point ahead, compares driving time via each stop and lists the smallest detour first. Selecting a stop replaces the current leg. **Continue** offers the original destination after the stop. Charger search filters by estimated range to reserve when EV mode is on. Plug compatibility, availability, charging time, weather, terrain and queues are not included. Verify against the vehicle and charging provider. Searches can make multiple routing requests.

Open **Claude → Local voice and microphone settings** to enable the microphone and download an offline recognizer. For disconnected use select that engine and an installed offline voice. The exact commands below run locally after transcription. Online search and Home Assistant actions still need their services. Other questions go to Claude only when signed in.

| Say | Effect |
| --- | --- |
| Take me home the quickest way / Take me to work | Confirm and request the fastest available route to a saved place |
| Is my usual way faster? | Compare alternatives from route selection |
| ETA | Remaining time and enabled charge estimate |
| Find a charger on the way / I'm hungry | Open detour choices |
| Continue my trip | Return to the original destination after a stop |
| Remember where I parked / Where did I park? | Save a precise position or preview a route back |
| Tell home my ETA | Confirm and queue the actual ETA |
| Mute directions / Unmute directions / Stop navigation | Change guidance |
| Pause music / Play music / Next track / Previous track | Send a media key to the active player |

## Home Assistant

Enable **Home arrival events** and the Home Assistant link only if wanted. Configure Home Assistant in Claude settings and save Home on the map. Listen for the event `car_maps_arrival`. Its fields are `device_id`, `kind` and `minutes`. A trip to Home can emit `eta` at 8–10 minutes and `near_home` within 150 m. A confirmed voice request emits `driver_eta` for the current trip. Check **Home events** for delivery status. Treat location events as prompts, not proof of identity. The [example automation](garage.yaml) offers an explicit garage action on a paired phone. It is disabled by default. No automations are installed by the APK.

## Verification matrix

| Target | Scope |
| --- | --- |
| Java 17+ desktop | Five synthetic replays and CSV import, including GPS loss, missed turns and false arrival tests |
| Android SDK 35 | Debug build and JVM tests. ARM64 and ARMv7 libraries only |
| Android 15 emulator | Installed and opened at 1600 × 900. Inspected overview, map settings and HUD controls. The final cold start took about 18 seconds under emulation. |
| Zeekr 7X | GPS quality, vehicle properties, HUD geometry, power cycling and audio remain unverified |
| External integrations | Real TomTom, charging searches, voice models and Home Assistant delivery need live checks |

For a parked test, verify the HUD sample and GPS status, then preview a short route. Start and stop it, try **Prefer saved routes** in the same location, and check the offline label. Test missing GPS with the desktop simulator. Verify manual battery estimates with known distances before relying on them.
