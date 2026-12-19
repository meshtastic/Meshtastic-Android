# `:feature:map-terrain`

## Overview

Offline terrain math and storage: Terrarium elevation decoding, hillshade shading, contour-line generation, and the
Mapterhorn tile download and on-disk store. It holds no Compose UI and no rendering primitives, so every map renderer
draws terrain from one definition.

Four modules consume it:

| Consumer | What it does with the terrain |
|---|---|
| `apps/android-google` (the `foss` app takes it through `:feature:map-maplibre`) | Pre-rendered hillshade tiles and polyline contours on Google Maps (`app/map/offline/terrain/`) |
| `:feature:map-maplibre` | Native raster-DEM hillshade and GeoJSON contours for the `foss` flavor and Desktop |
| `:feature:coverage` | Elevation for the Site Planner's on-device coverage estimate, through `MapterhornElevationTiles` |
| `:feature:xr` | The heightfield, zoom and wheel math behind the 3D terrain table, on Android XR and on a phone through ARCore (`terrain/spatial/`), sampled through `MapterhornTileSource` |

`module.yaml` declares `jvm`, `android`, `iosSimulatorArm64` and `wasmJs`. `decodeTerrariumTile` decodes with
`BitmapFactory` on Android and with Skia everywhere else (`src@skia`), so online terrain works on every target. Offline
archives (`TerrainTileFetcher`) are JVM and Android only (`src@jvmAndroid`); iOS and web return no fetcher, and web no
tile store.

## Structure

All in the common `src` unless noted; the `spatial/` package holds the terrain table's model (area, height grid, mesh, zoom, wheel, volume fit):

