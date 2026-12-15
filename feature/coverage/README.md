# feature:coverage

Computes RF coverage in-process with
[`org.meshtastic:kp1812`](https://github.com/meshtastic/kp1812), an implementation of
Recommendation ITU-R P.1812, over Mapterhorn terrain. It works offline once the terrain is
cached.

## Where it runs

Every map host runs the same flow. Each caller below passes this module's `rememberCoverageEstimate()`
to `feature:map`'s `SitePlannerHost` as its `estimate`. `SitePlannerHost` shows the form, runs the
estimate behind a progress dialog, and hands the resulting GeoJSON back so the host can add it as a
map layer and move the map to the transmitter.

| Host | Caller |
| --- | --- |
| Android, Google flavor | `MapView` |
| Android, F-Droid flavor | `SitePlannerSlot` |
| Desktop | `DesktopSitePlannerSlot` |

## Shape

```text
SitePlannerParams -> Site + ElevationSource -> LocalCoverage.sweepGrid() -> CoverageGrid -> toGeoJson(CoverageStyle)
                                                       |
                                                       +-- org.meshtastic:kp1812 (ITU-R P.1812)
```

The model, the `ElevationSource` seam, and the GeoJSON export live in the common `src`. `src@jvm`
holds the `java.awt` demo renderer `CoverageDemo`. `MapterhornElevation` reads tiles through
`feature:map-terrain`'s `MapterhornElevationTiles`, which owns the download, decode and region stand-ins, and
caches them in `mapterhornTileCache()` under `terrain/coverage` in the app's storage (`~/.meshtastic/terrain/coverage`
on Desktop), apart from downloaded offline map regions. Decoded tiles are about 1 MB each, so `SharedTerrain` holds them process-wide only while an estimate runs and drops them when the last one ends; the disk store makes the next estimate a decode, not a download. Contour coordinates are written to six decimals. `ElevationSource` is a single suspend method: the app
backs it with Mapterhorn tiles, and tests back it with a lambda, so the suite needs no network,
`WebView`, or terrain download.

P.1812 is a different model from the hosted planner's SPLAT! ITM, so predictions don't match it
pixel for pixel.

## Tests

The tests are behavioral. `kp1812` checks the model against the ITU reference itself, so these
check that this module drives it correctly:

- Signal decays with distance over flat ground.
- A 400 m ridge shadows what's behind it.
- More transmit power reaches at least as far.
- `reachable` agrees with the receiver sensitivity.
- Every bearing contributes equally to the sweep.
- The geodesy round-trips.
- The polar sweep resamples onto a grid without moving the prediction.
- Every palette the planner offers resolves, and transparency maps to opacity.
- The terrain zoom drops for a wide disc, so its tiles fit the cache.
- A canceled terrain fetch restarts for a caller that is still waiting.

They live in `test@nonAndroid`; run them with `./kotlin test -m coverage -p jvm`. `CoverageDemo`'s
`main` runs a real prediction against Mapterhorn terrain and writes a PNG and the GeoJSON. This module
is a library, and the Toolchain build has no task that runs it.
