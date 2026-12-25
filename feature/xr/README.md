# `:feature:xr`

## Overview

The `:feature:xr` module holds the Android XR support on Jetpack XR (`androidx.xr.compose`, `scenecore`, `runtime`).

- `SpatialShell` wraps `MainScreen`. In Home Space it draws the app as is, plus a button at the bottom start of the window that enters Full Space. In Full Space it keeps the app as the main panel at its Home Space size and adds an orbiter below it with a button to go back, one for the terrain map, and, where the system allows it, one that steps passthrough from the system's choice to dimmed to hidden. A cinema room shows only in Full Space; Home Space returns the system environment and keeps the loaded rooms. In a room with a screen anchor the main panel is resized to 1500 dp wide with the anchor's aspect and scaled onto the anchor, so the app's dialogs and sheets open over it, with the orbiter's buttons on a strip under it; docked panels stand on an arc right of the screen. Choosing a room asks for `android.permission.HEAD_TRACKING` so the room stands under the head.
- The orbiter's sofa button opens `CinemaRoomPicker`: the rooms on disk joined with those in `:core:cinema-catalog`'s manifest (`cinemaPickerRows`), which it reads each time it opens. An installed room opens on a tap; the others offer their download, and one that is not shown can be updated or deleted. With no manifest it lists the rooms on disk alone. The catalog writes to `CinemaRoomFiles.dir`, where `InstalledRooms` lists from.
- Off XR, `SpatialShell` provides `LocalOpenDeskTable` when ARCore supports the device, and the Google map's toolbar uses it to open the same terrain table on the camera ([View on your desk](#view-on-your-desk-google-flavor)). Everything spatial is gated on `LocalSpatialCapabilities` and `LocalSession`.
- In Full Space the app is dark whatever the theme setting, on the main panel, the docked panels and the Google maps (`xrDarkTheme`). Home Space and its windows follow the setting.
- When the activity is destroyed, by closing the window or by a relaunch such as a system theme change, the session disposes every entity before the composition leaves and fails the requests still in flight. An `onDispose` checks `isDisposed` before it touches an entity, and a model or material is asked for through `loadGltfOrNull` or `unlitMaterialOrNull`.

**Target: Android only, `android-google` only** (a `kmp/lib` with `platforms: [android]`, applying the `kmp-library` and `kmp-compose` templates). Jetpack XR depends on ARCore (`com.google.ar:core`) and a prebuilt native renderer (`com.google.ar:impress`), so only `apps/android-google` depends on this module, and `android-foss`'s `AppSpatialShell` is a pass-through.

## Device model in your space

`spatialDeviceModelViewer` is the headset's `DeviceModelArViewer`: "View in your space" asks for Full Space and stands the model in the main panel's plane past its right edge, at real size. The flasher's models are in meters, so the only scaling is undoing the main panel's own scale. Off XR it delegates to the phone's ARCore viewer.

- The banana is a separate entity under the device, on its left, so it moves with the device and toggling it does not reload the device.
- The device's live screen is a panel on its display glass, fed by the mirror frames the phone views use. It is made at 512 px and scaled to the glass, and draws without bitmap smoothing.
- Entities are disposed before the models they borrow: the native side aborts if a model is released while an entity holds it.
- Seven taps on the panel's title swap the device for Chirpy or back, the phone viewer's easter egg (`chirpyTaps`). The swap reloads the model, so it returns to its place beside the panel. Chirpy's GLB has no animations, so he stands still.

## Terrain map

The orbiter's map button shows the mesh's ground as a turning table in front of the app and under its lower edge: a `CustomMesh` heightfield built from Mapterhorn tiles, with a compass bezel and a zoom slider. Its control panel picks a raster basemap from `MapTileCatalogue` to drape (`TerrainTexture`) or the elevation colors, toggles contours (`TerrainContours`, in the app's units, with the longer index lines' elevations set in gaps along them by `ContourLabels`) and buildings (`TerrainBuildings`, from a downloaded offline region at zoom 13 or deeper, offered only when one has them) and place names (`TerrainPlaces`: the offline region's `places` and `water` points, chosen by `:feature:map-terrain`'s `SpatialPlaceLabels` and laid flat on the ground as one glb of quads cut from one image), and credits the sources. Nodes are pins, or towers for infrastructure roles (`TerrainMarkers`), with name chips grown to read as 14 dp at the table's distance times the font scale (`labelScale`), thin straight lines join the pairs of nodes that Neighbor Info reports say hear each other (`TerrainLinks`, dashed when only one of the two reports the other, behind the Links chip), and comets (`TerrainComets`) fly along each link the connected node hears and each way of the last traceroute that had a route. Waypoints are pins with their icon and name (`TerrainWaypoints`), and their geofences are outlined on the ground (`TerrainFences`), including a fence whose waypoint is off the table. The node and waypoint layers are keyed on what they draw (`nodeLayerKey`, `waypointKey`), so a node that moves or first reports a position redraws its layer, not the ground. With no connected node the table anchors on the node nearest the median position. Elevation comes from `MapterhornTileSource` over `:feature:map-terrain`'s `MapterhornElevationTiles`, made fresh for each build with the app's downloaded terrain regions (`SpatialShell`'s `terrainRegions`), so the table shares the Site Planner's disk tile store and works offline inside a region. A ground built from region stand-ins is not kept for its circle, so the next build after the network is back downloads the exact tiles. The model (frame, height grid, disk mesh, wheel, zoom, volume fit) is in `:feature:map-terrain` under `terrain/spatial`, ported from the Apple client.