| File | Role |
|---|---|
| `ElevationTile.kt` | `terrariumElevationMeters()` (`R×256 + G + B÷256 − 32768`), the `ElevationTile` grid, and `expect fun decodeTerrariumTile()` for WebP bytes. Android decodes with `BitmapFactory`, desktop, iOS and web with Skia, all unpremultiplied so alpha never corrupts the elevation bits. |
| `Hillshade.kt` | Horn's-method shading: shadow-only output (alpha is shadow depth) under a fixed NW light at 45°, plus despike and noise-cleanup passes. `shadeValleys` also darkens ground by how little sky it sees, which needs a wider margin (`valleyMargin()`), and `strength()` fades shading past the data: full to one zoom past, half at two, none at three. Takes a tile padded by one pixel of real neighbor data on every side. |
| `ContourGenerator.kt` | Marching squares over an `ElevationTile`, chained into one polyline per contour line in tile-local `[0,1]` coordinates. |
| `ContourIntervals.kt` | The zoom-banded minor/index interval table, in metric or feet-derived round numbers; every fifth line is an index line. |
| `ContourStyle.kt` | Contour stroke color, width and opacity as simplestyle-spec values, which both renderers already apply to imported layers. |
| `MapterhornEndpoints.kt` | Mapterhorn's two-tier PMTiles layout: a global archive up to z12 and per-region high-resolution archives (z13 to z18) keyed by their z6 tile, plus the attribution string. |
| `TerrainTileFetcher.kt` | Range-request reads of single tiles from a remote PMTiles archive; opening one the host doesn't have returns `null`. The `src@jvmAndroid` actual wraps the `pmtiles-reader` Java library. |
| `RangeCheckedHttpChannel.kt`, `BoundedGunzip.kt` (`src@jvmAndroid`) | The HTTP channel both offline extractors read PMTiles through: it rejects a 200 that ignored the Range header and a 206 for other bytes, and throws `ArchiveChangedException` when the ETag changes mid-download, which each extractor answers by starting over once. Tile inflation with an output cap. |
| `TerrainRegionExtractor.kt` | Downloads a region: the global layer always, plus the regional layer from every z6 archive the bounds touch. A z6 tile with no archive (404) is skipped, not an error. Reports `TerrainDownloadState` and fails with `TILE_LIMIT_EXCEEDED` above `MAX_TILES` (3,000). The `Complete` state carries the source archives (URL and ETag) so the caller can record where the tiles came from. |
| `TerrainTileStore.kt` | Raw WebP tiles as plain files under `<baseDir>/<global or regional>/<zoom>/<x>/<y>.webp`, through Okio so it works on Desktop too. The caller decides where `baseDir` lives. |
| `MapterhornHttp.kt` | `terrainDefaults()`: the shared timeouts and retry policy every Mapterhorn client installs. Ktor retries a 429, a 5xx and a connection failure with backoff, and a timeout only early on; any other status, a 403 included, is not retried. Nothing else retries. |
| `MapterhornTiles.kt` | Raw Terrarium WebP for one tile: the local store first, then downloaded regions, then Mapterhorn's XYZ endpoint with a bounded number of requests in flight. Only a 404 is "no data" (null); any other failure throws, so a throttled request never becomes sea level. Fetched tiles are written back to the store. |
| `MapterhornElevationTiles.kt` | Decoded tiles on top of `MapterhornTiles`: a corrupt stored tile gets one fresh download, and a coarser tile from a downloaded region (no coarser than `MIN_ZOOM`) is cut down to size when a download fails. A 404 is no data, not a failure, so it gets no stand-in. After a download fails, an instance reads regions before the network for its later tiles, so use one per build or estimate. |
| `RegionTerrain.kt` | A downloaded region's `TerrainTileStore` and the ground it was downloaded for. |
| `MapterhornTileCache.kt` | `mapterhornTileCache()`: the app-private `terrain/coverage` store (`~/.meshtastic/terrain/coverage` on Desktop), kept apart from downloaded regions so fetching terrain never changes a region's size. Null on the web, which has no file system. |
| `spatial/MapterhornTileSource.kt` | `ElevationTileSource` for the terrain table over `MapterhornElevationTiles`: zoom 13 data, tile bounds as coverage, and `servedStandIn` for whether any tile it returned was a region stand-in. |
| `spatial/SpatialWeatherRadar.kt` | NOAA's NEXRAD radar for the terrain table: the lower 48 coverage box, the five-minute refresh period, the WMS request for a table's box (its 1 km cells with padding, or the drape's size on a wide table), the kept image and what a failed fetch does (keep for one period, retry once, clear), and `fetch()`, which takes the PNG decoder and the cell smoothing as parameters. |
| `spatial/SpatialRainClouds.kt` | The radar as cloud: three sheets of the same rain (rise, blur, opacity), the upper ones blurred, and a blurred black shadow, as plain ARGB rasters for a renderer to drape on `overlaySurface()`. `faded()` scales rain by its place in the image. |
| `TerrainTileMath.kt`, `TerrainTileCount.kt` | Web Mercator tile math (`GeoBounds`, `TileIndex`) and `terrainTileCount()` for download estimates. |
| `cinema/CinemaAnchors.kt` | A cinema room's `<room>_anchors.json` (read by `CinemaJsonReader`) and each board's pose in the room's floor-origin frame: the anchor raised by the render camera's eye height, 1 cm in front of its print, with only the unbaked screen rising for a standing viewer. `Quaternion.kt` holds the turn. |
| `cinema/CinemaModelStandLayout.kt`, `cinema/CinemaScrollLayout.kt` | The model stand's place, facing, 1 to 5 times zoom and card offset; the castle scroll's parchment and roller positions as it rolls up. |
| `vector/VectorTile.kt`, `vector/MvtDecoder.kt` | Mapbox Vector Tile decoding for the Protomaps basemap: the protobuf model, and geometry commands to tile-local rings grouped into polygons by winding. |
| `spatial/SpatialPlaceLabels.kt` | Which place and water names go on the terrain table: by kind, then population rank, each inside the disk and clear of the ones before it, up to a cap; and the zoom to read their tiles at. |

## Things that will bite

- **Decode unpremultiplied.** Both platform decoders premultiply RGB by alpha by default, which corrupts the
  elevation encoded in the RGB channels wherever a tile is not fully opaque.
- **Hillshade needs real neighbors.** `Hillshade.shade()` reads a 3×3 kernel, so it takes a `(width+2)×(height+2)`
  tile. Fetching that margin from adjacent tiles, rather than clamping at the tile's own edge, is the caller's job.
- **The store knows only its own directory.** How a terrain download relates to a basemap region (shared storage
  budget, deleting one without the other) belongs to the caller.

## Testing

`./kotlin test -m map-terrain -p jvm -p android` runs the pure-logic suite on the JVM and as Android host tests: Terrarium
decoding, hillshade, contour generation and intervals, endpoint selection, tile math and counts, region extraction,
the tile store against Okio's `FakeFileSystem`, and the Mapterhorn tile client against a mock engine: disk write-back, 404 versus failure, no client-side retry beyond `terrainDefaults()`, corrupt-tile re-download, region stand-ins and the offline latch. The `cinema/` tests check board poses against the lighthouse's real anchors, the stand rules ported from apple's `CinemaModelStandLayoutTests`, and scroll sizes against the castle's render script.

## Dependency Graph

<!--region graph-->
```mermaid
graph TB
  :feature:map-terrain[map-terrain]:::kmp-feature
  :feature:map-terrain -.-> :core:common
  :feature:map-terrain -.-> :core:network
  :feature:map-terrain -.-> :core:testing

classDef android-application fill:#CAFFBF,stroke:#000,stroke-width:2px,color:#000;
classDef android-application-compose fill:#CAFFBF,stroke:#000,stroke-width:2px,color:#000;
classDef compose-desktop-application fill:#CAFFBF,stroke:#000,stroke-width:2px,color:#000;
classDef android-feature fill:#FFD6A5,stroke:#000,stroke-width:2px,color:#000;
classDef android-library fill:#9BF6FF,stroke:#000,stroke-width:2px,color:#000;
classDef android-library-compose fill:#9BF6FF,stroke:#000,stroke-width:2px,color:#000;
classDef android-test fill:#A0C4FF,stroke:#000,stroke-width:2px,color:#000;
classDef jvm-library fill:#BDB2FF,stroke:#000,stroke-width:2px,color:#000;
classDef kmp-feature fill:#FFD6A5,stroke:#000,stroke-width:2px,color:#000;
classDef kmp-library-compose fill:#FFC1CC,stroke:#000,stroke-width:2px,color:#000;
classDef kmp-library fill:#FFC1CC,stroke:#000,stroke-width:2px,color:#000;
classDef unknown fill:#FFADAD,stroke:#000,stroke-width:2px,color:#000;

```
<!--endregion-->
