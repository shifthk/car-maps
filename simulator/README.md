# Car Maps 5.0 preview journey simulator

**Build region.cmd** converts a small OpenStreetMap XML file (.osm) into a new .json file alongside it. From Java 17 run `java -cp JourneySimulator.jar com.carmaps.RegionBuilder area.osm region.json`. The Android app imports this under Advanced. It omits turn restrictions and cannot validate legal access. Use region-demo.json only with simulated coordinates. The desktop replay itself uses the routes below.

Extract the whole Windows ZIP and double-click **Start simulator.cmd**. The launcher uses Java 17 or newer from JAVA_HOME, Android Studio or PATH. On any desktop with Java 17+, run `java -jar JourneySimulator.jar`.

Choose a journey, press **Play**, and drag the slider to revisit a second. Playback defaults to 4×. Pause and use the slider's arrow keys to advance a second at a time. The amber dots show received positions and the mint circle shows the car matched to the blue route. The strip above the controls marks tracking in mint, route checks in amber and signal loss or failed requests in red.

| Journey | Where to look |
| --- | --- |
| City turns | At 00:50 the next instruction changes. Arrival is confirmed at 01:56. |
| Parallel roads | At 00:02 the position drifts toward the return road. About 1 km should remain. |
| Tunnel | GPS drops after 00:14. Guidance clears at 00:24 and resumes at 00:35. |
| Missed turn | At 00:58 a route request starts. At 01:00 it fails, then retries at 01:08. The car returns to the route. |
| Near destination | At 01:57 the car is 45 m beside the road. Guidance must stay active without announcing arrival. |

## Replay your own drive

Open **sample.csv** to try the import. Supply separate planned route geometry and recorded positions in a UTF-8 CSV. Use decimal degrees, one sample per whole second at most, no header and no commas in labels. Use # for comments.

```
route,latitude,longitude,optional instruction at this point
fix,elapsed seconds,latitude,longitude,accuracy metres,speed metres per second,heading degrees clockwise from north
```

Include at least two route points in driving order. Fix times must increase from zero or later up to 86400. Omit seconds to simulate a gap. Use -1 for unknown heading or speed. Accuracy must be positive. The guidance engine ignores fixes with accuracy worse than 50 m. Data stays on this computer.

## Scope and build

The desktop tool compiles the Android app's Nav, Geo and Guidance sources. It uses a schematic route and simulated network failures after two seconds. It does not connect to a car, request real routes, imitate Android display layouts or play audio. Replays start with an available route and end at confirmed arrival or the last observation. The Android app does not export CSV automatically.

From the repository root run `./gradlew :simulator:test :simulator:jar` with the Android project's SDK configured. The JAR appears under `simulator/build/libs`. On Windows use `gradlew.bat`.
