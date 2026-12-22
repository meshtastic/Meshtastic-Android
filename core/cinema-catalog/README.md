# `:core:cinema-catalog`

## Overview

How release builds get the XR cinema rooms. meshtastic/3d-assets publishes each room as GitHub release assets, a `<room>.glb`, its `<room>_ibl.zip` and an anchors JSON, with a small manifest on the fixed `xr-rooms` release that always lists the newest build, so a rebuilt room needs no app update. This module reads that manifest, plans each room against what is on disk, and downloads rooms on request. It has no UI and no Android code: a `kmp/lib` on `jvm` and `android`, applying `kmp-library`, so either flavor can use it. Only `:feature:xr` (google) does: it builds the app's one `CinemaCatalog` and draws the room picker.

- `CinemaManifest` and `parseCinemaManifest`: the schema is in the KDoc. A manifest whose `minSchemaVersion` is above `CINEMA_SCHEMA_VERSION` is not read, a room whose `minSchemaVersion` is above it is unsupported, a room with a bad id or file is dropped alone, and unknown fields are ignored.
- `planCinemaRooms`: a pure function from the manifest, the directory (`CinemaDiskSnapshot`), the free bytes and the rooms in use to each room's `Ready`, `NeedsDownload`, `Update` or `Unsupported`, with the bytes it needs and whether they fit. It lists leftover files for removal only when asked, and never those of a room in use or downloading.
- `CinemaRoomDownloader`: streams each missing or changed file to `<name>.part`, stops once a body runs past the manifest size, checks the size and SHA-256, then moves the files into place. A failure or cancel deletes the part files.
- `CinemaCatalog`: the state holder, a `StateFlow` of each room's plan and download, with `refresh`, `start`, `cancel`, `delete`, `setInUse` and `removeLeftovers`. Downloads run on its own scope, so closing a panel does not cancel one.
- Requests go through the app's `HttpClient`. A room file's request lifts the whole-request deadline, which a 20 MB room on a slow link outlasts, and asks that the response not be stored, since one room is larger than the app's HTTP cache.

## Key Rules

- The directory is the one `:feature:xr` lists, `files/cinema`, which shows a room when `<id>.glb` and `<id>_ibl.zip` are both there. A room's glb is deleted first when it is replaced and moved in last, so a room is never listed with half its files or a mix of versions.
- A file is ready only when its size matches and the digest recorded when it was verified (`.verified.json`) is the manifest's; nothing rehashes 20 MB on every plan. A hand-pushed room the manifest names has no record and plans as an update. `removeLeftovers` would delete a hand-pushed room the manifest does not name, so the app does not call it.
- The last manifest that parsed is kept (`.manifest.json`); a failed fetch, an error status or an unreadable file falls back to it.
- Like offline maps, a download starts only when the user asks, on any network; the plan carries its size so the UI can show it first.
- A room in use is never deleted or updated; an unsupported room's files are kept, since an older copy still shows.