- Vertex color is `UBYTE4_NORM`, and the unlit material's base color is white; SceneCore rejects float colors, and without the white factor every mesh draws black.
- Entities are disposed before the meshes and material they borrow, as with the device model.

## Palm status card

`PalmStatusCard` shows the connected radio's name, link, battery and the unread total on a small panel over an upturned palm, from the `PALM` joint of `androidx.xr.arcore`'s `Hand`. Full Space shows it through `FullSpacePalmCard`. The google app declares `android.permission.HAND_TRACKING` and the hand-tracking input feature as not required.

- `PalmPose` decides when the card shows: a hidden card needs the palm within 35 degrees of up and within 70 degrees of the eyes, and a shown one stays to 50 and 85. The palm's normal is the joint's -Y.
- The card floats 10 cm above the palm, turned and tipped to the eyes. The eyes come from `ArDevice` when the session tracks the device, and otherwise are taken to be 35 cm up and 35 cm back along the forearm.
- Hand tracking is on only while the card's panel is up: leaving Full Space sets the session's `handTracking` back to `DISABLED`.
- It draws nothing without hand tracking and never asks for it unprompted. `HandTrackingNotice`, given the same `rememberHandTrackingPermission()`, sits in the Full Space controls until it is granted: it says why and asks, through the app's settings once the system stops prompting. It uses the head only when the session already tracks it.
- The secondary hand is tried first, then the primary.

## Wall boards

Android XR has no home-screen widgets, so their content is plain Compose in `core:ui`'s `board` package: `TraceRouteBoard`, `NodeTrackerBoard` and `TelemetryBoard`, each inside `BoardFrame`. The desktop app pins them as windows. In XR, `FullSpaceScenes` hangs them on the cinema room's walls through `CinemaBoards`.

- `traceRouteBoardState` picks the newest traceroute response addressed to us and lays out both legs, each stop with the SNR it heard the packet at. A response that answers no request the app sent is marked observed and has no round trip.
- `NodeTrackerBoard` draws `core:model`'s `NodeTrackerWidgetState`, the state the Node Tracker widget renders.

## Spatial audio

`SpatialAudioEngine` plays the cues in `SpatialCue` from one `SoundPool`: at an entity as a point source (`SpatialSoundPool` with `PointSourceParams`), or unplaced when given none. `CueGate` keeps every cue silent while `LocalSpatialCapabilities.isSpatialAudioEnabled` is off and lets each cue sound at most once per `CUE_MIN_GAP_MILLIS`, so a burst of packets is one sound; a play that returns no stream does not count. A cue file that fails to load stays silent.

In Full Space, `MessageCue` sounds `MessageReceived` when the unread message count rises, at the terrain table when it is up. The count it starts with sounds nothing, and neither does a change of local node: the count follows the connected device's database, so `settledUnreadMessages` pairs it with `myNodeNum` and waits `UNREAD_SETTLE_MILLIS` for both to settle. Muted conversations still sound it, as `getUnreadCountTotal` does not exclude them.

The cue files under `composeResources/files/cues` are synthesized by `scripts/xr-audio-cues.py`; rerun it after changing a cue. The pool loads from a path, so the engine copies them into the cache directory first.

## Key Rules

- Never size the main panel. `SpatialMainPanel` with an explicit size resizes the window, which recreates `MainActivity` and leaks the old one through the platform's XR panel listener.
- Spatial UI and 3D content show only in Full Space; gate on `LocalSpatialCapabilities`, never on device.
- Buttons are `XrTargetSize` (56 dp) and text is 14 sp or larger, per the Android XR [visual design guide](https://developer.android.com/design/ui/xr/guides/visual-design).
- Create a material or model before the entities that use it, so a cancel while it loads leaves nothing in the scene.
- Entities a user can point at carry a `contentDescription`.

## View on your desk (Google flavor)

The map's **View on your desk** button opens the terrain table over the camera on an ARCore-capable phone. Grant camera access, scan a textured horizontal surface, then tap it to place the table. Pinch to resize, drag one finger to rotate, or tap another surface to move it. Close returns to the map; denying camera access also returns to the map. If ARCore cannot start, the screen explains that AR is unavailable and remains closable.

Tap two node labels to show a terrain profile, line of sight and first Fresnel zone. Long-press the rendered terrain to consider a 10 m relay and check visibility to the displayed nodes. The cards use the app's Units setting. Calculations use the connected radio's frequency (`terrainFrequencyMHz`, 915 MHz until the radio reports one), estimated antenna heights (2 m for clients, 10 m for infrastructure), and a 4/3 effective Earth radius. They exclude buildings, vegetation and RF interference; a clear terrain path does not guarantee radio reception. Missing elevation is shown as a flat-terrain warning.

`TerrainLineOfSightTest` checks the physical profile, Fresnel radius, Earth curvature, verdict boundaries, ridge obstruction, relay visibility and terrain surface hit testing without Android or AR hardware. Placement and link display were checked by replaying a recorded ARCore session on an emulator; gestures, live tracking and Filament lifecycle still need device validation.

## Debug launch hooks

Debuggable builds take `am start` extras that drive the cinema with nobody wearing the headset; release builds ignore them. Each works on a cold start and on a running app, and logs under the `XrRoomFrame` tag.

```bash
A=com.geeksville.mesh.google.debug/org.meshtastic.app.MainActivity
adb shell am start -n $A --es xr_room fire_lookout   # Full Space and that room; a name prefix works (space)
adb shell am start -n $A --ez xr_full_space true     # Full Space only
adb shell am start -n $A --ez xr_leave_room true     # back to the system environment
adb shell am start -n $A --ez xr_recenter true       # re-seat the room frame under the head
adb logcat -s XrRoomFrame
```
