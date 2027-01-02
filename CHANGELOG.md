# Changelog

All notable changes to this project will be documented in this file.
The `[Unreleased]` section is refreshed by running the `Update Changelog` workflow by hand;
a production release stamps its own section here automatically.
See [GitHub Releases](https://github.com/meshtastic/Meshtastic-Android/releases) for the full history.

<!-- UNRELEASED_START -->
## [Unreleased]

### Unreleased (not yet in any build)

#### 🖥️ Desktop
* fix(navigation): percent-encode the contact key in a conversation deep link by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/9009

### Internal (v2.8.7-internal.8)
Changes since [`v2.8.7-closed.1`](https://github.com/meshtastic/Meshtastic-Android/releases/tag/v2.8.7-closed.1):

#### 🏗️ Features
* feat(settings): ask for the fixed position's location with Android's location button by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/9001
* feat(desktop): show native Windows toast notifications by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8984
#### 🛠️ Fixes
* fix(glasses): keep the status readout open so a later tap reaches it by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/9005
* fix(notifications): post each conversation as its own notification by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/9007
#### 📝 Other Changes
* docs(release): add the newest changes to the 2.8.7 what's new by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/9008

### Closed Beta (v2.8.7-closed.1)
Changes since [`v2.8.6`](https://github.com/meshtastic/Meshtastic-Android/releases/tag/v2.8.6):

#### 🏗️ Features
* feat(label): print a badge on the B1's 50 x 70 mm labels by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8851
* perf(database): stop storing a text copy of every packet by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8868
* feat(map): control the F-Droid map with a TV remote by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8873
* feat(database): add empty packet log tables by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8870
* feat(database): write received and sent packets to the packet log by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8871
* perf(database): stop logging every known node on each connect by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8875
* feat(glasses): speak mesh status with tap and back support by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8867
* feat(metrics): draw outages as gaps on every periodic chart by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8884
* feat(metrics): show severity bands on the charts that have limits by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8885
* feat(metrics): describe every chart to screen readers by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8886
* perf(metrics): load a node's history once per metrics screen by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8897
* feat(settings): turn the packet log off from its retention list by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8894
* feat(metrics): chart the newest 10,000 telemetry readings by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8903
* feat(settings): clear every radio's packet log and name its choices plainly by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8906
* feat(database): record the connection each log entry came in on by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8913
* feat(settings): show how each logged packet reached the app by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8914
* feat(connections): show the node count while a radio connects by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8921
* feat(node): add secondary-channel context menu for node requests by @tylerpieper in https://github.com/meshtastic/Meshtastic-Android/pull/8988
#### 🖥️ Desktop
* fix(desktop): load Skiko and SQLite from the Windows install and log failed starts by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8864
* fix(desktop): recommend libnotify in the .deb by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8926
* fix(desktop): install the .deb on a system without a desktop by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8952
* fix(desktop): show Windows notifications from the tray icon by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8969
* fix(desktop): handle grouped tray menu clicks on Linux by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8974
#### 🛠️ Fixes
* fix(play): upload the store listing during a staged rollout by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8847
* fix(widget): remove Glance's second crash-on-launch activity by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8846
* fix(l10n): keep the app name out of translation in store listings by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8849
* fix(xr): leave out a cinema Earth image that cannot be read by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8835
* fix(notifications): read only recent messages for a conversation notification by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8858
* fix(database): rebuild the log indices when retention finds one corrupt by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8859
* fix(ble): report scan registration failures as a disconnect reason by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/8805
* fix(channel): keep position off when muting a primary on firmware 2.7.24 to 2.7.26 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8857
* fix(map): stop the traceroute map freezing on a large mesh by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8862
* fix(map): move the scale bar out from under the map toolbar by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8863
* fix(i18n): keep device role names in English by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8865
* fix(map): keep node chip images while the F-Droid map zooms by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8866
* fix(settings): leave no log rows behind when logging is turned off by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8869
* fix(metrics): correct what the metrics charts show by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8876
* fix(discovery): show a message when the report export fails by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8882
* fix(ui): keep node metric values whole beside long labels by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8879
* fix(settings): separate exported mesh-log entries with newlines by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/8839
* fix(metrics): export everything the metrics charts plot by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8877
* fix(mqtt): keep the proxy connected while the screen is off by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8852
* fix(debug): stream the debug log export instead of holding it in memory by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8883
* fix(ui): name the tab bar, menu button and node badges, and size emoji cells to 48dp by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8880
* fix(ui): use the dark green for text on light backgrounds by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8881
* fix(metrics): say so when an export could not be written by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8889
* fix(metrics): make CO₂ severity text readable by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8892
* fix(messaging): keep a message sheet open when new messages arrive by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8898
* fix(database): store our own node's number on its packets by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8899
* fix(database): clear a radio's leftover log while logging is off by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8893
* fix(database): remove the packet tables and return to schema 71 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8910
* fix(settings): finish a log clear that was interrupted by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8911
* fix(settings): make logcat capture explicit and bounded by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/8840
* fix(connections): offer Connect for a disconnected selected radio by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/8803
* fix(database): restore backups made with an older database version by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8912
* fix(settings): keep the node's transparent mode on import by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8917
* fix(node): resume the live screen after a reconnect by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8918
* fix(settings): name the target node in the reset dialogs by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8919
* fix(node): correct traceroute colors and battery readings by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8920
* fix(mqtt): stop the proxy at a server that is not MQTT by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8940
* fix(node): round trip desc in the info dialog by @MmAaXx500 in https://github.com/meshtastic/Meshtastic-Android/pull/8938
* fix(service): resume Bluetooth connections when the adapter becomes available by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/8804
* fix(firmware): wait longer for a slow bootloader to restart by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8951
* fix(nodes): say what the unheard nodes banner means and removes by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8956
* fix(nodes): don't treat UDP-bridged nodes as unheard on the current LoRa by @dzienisz in https://github.com/meshtastic/Meshtastic-Android/pull/8953
* fix(messaging): show who reacted when a reaction badge is tapped by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8976
* fix(tak): build route packages from the decoded route by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8982
* fix(tak): name each route package entry so ATAK keeps every route by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8986
* fix(app): survive a refused reportFullyDrawn on Android 8 and 9 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8989
* fix(connections): keep BLE names stable across unnamed advertisements by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/8985
* fix(connections): stop the crash when the window narrows by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8992
* fix(notifications): open Messages from the grouped message notification by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8991
* fix(connections): show when a connection is waiting to resume by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/8957
#### 📝 Other Changes
* refactor(connections): read the connected card's strings in place by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8878
* fix(ui): darken yellow and orange status text in light mode by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8891
* fix(desktop): make the .deb installable on Debian 12 again by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8922
* docs(release): add the last 2.8.7 highlights by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8923
* fix(desktop): drop Debian 12 support from the .deb by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8924

## New Contributors
* @MmAaXx500 made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/8938
* @dzienisz made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/8953
<!-- UNRELEASED_END -->

<!-- RELEASED_START -->

## [2.8.6] - 2026-12-25

### 🏗️ Features
* feat(share): print name tags and channel labels on a Niimbot label printer by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8298
* feat(connections): warn when the connected node is in transparent mode by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8300
* refactor: run the radio session on the Meshtastic SDK by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8224
* feat(settings): support opt-in custom numeric duration entry by @tylerpieper in https://github.com/meshtastic/Meshtastic-Android/pull/8331
* feat(firmware): offer nightly and Chirpy Hop without the hidden-features unlock by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8345
* feat(tv): make the app usable on Google TV with a remote by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8368
* feat(tv): open lists on their first row and send Back to the active tab by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8378
* feat(web): render the MapLibre map on Kotlin/Wasm by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8385
* feat(xr): keep the terrain table's nodes live and show waypoints with their geofences by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8453
* feat(settings): show Edit radio settings once the radio has a region by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8486
* feat(map): adopt maps-compose 10 keyed clustering and marker descriptions by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8499
* feat(node): VOC and NOx index, index bars and saved chart choices by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8498
* feat(label): print on the Niimbot B1 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8506
* feat(node): band the VOC and NOx indexes to design#53 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8507
* feat(firmware): read a BLE bootloader package's stock models from the manifest by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8514
* feat(ui): use the Expressive LoadingIndicator for indeterminate spinners by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8537
* feat(settings): explain callsign binding and signing limits in licensed mode by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8535
* feat(share): attach the QR image to contact and channel link shares by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8538
* refactor(ui): take Material component defaults for shape, padding and size by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8626
* feat(channels): honor and expose the radio's channel mute by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8628
* feat(notifications): coalesce new-node notifications by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8650
* fix: app-too-old prompt and Wi-Fi deep links on desktop and web by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8645
* feat(web): Site Planner, map layers and traceroute map on web by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8647
* feat(xr): swap the device model for Chirpy in space by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8662
* feat(widget): theme and round the widgets on every API level by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8655
* refactor(settings): one settings screen for every platform by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8646
* feat(xr): elevate dialogs in Full Space by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8656
* feat(desktop): keep the system awake while a screen asks to by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8674
* feat(xr): show cinema rooms as the Full Space environment by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8660
* feat(xr): set contour elevations in gaps along the index lines by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8658
* feat(xr): add the space station's orbit and Earth math by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8669
* feat(map-terrain): place nodes at their real bearing for passthrough markers by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8671
* feat(map-terrain): select Photorealistic 3D Tiles for the terrain table by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8676
* feat(xr): add the trace route picker and node card state for the 3D table by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8681
* feat(xr): add NOAA radar request and rain cloud layout for the terrain table by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8677
* feat(xr): model the Site Planner coverage drape for the terrain table by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8678
* feat(node): add the XR showcase's catalog, layout and room geometry by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8673
* feat(map-terrain): pick cinema rooftop, sky deck and headland sites by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8683
* feat(xr): keep terrain for the 3D map's mesh area automatically by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8684
* feat(xr): speak a mesh status on connected glasses by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8667
* feat(xr): add the palm-up status card's pose logic, contents and panel by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8682
* feat(map-terrain): add the live traffic layer for the spatial table by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8680
* feat(xr): drive the radio from the device model's live screen by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8665
* feat(xr): cinema board anchors, model stand and scroll layout by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8672
* feat(xr): show a node in 3D from node detail by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8661
* feat(xr): add the trace route and node tracker boards by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8675
* feat(xr): print place names on the 3D terrain table by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8663
* feat(xr): add the cinema room catalog and on-demand downloads by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8670
* feat(xr): add a spatial audio engine and a message cue by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8659
* feat(xr): anchor the terrain table to a real table and restore it each session by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8679
* feat(xr): draw the direct links between nodes on the terrain table by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8664
* feat(xr): open every dialog through the spatial dialog host by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8666
* feat: event theme, unread badge and log cleanup on desktop and web by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8685
* feat(showcase): add the Showcase model card and its link selection by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8687
* feat(xr): add the Telemetry wall board's content by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8688
* feat(coverage): remember which node a saved prediction was made for by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8692
* feat(desktop): MQTT TLS trusts the OS root certificates by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8691
* feat(ui): save the QR code as a PNG off Android by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8695
* feat(map-terrain): fetch the NOAA radar for the terrain table by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8690
* feat(xr): open a node's card and route picker from the table by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8693
* feat(xr): feed taps, pinches and cards to the table overlays by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8699
* feat(xr): pulse live traffic across the terrain table by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8694
* feat(xr): offer to download the table's area for offline use by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8702
* feat(xr): anchor the terrain table to a real desk by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8701
* feat(xr): SceneCore 1.1 alphas and animated room props by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8711
* feat(xr): the rest of the Android XR port by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8707
* feat(xr): Chirpy keeps you company in Full Space by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8713
* feat(desktop): panel windows, pinned boards and tray status by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8710
* refactor(xr): quality pass across scenes, tables and spatial math by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8717
* feat(xr): pick and download cinema rooms in the app by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8737
* feat(xr): Chirpy reacts to the mesh with the vtuber's expressions by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8716
* feat(xr): put the app on its own cinema screen, like visionOS by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8735
* feat(takserver): add local Marti HTTPS API for Android and desktop by @kd2var in https://github.com/meshtastic/Meshtastic-Android/pull/8715
* perf(models): bundle lighter Chirpy and banana models by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8756
* feat(xr): read cinema rooms from the newest release by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8758
* feat(map): put both AR views behind one map button by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8783
* feat(xr): ripple signal rings from a tower that was heard by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8814
* feat(xr): float the space station over the table in its room by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8815
* feat(xr): choose which coverage the table drapes and how strongly by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8816
* feat(map): check line of sight between two nodes by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8818
* feat(xr): check line of sight between two nodes on the table by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8819
* perf(xr): stop switching idle traffic dots every frame by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8820
* feat(node): draw the device screen in its 3D model's panel colors by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8724
* feat(ui): holographic foil on the event sheet header by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8833
### 🖥️ Desktop
* fix(desktop): visible scrollbars on node details, settings and lists by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8317
* refactor(di): read composable dependencies through ViewModels by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8379
* fix(desktop): refresh cached hardware images by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8421
* refactor(map-terrain): share one Mapterhorn tile client between coverage and the terrain tables by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8452
* fix(map): explain why the desktop map can't draw instead of a blank or a closed window by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8515
* refactor(map): provide the renderer check as a composition local by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8518
* fix(desktop): restore saved window bounds on launch by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8526
* fix(desktop): MCP messages tool reports why a send failed before the mesh by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8625
* refactor(di): one binding per job across the desktop, web and Android shells by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8649
* refactor: one copy of each shared feature rule by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8651
* refactor(core): collapse duplicate expect/actuals into shared code by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8652
* refactor(map): one KML importer, terrain planner and geodesy for every map by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8696
* fix(desktop): make installed apps start and draw maps, and fix the store pipeline by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8765
* fix(desktop): leave unpacked .kar files out of the Flatpak sources by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8778
### 🛠️ Fixes
* fix(messaging): put channel-encrypted replies in same dm as pki by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8241
* fix(service): blink the send light for every outbound packet by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8314
* fix(app): close the gap between the keyboard and the message composer by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8320
* fix(connections): steer web WebSocket entries to a port that can work by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8326
* fix(settings): report admin outcomes the radio actually returned by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8332
* fix(firmware): restore T-Impulse Plus to the hardware catalog by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8351
* fix(firmware): treat a phone-side link loss mid-stream as a Legacy DFU drop by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8352
* fix(ui): collapse the search bar before a result navigates by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8353
* fix(ui): give the emphasized type styles their own weights by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8360
* fix(map): convert the cluster count to text instead of asserting a string by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8365
* fix(ui): give screen readers the names and state of icon buttons, switches and menus by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8363
* fix(ui): make each interactive row and card one accessible target by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8370
* fix(node): grow the stacked metric chart instead of snapping it by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8375
* fix(node): wire the host metrics card's delete action by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8374
* fix(ui): make channel cards one target and keep the pin label constant by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8377
* fix(firmware): allow 2 minutes for post-update reconnect verification by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8477
* fix(connections): show a normalized MAC for BLE device addresses by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8474
* fix(settings): reset the frequency slot when the region, preset or bandwidth changes by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8483
* fix(node): average NowCast PM2.5 by clock hour, as EPA does by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8512
* fix(l10n): unfreeze French and give every Chinese region a translation by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8539
* fix(node): show both keys on a public key mismatch by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8545
* fix(lora): preserve frequency override display precision by @RanjithRagavan in https://github.com/meshtastic/Meshtastic-Android/pull/8520
* fix(docs): keep search ranking and resolve page aliases by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8599
* fix(docs): gate translations on how much is actually translated by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8605
* fix(messaging): name the cause of a send that failed before the mesh by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8624
* fix(messaging): a stale ACK timeout no longer fails a resent message by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8627
* fix(messaging): a resent message keeps its full ACK window across a reconnect by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8630
* fix(notifications): attribute own messages to the MessagingStyle user by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8643
* fix(ui): platform-neutral copy - select instead of tap, device instead of phone by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8648
* fix(xr): give R8 the XR extensions API and keep MainActivity across panel resizes by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8644
* fix(widget): keep full widget layouts in a 2x2 a launcher shortens by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8653
* fix(data): a refresh that starts after another landed reuses it by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8697
* fix(xr): keep the main window inside the cinema room by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8708
* fix(xr): line cinema rooms, screens and Chirpy up with the room by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8734
* fix(firmware): name the older version when the selected release is a downgrade by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8736
* fix(map): draw imported layers on the track and traceroute maps, fix discovery freeze and blank maps on rotate by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8745
* fix(service): stop on a TV when the app is left, claim location only in use by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8749
* fix(messaging): open a chat with the first unread message in view by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8754
* fix(messaging): keep messages in the order they arrive by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8755
* fix(widget): stop the Telemetry widget freezing the app on a long log by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8761
* fix(web): keep Safari 27.2 from drawing a blank page by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8766
* fix(xr): remove the glasses status readout by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8771
* fix(web): save packets faster on slow or busy computers by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8775
* fix(xr): let taps through on the AR terrain table by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8787
* fix(node): show the device model as soon as it is ready by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8788
* fix(tak): send messages to TAK clients in order by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8790
* fix(ui): stop a back swipe over an open menu from crashing by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8796
* fix(android): refresh the licenses lists for navigationevent 1.2.0 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8798
* fix(settings): scroll the channel and profile dialogs by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8801
* fix(xr): ask for head and hand tracking in context by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8808
* fix(xr): stop hand tracking when the palm card closes by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8810
* fix(xr): dark theme in Full Space by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8812
* fix(xr): Showcase crash when surface detection is refused by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8813
* fix(xr): crash when the app closes or relaunches on a headset by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8822
* fix(xr): give every model on the table its own key by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8823
* fix(xr): pick the node a tap on the table is aimed at by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8824
* fix(map): Review fixes for line of sight and the XR table by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8826
* fix(xr): leave Chirpy out when his model cannot be read by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8828
* fix(node): share one loaded node list across screens by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8829
* fix(connections): keep Bluetooth cards in place while scrolling by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8830
* fix(ui): mirror the send arrow in RTL, stop the node glow recomposing, report drawn after nodes load by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8832
### 📝 Other Changes
* refactor(display): use the SDK display image in the mirror by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8312
* refactor: drop the config handler, session status and TXT byte copies by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8313
* refactor(app): let app bars draw under the status bar by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8321
* refactor: use the SDK 0.5.0 frame codec and URL parsers by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8327
* refactor: adopt SDK 0.6.0 profile sections and BLE scan quota by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8337
* refactor(firmware): gather update engine timings into FirmwareUpdateTimings by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8336
* refactor(firmware): give the update errors one root that carries nothingWritten by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8338
* refactor(firmware): share the DFU link through DfuControlPointSession by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8340
* refactor(firmware): split the DFU retry policy into a state value and transitions by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8349
* refactor(firmware): obtain firmware images outside the BLE update handlers by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8355
* refactor(firmware): report BLE update progress as typed events by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8356
* refactor(firmware): reach the radio through a MeshLink in the BLE update handlers by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8358
* refactor(firmware): run both nRF52 DFU jobs through one entry point by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8361
* refactor(ui): use Material's type styles instead of hand-set weights and sizes by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8366
* refactor(ui): drop arguments that restate Material's defaults by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8364
* refactor(ui): move animations onto Material's motion scheme by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8372
* refactor(ui): stop motion that runs without an operation by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8376
* fix(ui): open sheets fully expanded under Material3 1.5 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8387
* feat(label): say how a connect label connects, and band it on 30 mm by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8389
* fix(channels): create RadioConfigViewModel through its assisted factory by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8401
* fix(settings): hide the retired Canned Message enabled switch on 2.7+ firmware by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8404
* fix(settings): hide Codec2 700C and 450 bitrates until firmware supports them by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8405
* fix(connections): neutral failure text for non-Bluetooth links by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8409
* fix(navigation): accept unsigned and !hex node numbers in deep links by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8410
* fix(settings): release route reads when a config screen is left by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8411
* feat(firmware): report updates with the web flasher's telemetry events by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8417
* fix(xr): keep real summits in the terrain grid, add tile timeouts and retries by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8426
* fix(firmware): close the nRF52 BLE bootloader upgrade gaps by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8427
* fix(tak): send the keepalive as a t-x-c-t-r pong by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8437
* build(desktop): ship the release app as one jar by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8438
* fix(desktop): load device images in release builds by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8439
* fix(network): retry timed-out and rate-limited API requests by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8436
* fix(ui): derive SNR floor from active spreading factor by @joroses in https://github.com/meshtastic/Meshtastic-Android/pull/8398
* fix(firmware): let a SenseCAP Solar Node P1 take its stock XIAO bootloader over BLE by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8448
* feat(firmware): one plain update flow with stages, a checklist and details by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8440
* feat(map): view the XR terrain table on phones, with line of sight and relay planning by @ThomasGorisse in https://github.com/meshtastic/Meshtastic-Android/pull/8419
* refactor(firmware): read each board's SoftDevice from the hardware catalog by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8447
* feat(firmware): advise a bootloader update when a radio never enters update mode by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8441
* feat(firmware): show the USB update, bootloader update and erase as numbered steps by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8443
* feat(firmware): open the firmware page with the radio card by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8444
* feat(connections): label the firmware notice's button Update by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8445
* refactor(firmware): log the update engine through an injected LogSink by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8462
* refactor(firmware): cut the update engine's app dependencies by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8463
* refactor(firmware): give the update engine its own BLE link interface by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8467
* refactor(firmware): bind the update engine to its own Kable link by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8468
* refactor(firmware): make the ota engine self-contained by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8469
* refactor(firmware): run updates on the SDK firmware-update module by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8472
* refactor(ui): use emphasized type styles instead of FontWeight overrides by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8536
* refactor(resources): drop the Unconfined hop from suspending string lookups by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8556
* refactor(appfunctions): add AppFunctionManager seam and sync-path tests by @RanjithRagavan in https://github.com/meshtastic/Meshtastic-Android/pull/8589
* refactor(xr): split the shell and the terrain table by responsibility by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8689
* refactor(xr): module boundaries, injected feeds and named constants by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8725
* chore: clean up what the Gradle build left behind by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8773
* refactor(map): move the line of sight math to shared code by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8817

## New Contributors
* @joroses made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/8398
* @RanjithRagavan made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/8520
* @SleepyMoz made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/8733
* @kd2var made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/8715


## [2.8.5] - 2026-11-27

### 🏗️ Features
* feat(map): record where an offline region's tiles came from by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7945
* feat(settings): guided setup for a radio with no region by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7953
* feat(settings): nearby meshes page and a searchable region list in the radio setup by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7955
* feat(node): show traceroute request states and mark MQTT hops by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7969
* feat(settings): Replace or Add on the channel share surface, capacity on Add import by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7968
* feat(node): banana for scale beside the device model and in AR by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7973
* feat(connections): scan connect codes, read them from NFC, check addresses by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7974
* feat(firmware): show the bootloader version the device reports by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7981
* feat(firmware): upgrade an nRF52 bootloader over BLE by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7982
* refactor(firmware): fix dead update states and share the update runner by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7984
* feat(xr): spatial shell for Android XR headsets by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7980
* feat(xr): stand the device model in the room on Android XR by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7987
* feat(xr): 3D terrain map on Android XR by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7989
* feat(xr): map the terrain table with imagery, buildings, contours, routes and comets by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8001
* perf(database): cut the queries each log and node write re-runs by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8048
* perf(database): serve reads from Room's reader pool by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8053
* feat(widget): add a Telemetry widget by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8057
* feat(widget): filter the Telemetry widget's node picker by name or id by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8059
* feat(map): signal survey with live map overlay, heatmap and AR ground view by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8066
* feat(messaging): show the relaying node in message details by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8082
* feat(settings): play the saved ringtone on the node by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8098
* feat(settings): device screen toggles, and anchor the rows the schema refresh labels by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8100
* feat(node): neighbor-info requests follow the radio's module, and the log charts what nodes report by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8108
* feat(desktop): add a debug-only loopback MCP server for agents by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8122
* feat(webApp): Compose Multiplatform web target by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8112
* feat(position): send the receiver's satellites and dilution of precision with the phone's position by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8139
* feat(connections): connect over firmware's WebSocket phone API by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8099
* feat(position): let the phone's GPS rest while it is still and the radio has its position by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8144
* feat(location): take fixes from Play services' fused provider on google by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8143
* fix(desktop): open the no-op or mock transport for no-device, replay and unknown addresses by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8196
* feat(messaging): show the relaying node on received messages and on reactions by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8210
* feat(settings): manage contacts and favorites on a remote node by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8251
* feat(connections): label a desktop serial radio with its last node by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8277
* feat(beacon): let a broadcast target pin a frequency slot and toggle legacy text split by @tylerpieper in https://github.com/meshtastic/Meshtastic-Android/pull/8249
### 🖥️ Desktop
* fix(desktop): let the JVM size the heap from available RAM by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8015
* fix(resources): keep suspending string lookups off the main dispatcher by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8050
* refactor(network): dispatch transport addresses in the base factory by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8188
* refactor: keep one copy of the shared no-ops, region table and test fakes by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8194
* refactor(map): share the traceroute adapter across MapLibre hosts by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8186
* refactor(network): install the API client's plugins from one place by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8187
* fix(desktop): keep the data directory owner-only and read the agent port from a JVM property by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8213
* fix(desktop): address Linux serial radios by their /dev/serial/by-id link by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8250
### 🛠️ Fixes
* fix(widget): compose the picker preview without a glance id by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7934
* fix(map): download regional terrain from every z6 archive a region touches by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7943
* fix(map): fade offline hillshade past the terrain data and add Shade Valleys by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7946
* fix(map): reject mismatched range responses and retry a replaced archive by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7944
* fix(map): draw offline polygons with holes, style roads by zoom, name places offline by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7947
* fix(map): keep the layer toggles reachable with many offline regions by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7951
* fix(hardware): skip 3D model files when choosing a device image by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7963
* fix(data): bind admin writes to the transport session they were issued under by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7964
* fix(settings): clear managed mode with the last admin key and say how to recover by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7961
* fix(settings): write from the radio setup only while its bound radio is the connected one by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7956
* fix(node): put Message first in the node long-press menu by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7965
* fix(mqtt): accept root topics in any script by @garthvh in https://github.com/meshtastic/Meshtastic-Android/pull/7960
* fix(connections): keep the Connections tab usable at large font and display sizes by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7966
* fix(node): put Set display name right after Message in the node menu by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7970
* fix(connections): require a host for TCP links and a port name for serial links by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7979
* fix(messaging): say Delivered to recipient for a NONE routing result by @garthvh in https://github.com/meshtastic/Meshtastic-Android/pull/7959
* fix(node): use packet time for telemetry logs by @vpolevikoff in https://github.com/meshtastic/Meshtastic-Android/pull/7889
* fix(node): follow the design#53 telemetry display rules by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7995
* fix(xr): follow the Android XR design guide and stand the terrain up by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7994
* fix(node): name the DMShell opt-in when a node never answers the terminal by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7996
* fix(connections): reject connect link and settings PINs with a leading zero by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8006
* fix(build): let R8 pass over the Android XR system extensions by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8023
* fix(map): bound the memory map layers and coverage terrain hold by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8030
* fix(settings): gate precise location on public-key channels by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8043
* fix(map): drop a non-finite pose before the Mesh HUD rounds its heading by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8049
* fix(data): retry contact and unread flows after a Room pool stall and name the stalled flow by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8052
* fix(node): show the IAQ band color and label on the node detail tile by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8071
* fix(widget): show the dew point under humidity on the Telemetry widget by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8073
* fix(node): plot and show a reported 0 for humidity and radiation by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8067
* fix(firmware): clear the recovery record when a bootloader upgrade fails before writing by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8068
* fix(map): draw the traceroute return route dashed by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8076
* fix(survey): do not lose a start that lands while the last recorder shuts down by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8078
* fix(data): resolve each device hardware model once per catalog refresh by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8094
* fix(data): keep a delivered message delivered when its retries run out by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8103
* fix(settings): hide Play on node until firmware ships the handler by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8105
* fix(ble): match a BlueZ object path against a MAC on Linux by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8116
* fix(widget): carry the Meshtastic mark on the Telemetry widget by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8126
* fix(mqtt): say a browser needs a wss:// broker instead of retrying by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8146
* fix(ui): hide a node's elevation when its position carries no altitude by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8138
* fix(webApp): cache only the app's own page for offline loads by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8152
* fix(position): stamp NMEA by its message and reject malformed decimals by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8156
* fix(resources): say a browser without Bluetooth or USB still reaches a radio over the network by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8162
* fix(metrics): stack chart and list when the metrics pane is narrow by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8163
* fix(nav): keep the navigation rail when a phone is in landscape by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8164
* fix(connections): offer no network scan in a browser by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8165
* fix(network): keep the WebSocket URL path out of the log label by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8160
* fix(connections): canonical WebSocket addresses and a clear error when firmware has no WebSocket route by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8161
* fix(mqtt): accept a root topic with a leading slash by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8174
* fix(node): offer direct message to keyless nodes from a licensed node by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8178
* fix(settings): survive an empty channel list when choosing the location sharing channel by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8182
* fix(ui): summarize an opaque import URI without reading its query by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8180
* fix(mqtt): stop the proxy on a wildcard root topic instead of retrying by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8179
* fix(messaging): apply the licensed direct message rule to the contact list by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8189
* fix(network): refuse payloads larger than the phone API frame limit by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8207
* fix(datastore): keep the radio config stores in memory on web by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8209
* fix(ui): open only web and mail addresses from message links by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8208
* fix(mqtt): publish for the radio only under its root topic by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8216
* fix(logs): keep credentials out of persisted logs, debug export and CSV cells by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8212
* fix(firmware): fail on a manifest mismatch, cap download size, pin bootloader release base by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8211
* fix(schema-strings): give the protobufs version a line of its own and sync to 2.8.3 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8220
* fix(admin): accept a response only from the node the request was sent to by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8217
* fix(wifi-provision): let the user choose which device receives the Wi-Fi setup by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8218
* fix(ui): list every LoRa change and channel sharing flag when replacing from a channel link by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8214
* fix(build): link wasm development binaries without the incremental cache by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8229
* fix(nodes): stop node DB replays marking nodes heard now with 0 SNR by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8230
* fix(connections): label each radio with the node it reported as its own by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8231
* fix(channels): keep existing channels in Add and report failed imports by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8233
* fix(data): amortize node index eviction with a low-water mark by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8236
* fix(takserver): dedupe mesh CoT on the wire payload by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8240
* fix(ble): adopt Kable 0.46 GATT cache refresh and desktop MTU by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8239
* fix(messaging): show the relay on packets that crossed MQTT but arrived over LoRa by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8252
* fix(nodes): stop offering nodes the radio no longer holds as unheard by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8248
* fix(node): stop the neighbor info log crashing on duplicate rows and chart x-values by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8266
* fix(data): log a dropped malformed radio frame as a warning by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8274
* fix(model): match firmware's frequency slot math by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8090
### 📝 Other Changes
* fix(obtainium): percent-encode the scheme in redirect links by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7983
* feat(connections): move connect-code scan to the import FAB by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8083
* fix(data): retry the bundled hardware catalog after a failed seed by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8097
* refactor(settings): make the location, key backup and TAK permission composables common by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/8191

## New Contributors
* @ThomasGorisse made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/8254
* @NomDeTom made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/8282
* @tylerpieper made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/8249


## [2.8.4] - 2026-11-05

### 🏗️ Features
* feat(node): view a device's 3D model, and place it in AR on the google flavor by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7639
* feat(map): AR mesh view by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7659
* feat(map): mesh view pictures, track direction and time fade, barometric height by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7719
* feat(node): swap Chirpy into the device model viewer by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7722
* feat(map): take mesh view pictures through a CameraX overlay effect by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7726
* feat(service): add a Quick Settings tile for the radio connection by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7662
* feat(notifications): Live Update for mesh status or a tracked node by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7664
* feat(widget): add a Node Tracker home-screen widget by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7665
* feat(tak): generate TAK certificates per install by @niccellular in https://github.com/meshtastic/Meshtastic-Android/pull/7731
* feat(nodes): local display names by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7763
* feat(map): draw nodes at one spot as one counted chip on both maps by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7762
* feat(node): list traceroutes other nodes ran to us on our own node by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7764
* feat(debug): live device screen mirror with remote control (protobufs #1054) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6987
* feat(firmware): pick the bootloader image by target under a shared Board-ID by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7805
* feat(firmware): show the bootloader's Last-Fault line from INFO_UF2.TXT by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7804
* fix(firmware): reset-prime a dropped Legacy DFU only on bootloaders before 2.6.0 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7806
* feat(node): compact layout improvements by @vpolevikoff in https://github.com/meshtastic/Meshtastic-Android/pull/7802
* feat(node): the connected device's live screen on its 3D model by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7651
* feat(connections): pair with a PIN from a connect link by @jp-bennett in https://github.com/meshtastic/Meshtastic-Android/pull/7856
* feat(firmware): offer recovery for the last BLE node found stranded in its bootloader by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7842
* feat(node): metrics voltage chart scale start at 3V by default by @vpolevikoff in https://github.com/meshtastic/Meshtastic-Android/pull/7858
* feat(widget): one branded design and real cell sizes for both widgets by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7862
* feat(database): log who holds the Room connection when an acquire times out by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7875
* feat(map): label Google map clusters with their exact count by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7896
* feat(notifications): say where the Live Update shows and let it be stopped in place by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7901
### 🖥️ Desktop
* fix(coverage): Site Planner estimate placement, floor, offline terrain, threads and credit by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7758
* fix(desktop): scrollbar and Tab focus on radio config screens by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7899
### 🛠️ Fixes
* fix(settings): offer only presets and serial modes the firmware runs, label pairing modes by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7709
* fix(settings): make Disable LED Heartbeat mean what it says, cap MQTT password at 31 bytes by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7708
* fix(node): gate Mute on our own node's firmware, not the remote node's by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7710
* fix(ui): translate indoor air quality levels, call the beacon's hardware a node by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7711
* fix(firmware): map NODARA (151) to SoftDevice 6.1.1 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7727
* fix(node): say why AR cannot start instead of coaching forever by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7737
* fix: prevent metric panes truncating on portrait tablets by @mvanhorn in https://github.com/meshtastic/Meshtastic-Android/pull/7698
* fix: surface routing NAKs on remote admin and node requests by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7749
* fix(coverage): Mapterhorn credit on MapLibre and antimeridian regions by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7759
* fix(connections): load connect-time card labels without blocking the main thread by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7775
* fix(data): report a failed startup name backfill instead of crashing by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7776
* fix(database): move a corrupt device database aside instead of crash-looping by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7777
* fix(database): apply a staged restore only at the first open of a database by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7781
* fix(map): draw weather radar smooth when zoomed in by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7779
* fix(node): show the full firmware version in node details by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7770
* fix(nodes): keep heard_on_current_lora current between handshakes by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7785
* fix(logging): write app logs to logcat on google release builds by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7809
* fix(usb): add Seeed XIAO nRF52840 Kit (239a:810b) to device filter by @koshiro in https://github.com/meshtastic/Meshtastic-Android/pull/7838
* fix(usb): add remaining firmware USB IDs to device filter by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7841
* fix(admin): accept admin responses only for requests the app sent by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7847
* fix(coverage): trace Site Planner bands as smooth outlines by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7860
* fix(messaging): show MQTT origin on reactions by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7861
* fix(node): disabled popup menu 'Message' option for unmessageable or unknown nodes by @vpolevikoff in https://github.com/meshtastic/Meshtastic-Android/pull/7871
* fix: stop 2.8.3 map crashes and the connect-list ANR by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7873
* fix(mqtt): accept topic aliases from brokers that send them unasked by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7876
* fix(database): name every Flow query in the Room pool dump by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7878
* fix(database): move a device database aside after a query finds it corrupt by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7874
* fix(mirror): forward taps to MUI devices without a touch panel by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7880
* fix(debug): run the log search off the main thread by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7891
* fix(widget): size the readings to the real cell by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7902
* fix(widget): pick the layout by breakpoint and the line budget by the reported cell by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7912
### 📝 Other Changes
* refactor(database): drop dead pool-timeout recovery by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7782
* refactor(database): use row-value comparison in getLogsSnapshotPage by @sergeich in https://github.com/meshtastic/Meshtastic-Android/pull/7870

## New Contributors
* @mvanhorn made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/7698
* @vpolevikoff made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/7802
* @koshiro made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/7838
* @sergeich made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/7870


## [2.8.3] - 2026-10-20

### 🏗️ Features
* feat(network): a hidden showcase scenario for Demo Mode by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7377
* feat(app): shell-only debug launch switches for onboarding and the trust dialog by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7375
* feat(settings): raise the coding rate over a modem preset by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7405
* feat(firmware): show installed vs latest bootloader before an upgrade by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7409
* feat(auto): notification messaging on Android Auto by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7417
* feat(map-maplibre): start with collapsed attribution strip on seconda… by @Tha14 in https://github.com/meshtastic/Meshtastic-Android/pull/7424
* perf(store-screenshots): wait for the map to draw instead of a fixed 45 seconds by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7501
* feat(desktop): add draggable scrollbars to node and message lists by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7506
* feat(notifications): post reactions on their own channel by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7507
* feat(admin): add Reboot into DFU mode admin action for nRF52 nodes by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7504
* feat(remote-shell): mesh terminal for the firmware DMShell module by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6862
* feat(firmware): play Chirpy Hop while a firmware update runs by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7545
* feat(settings): schema labels for presets and regions, keyword search, diy_only pins by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7544
* feat(map): route MapLibre's log through Kermit on desktop by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7606
* feat(settings): let radio settings be opened and read without a radio by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7621
* feat(connections): keep an old radio connected and gate the app on the firmware update by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7623
* feat(settings): region preset fallback and fixed-precision override frequency by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7626
* feat(connections): show the LoRa preset and region on the connected radio card by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7625
* feat(settings): land a search result on the control it names by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7627
* feat(settings): color picker and swatch for ambient lighting by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7619
* feat(desktop): reactions and new waypoints notification toggles by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7624
* feat(settings): back up and restore the app database by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7629
* feat(node): record observed and inbound traceroutes in the node's history by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7643
### 🖥️ Desktop
* fix(mqtt): remove noop mqtt to allow the mqtt proxy to work on the desktop builds by @Tha14 in https://github.com/meshtastic/Meshtastic-Android/pull/7400
* fix(notifications): put every notification on its own channel and tap target by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7415
* fix(database): delete old mesh logs in bounded batches by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7423
* fix: keep WiFi credentials, addresses and coordinates out of app logs by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7419
* fix: data correctness fixes from the Android audit by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7429
* fix(node): show the real traceroute map on desktop by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7425
* refactor: keep one copy of shared code across platforms by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7432
* fix(ui): localize UI strings, fix stale effect captures, one EmptyState by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7430
* fix(notifications): end low-battery episodes when the tray is cleared by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7546
* Fix/desktop linux tray by @jp-bennett in https://github.com/meshtastic/Meshtastic-Android/pull/7569
* fix(desktop): keep LWJGL whole through ProGuard by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7605
* fix(app): stop declaring Android Auto support by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7645
### 🛠️ Fixes
* fix(map): keep the node track map responsive on long tracks by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7373
* fix(konsist): anchor the scanned-source inputs at the source roots by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7382
* fix(map): frame the mesh clear of the map's own controls by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7385
* fix(node): drop the filter bar's own background inside the list header by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7386
* fix(appfunctions): index functions where AppSearch has no dynamic schema by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7402
* fix(ui): split the link colour per mode by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7406
* fix(settings): stop profile import dropping Mesh Beacon settings by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7416
* fix(database): never publish a replacement pool while the write lock is held by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7418
* fix(prefs): recover corrupt Android prefs files and make toggles atomic by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7420
* fix(navigation): keep each tab's state across tab switches by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7421
* fix(discovery): keep an unheard node's SNR distinct from 0 dB by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7422
* fix(service): correct phone position units and omit missing readings by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7437
* fix(wifi-provision): release the BLE peripheral on retry and on leaving by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7453
* fix(map-maplibre): clear warnings and collect state with lifecycle by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7460
* fix(takserver): log a route export that failed to write by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7459
* fix(node): leave positions without a fix out of the GPX track by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7457
* fix(service): stop the inbound pipeline waiting on node writes by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7464
* fix(app): check a shared map file before importing it by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7463
* fix(ui): show byte sizes in decimal units, formatted for the locale by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7469
* fix(app): stop cleanly on devices the bundled SQLite can't run on by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7470
* fix(service): keep the last-heard write off the inbound lock by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7474
* fix(takserver): keep one route file across reinstalls by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7475
* fix(ui): show transfer rates and file limits in decimal units by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7476
* fix(ble): keep device addresses out of logs by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7478
* fix(ble): export the bond wait receiver so bond broadcasts reach it by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7484
* fix(firmware): show the percent while a maintenance UF2 downloads by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7485
* fix(messaging): let a pinned conversation be unpinned by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7492
* fix(app): restore the Apache HTTP legacy library for Google Maps by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7499
* fix(metrics): break power chart lines across gaps in readings by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7505
* fix(analytics): drop the package from RUM view names by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7525
* fix(node): keep verified contacts verified by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7531
* fix(settings): stop calling Balanced packet authenticity recommended by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7535
* fix(map): show offline manager loading and failure in the offline sheet by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7570
* fix: frequency slot for non-ASCII channel names, mark auto slot by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7580
* fix: restore key backups after a factory reset by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7581
* fix(ci): link protobufs bump summary PRs to the protobufs repo by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7595
* fix(discovery): scan public presets on the default public channel and slot by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7600
* fix(config): refresh the node DB after a live LoRa save by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7620
* fix(node): name unknown traceroute hops by their node id by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7628
* fix(messaging): resend a failed message in place by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7622
* fix(settings): land a search result on the row and highlight it by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7637
* fix(node): use the traceroute map colors in the traceroute chart by @garthvh in https://github.com/meshtastic/Meshtastic-Android/pull/7631
* fix(settings): cap the long name at the 24 bytes firmware 2.8 keeps by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7641
* fix(node): show unknown traceroute hops as unknown and cool down long-press traceroute by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7640
* fix(node): remember Keep on the unheard-nodes banner by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7646
* fix(settings): show GPS pin settings on commercial boards again by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7655
* fix(settings): hide GPS pin settings only on boards whose maker wired the GPS by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7656
* fix(messaging): show seconds in full message timestamps by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7660
* fix(node): remove every unheard node from the banner's Remove by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7667
### 📝 Other Changes
* refactor(data): page the log export, remove dedupe leftovers by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7449
* refactor(map): share the Web Mercator projection with node clustering by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7483
* refactor(ui): share the remote shell's keyboard sink from core/ui by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7526

## New Contributors
* @Tha14 made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/7400


## [2.8.2] - 2026-09-26

### 🏗️ Features
* perf(ui): render QR codes at display density instead of fixed 960px by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6793
* feat: report Android 17 memory-limiter kills via ApplicationExitInfo by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6792
* feat(privacy): shield sensitive UI content from non-tool accessibility services by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6794
* feat(hardware): fetch bootloader OTA quirks from the API, seeded from the bundled asset by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6802
* feat(hardware): fetch the maintenance UF2 manifest from the API, digest-pinned by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6803
* feat(messaging): swipe to reply, double-tap reactions, day separators by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6850
* feat(messaging): per-contact drafts and a quieter composer by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6851
* feat(messaging): name the sender on the jump-to-latest control by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6856
* feat(notifications): offer conversations as bubbles by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6858
* feat(messaging): mark unread, swipe row actions, and pinned conversations by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6857
* feat(messaging): close the quick reaction bar on a tap outside it by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6865
* feat(settings): send the optional ham long_name alongside the call sign by @vidplace7 in https://github.com/meshtastic/Meshtastic-Android/pull/6875
* feat(appfunctions): reconcile system state instead of blind-writing it by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6908
* feat(units): resolve units from the device region, add a Units setting, render through ICU by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6916
* feat(connections): notice when transmit is disabled by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6945
* feat(agents): add the run-meshtastic-android skill with desktop and emulator drivers by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6955
* feat(map): give every map layer its own opacity slider by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6958
* feat(map): filter the map by node role and by how a node was heard by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6959
* feat(settings): align the Mesh Beacon config editor with design#140 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6963
* feat(discovery): suppress beacon invitations for channels the radio already has by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6964
* feat(network): configure HTTP client engines and add platform User-Agent headers by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7008
* feat(ui): blend noise floor into signal quality rating (design#15) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7009
* feat(map): offline banner and Google basemap auto-fallback on connectivity loss by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6998
* feat(node): add an update-status shortcut to the local node menu by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7047
* feat: mark nodes not heard since the LoRa config changed by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7055
* chore: device link disclosure by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7068
* feat(node): overflow the time frame selector instead of crushing it by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7097
* perf: cache-window the hot lists, and modernize the nav3 and adaptive wiring by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7093
* feat(docs): use the real M3 search bar for doc search by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7098
* feat(nfc): share a contact or channel by tapping phones, no tag needed by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7124
* feat(ui): share the link from the share dialog, and say what the dialog does by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7126
* feat(node): signed and verified indicators in place of the PKI lock by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7117
* fix(node): keep a contact's public key when a different one arrives by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7118
* feat(settings): show the license notice on the About screen by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7191
* feat(map): clamp zoom when framing bounds, and let style images use hardware bitmaps by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7245
* refactor(navigation): route deep links through navigation3 UriDeepLinkMatcher by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7246
* refactor(settings): read numeric field bounds from the protobufs field registry by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7242
* feat(telemetry): surface lightning, PM status and soil-water metrics by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7237
* feat(node): rank maker hardware between supported and community in the device badge by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7263
* feat(settings): gate config fields on the schema's firmware versions by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7262
* feat(settings): hide module settings the node reports compiled out by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7272
* feat(mqtt): surface a refused subscription from the broker by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7290
* feat(settings): drive the module gates from the schema by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7296
* feat(settings): label enum pickers from the schema by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7298
* feat(settings): read the labels and helper text the schema already has by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7302
* feat(beacon): honour the advertised frequency slot by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7305
* feat(settings): emit the enum key prefixes the schema strings use by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7306
* feat(search): one M3 search bar, settings search, and node status in search by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7303
* feat(settings): show the unit the schema declares by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7304
* feat(connections): handle hardware without Bluetooth for Android XR by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7318
* feat(connections): handle hardware without USB host for Android XR by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7322
* refactor(connections): give Demo Mode its own section by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7326
* feat(messaging): show whether a delivery receipt was proven by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7284
* feat(messaging): record signing and ack proof on reactions by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7339
### 🖥️ Desktop
* fix(desktop): disable macOS notifications when the process has no app bundle by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6876
* fix(desktop): test the bundle path, not the identifier, before notifying by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6885
* fix(desktop): use standard SPDX license identifier for RPM packaging by @RCGV1 in https://github.com/meshtastic/Meshtastic-Android/pull/7043
* fix(desktop): pin the Flathub screenshots to a commit that survives the squash by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7243
* fix(desktop): keep MapLibre's FFI upcall methods through ProGuard by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7287
* refactor(model): parse the selected device address once by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7328
### 🛠️ Fixes
* fix(navigation): clear deep-link replay cache once applied to the backstack by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6796
* fix(ui): give feedback when a contact or channel import arrives while disconnected by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6798
* fix(database): rebuild the packet FTS index after the schema-52 table recreation by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6808
* fix(map): raise android-maps-utils to 5.1.1 so KML import survives xmlutil 1.0.x by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6811
* fix(database): give every SQLite connection a busy timeout by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6809
* fix(firmware): show the erase wait and upload retries during Legacy DFU by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6812
* fix(map): parse KMZ archives in the F-Droid map overlay renderer by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6834
* fix(firmware): map SoftDevice variants for the new nrf52840 boards by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6843
* fix(navigation): never let the active backstack empty under NavDisplay by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6844
* fix(metrics): eliminate the Vico canvas restore underflow crash by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6847
* fix(ui): bound pane content height under the adaptive three-pane scaffold by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6845
* fix(connection): extend BLE handshake deadlines while config progress flows by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6848
* fix(map): survive the WebView provider update race in Site Planner by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6846
* fix(mqtt): tolerate object-typed payload in MQTT JSON messages by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6839
* fix(messaging): clear and suppress notifications for the conversation on screen by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6849
* fix(messaging): fire swipe row actions once per swipe, and let the snackbar go by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6863
* Stabilize Mid-Session Locale Unit State Test by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6870
* Demote Repeated Offline Heartbeat Rejection Logs to Debug by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6872
* Use Scan-Only Probes After Prolonged Bonded BLE Reconnect Failures by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6871
* fix(permissions): recover from a skipped, denied, or revoked permission instead of dead-ending by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6880
* fix(node): convert temperature before labelling it °F, and show wind in km/h by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6925
* fix(settings): drop the beacon single-target scalars protobufs reserved by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6942
* fix(node): scroll traceroute/log history detail popups by @beecho01 in https://github.com/meshtastic/Meshtastic-Android/pull/6708
* fix(ui): show device roles by name, and stop doubling two percent signs by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6962
* fix(map): gate the MapLibre waypoint editor on isModifiableBy by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6969
* fix(ai): bound assistant messages at what the send path will actually encode by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6970
* fix(firmware): hide USB maintenance where the platform cannot run it by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6974
* fix(map): resolve the persisted basemap before the map first renders by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6978
* fix(network): point the API base URL at the R2-backed apiv2 host by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7004
* fix(settings): floor the beacon broadcast-target list at one row by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7010
* fix(settings): re-learn the node number when the first region set renumbers the radio by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7021
* fix(connections): scope region warnings to the active connection by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/7015
* fix(mqtt): downgrade unparseable-payload decode logs from error to warn by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7040
* fix(node): gate direct messages on holding a public key by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7050
* fix(takserver): skip compressed v1 TAK packets to stop duplicate contacts by @texaskst in https://github.com/meshtastic/Meshtastic-Android/pull/7020
* fix(firmware): move firmware artifact fetching onto the R2 hosts by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7073
* fix(settings): fetch Mesh Beacon config from remote-admin nodes by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7077
* fix(messaging): keep the composer IME session stable while the node list changes by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7079
* fix(network): never send heartbeat nonce 1, the firmware NodeInfo-ping trigger by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7078
* fix(lora): correct preset SNR floors and signal colors by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7110
* fix(settings): allow all available spread factors by @gargomoma in https://github.com/meshtastic/Meshtastic-Android/pull/7119
* fix(nfc): write to tags that have never been NDEF-formatted by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7123
* fix(node): stop presenting MQTT-only nodes as unheard on the current LoRa by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7138
* fix(node): revert the time frame selector to a segmented row by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7142
* fix(messaging): keep the Enter key in the message composer by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7155
* fix(storeforward): dedupe a router replay by original_id by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7158
* fix(service): keep the process alive and awake through firmware updates and scans by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7159
* fix(messaging): key conversations to channel identity, not slot index by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7162
* fix(ui): drop the lazy list cache windows that crash inside a lookahead scope by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7185
* fix(settings): state lockdown's irreversibility in the enable dialog by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7171
* fix(network): point the API base URL at the production host by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7197
* fix(discovery): write a dwell and its parent check in one transaction by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7204
* fix(map): keep the 300 ms ease on MapLibre camera nudges by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7240
* fix(ble): replace deprecated preConflate with bufferCapacity by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7236
* fix(model): fold 0xAE into the hash of an AEAD channel by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7239
* fix(model): align the US first-setup preset with the device screen by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7244
* fix(settings): name config exports after the long name, not the short name by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7248
* fix(nodes): the direct filter no longer returns MQTT nodes by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7256
* fix(mqtt): TLS switch shows and sets the stored flag for the public broker by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7255
* fix(connection): name the transport in handshake stall reports by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7276
* fix(mqtt): subscribe with the options the negotiated protocol version allows by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7273
* fix(analytics): give crash reports the radio that produced them, a real blame frame, and a ceiling by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7274
* fix(settings): write the external notification duration in milliseconds by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7307
* fix(node): keep the node counts visible while searching by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7311
* fix(ble): don't arm a BLE transport on hardware without Bluetooth by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7321
* fix(connections): refuse serial addresses without USB host by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7327
* fix(service): stop a stale saved address overwriting a newer selection by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7329
* fix(service): stay foreground only for an address that can connect by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7330
* fix(messaging): clarify the message filter controls by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7324
* fix(notifications): give bubbles an adaptive icon by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7336
* fix(position): send no coordinates with a position request when we have none by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7361
### 📝 Other Changes
* refactor(settings): edit the status message on the user screen by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6951
* refactor(map): retire the maps-utils workarounds its 5.1 fixes made stale by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7046
* refactor(prefs): keep each surface's filters in one state object by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7120
* refactor(appfunctions): migrate to AppFunctionServiceEntryPoint by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/7340

## New Contributors
* @azchohfi made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/6864
* @gargomoma made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/7119


## [2.8.1] - 2026-08-20

### 🏗️ Features
* feat(settings): add 2.8 amateur and EU Lite/Narrow LoRa regions by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6548
* feat(takserver): surface mesh nodes to ATAK as CoT contacts (mesh-to-CoT) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6554
* feat: distinguish saved coverage estimates in the map layers sheet by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6578
* Align Android message status wording by @RCGV1 in https://github.com/meshtastic/Meshtastic-Android/pull/6133
* feat(settings): export the node database as JSON by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6610
* feat(tak): show local server status by @RCGV1 in https://github.com/meshtastic/Meshtastic-Android/pull/6599
* feat(messaging): add optional full message timestamps by @simulationstation in https://github.com/meshtastic/Meshtastic-Android/pull/6639
* feat(settings): warn before enabling licensed (ham) mode by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6632
* perf(startup): move WorkManager and AppFunctions init off the main thread by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6648
* feat(analytics): report key user interactions as named RUM actions by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6654
* feat(node): surface incomplete nodes with a badge and show them by default by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6673
* refactor(maps): share custom tile providers by @simulationstation in https://github.com/meshtastic/Meshtastic-Android/pull/6641
* feat(demo): make Demo Mode reachable and populated in release builds by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6691
* feat(lora): honor a pinned-preset intent advertised for UNSET by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6711
* feat(icons): add Material icons for custom SF Symbols and fix soil telemetry icons by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6722
* feat(settings): add About screen with hardware carousel and rename license screen to Acknowledgements by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6721
* feat(firmware): add nRF52/RP2040 factory erase and OTAFIX bootloader upgrade over USB by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6526
* feat(node): label SNR quality on the Node Details signal row by @beecho01 in https://github.com/meshtastic/Meshtastic-Android/pull/6703
* fix(database): raise default cache limit and warn before eviction by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6742
* feat(tak): add TAK Mesh Channel setting for outbound TAK traffic by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6770
### 🖥️ Desktop
* fix(desktop): stop SIGSEGV on every Linux notification by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6543
* fix(desktop): free the GError and release libnotify on shutdown by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6544
* fix(desktop): restore BLE scanning and connecting in packaged builds by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6558
* fix(service): stop blocking getString on Dispatchers.Default-reachable notification paths by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6668
* fix(messaging): disambiguate sender-scoped packet IDs by @simulationstation in https://github.com/meshtastic/Meshtastic-Android/pull/6624
* fix(connections): hide the replay demo entry when its capture asset is absent by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6692
* fix(lifecycle): harden packet admission and transport ownership by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6716
### 🛠️ Fixes
* fix(ui): give rx_snr real presence semantics end to end by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6523
* fix(debug): restore node ID hex annotations broken by the Wire migration by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6532
* fix(nodes): suppress alerts during initial database sync by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6538
* fix(ble): pause background RSSI polling by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6539
* fix(database): recover wedged observer pools by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6540
* fix(docs): publish only screenshots a synced page references by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6557
* fix(icons): differentiate google/fdroid debug launcher icons by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6564
* fix(tak): re-encode bundled .p12 certs with legacy PKCS#12 algorithms for Android ≤ 9 ATAK compatibility by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6569
* fix: Site Planner map/camera parity with iOS by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6577
* fix(service): unwedge the inbound pipeline behind stale-Connected zombies by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6587
* fix(map): scope location tracking to the visible lifecycle by @simulationstation in https://github.com/meshtastic/Meshtastic-Android/pull/6602
* fix(konsist): normalize source paths on Windows by @simulationstation in https://github.com/meshtastic/Meshtastic-Android/pull/6604
* fix(map): reuse cluster items across camera recompositions by @simulationstation in https://github.com/meshtastic/Meshtastic-Android/pull/6605
* fix(fdroid): ship 16 KB-compatible GeoPackage SQLite by @simulationstation in https://github.com/meshtastic/Meshtastic-Android/pull/6606
* fix(tak): gate V2 packets on known firmware by @RCGV1 in https://github.com/meshtastic/Meshtastic-Android/pull/6600
* fix(messaging): wait for shared-contact routing ACK by @simulationstation in https://github.com/meshtastic/Meshtastic-Android/pull/6603
* fix(build): sign debug builds with a shared checked-in keystore by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6615
* fix(ci): unbreak the merge queue on Gradle 9.6.1 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6636
* fix(ui): add MQTT context to channel uplink/downlink toggle labels by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6614
* fix(i18n): localize emoji picker strings by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6628
* fix(database): delete nodes and metadata atomically by @simulationstation in https://github.com/meshtastic/Meshtastic-Android/pull/6623
* fix(ci): sync Flatpak Gradle distribution by @simulationstation in https://github.com/meshtastic/Meshtastic-Android/pull/6625
* fix(mqtt): isolate overlapping client sessions by @simulationstation in https://github.com/meshtastic/Meshtastic-Android/pull/6616
* fix(data): stop "1 hour" log retention from wiping the MeshLog table by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6635
* fix(node): chart environment metrics in the user's display units by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6634
* fix(messaging): time out orphaned "Sending..." messages into a retryable failure by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6630
* fix(ui): stop emoji picker clipping text at large font scales by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6631
* fix(service): await persisted device before boot reconnect by @simulationstation in https://github.com/meshtastic/Meshtastic-Android/pull/6617
* fix(node): stop compass updates while backgrounded by @simulationstation in https://github.com/meshtastic/Meshtastic-Android/pull/6620
* fix(service): load persisted MeshLog cleanup policy by @simulationstation in https://github.com/meshtastic/Meshtastic-Android/pull/6621
* fix(usb): validate permission callbacks by @simulationstation in https://github.com/meshtastic/Meshtastic-Android/pull/6622
* fix(settings): refresh delayed remote public keys by @simulationstation in https://github.com/meshtastic/Meshtastic-Android/pull/6638
* fix(ui): locale-aware unit formatting and message-view font scaling (design audit) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6629
* fix(android): preserve shared text in deep links by @simulationstation in https://github.com/meshtastic/Meshtastic-Android/pull/6619
* fix(test): isolate androidApp unit tests from the production Application by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6644
* fix(settings): show REDACTED for a remote node's withheld private key by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6649
* fix(ui): surface watchdog-forced reconnects in the nav connection icon by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6655
* fix(ble): enable Kable preConflate to prevent scan-callback ANRs by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6652
* fix(ui): restore bottom time-axis height at large font scales by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6656
* fix(telemetry): repoint 1-Wire temperature at per-channel fields, adopt ADC voltage by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6653
* fix(analytics): cover local firmware sideloads and report message_send in the foreground by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6660
* fix(database): bound withDb execution so one wedged callback can't stall every write by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6661
* fix(konsist): anchor path rules to the scanned checkout root so the commonMain guard isn't vacuously green in agent worktrees by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6665
* fix(database): recover from Room's silent connection-pool wedge (#6608) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6658
* fix(settings): restore channels from device profiles by @simulationstation in https://github.com/meshtastic/Meshtastic-Android/pull/6618
* fix(map): open Site Planner for the selected node by @simulationstation in https://github.com/meshtastic/Meshtastic-Android/pull/6640
* fix(map): allow layers with generic MIME types by @ayysasha in https://github.com/meshtastic/Meshtastic-Android/pull/6663
* fix(ui): move event firmware branding off the app bar by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6676
* fix(lora): validate 2.4 GHz bandwidth options by @RCGV1 in https://github.com/meshtastic/Meshtastic-Android/pull/6529
* fix(build): track compose-multiplatform's actual version in the flatpak arm64 force-resolve by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6694
* fix(build): declare navigationevent-compose explicitly, fixing Dokka's metadata compile by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6698
* fix(notifications): stop repeated protected position alerts by @ayysasha in https://github.com/meshtastic/Meshtastic-Android/pull/6700
* fix(lora): keep a deliberately pinned preset at fresh setup by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6710
* fix(admin): retain session refresh across multi-hop latency by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6718
* fix(discovery): restore radio state after interrupted scans by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6717
* fix(network): handle IPv6 mDNS addresses correctly, refresh on re-announce by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6729
* fix(ui): request HIGH error correction for generated QR codes by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6730
* fix(barcode): narrow the F-Droid scanner to QR-only by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6731
* fix(ai): read the real inference source instead of hardcoding it by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6732
* fix(firmware): add fallback painter to device hardware image by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6733
* fix(map): restore osmbonuspack native styling, fix tile-scaling gap by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6735
* fix(takserver): wire TAKPacket-SDK's logger, surface remarks-stripped by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6736
* fix(node): confirm before clearing a node's position track by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6745
* fix(takserver): route TAK self-test through the real v1/v2 dispatch path by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6746
* fix(map): scope Google Maps clustering to the viewport above 1000 nodes by @beecho01 in https://github.com/meshtastic/Meshtastic-Android/pull/6739
* fix(node): make node-list search case-insensitive for non-ASCII names by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6753
* fix(ble): refresh a stale GATT cache during ordinary reconnects by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6744
* fix(connections): open the region picker directly from the region card by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6743
* fix(tak): duplicate ATAK contacts on v1 GeoChat + surface v1-fallback notice by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6759
* fix(connections): gate manual + recent TCP connects on ACCESS_LOCAL_NETWORK by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6766
* fix(service): explain, don't hang, when a TCP reconnect lacks local-network access by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6767
* fix(firmware): point OTAFIX bootloader self-update at meshtastic's own fork by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6769
* fix(firmware): map T_ECHO_CARD (136) to SoftDevice 6.1.1 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6776
* fix: derive temperature unit from locale temperature preference, not distance system by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6775
* fix(ci): bump verify-flatpak's vendored Gradle dist to 9.7.1 to match the wrapper by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6782
* fix(dfu): back off correctly when Android throttles BLE scan-starts by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6784
### 📝 Other Changes
* refactor(compose): adopt keyed SideEffect and drop redundant config write-back effects by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6684
* refactor(firmware): dedupe the Android/JVM download byte-copy loop by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6737

## New Contributors
* @clayburn made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/6531
* @simulationstation made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/6602
* @ayysasha made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/6663
* @beecho01 made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/6703


## [2.8.0] - 2026-08-01

### 🏗️ Features
* feat(export): add hop start and relay node columns to CSV export by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5822
* feat(mqtt): add phone-local MQTT proxy cutoff control by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5823
* feat(node): show our node shortname chip on the Nodes tab by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5820
* feat(settings): add remote "Set time" admin action by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5821
* feat(network): on-device capture-replay transport + ingestion fuzzing/hardening by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5846
* perf(node): add stable keys and contentType to telemetry chart lists by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5869
* feat(connections): list only BLE devices visible via scan by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5877
* feat(ui): use modem-preset-relative SNR thresholds for signal quality by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5903
* feat(firmware): link OTAFIX bootloader from slow-DFU success screen by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5917
* feat(node): add GPX export to position log screen by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5919
* feat: offline-first event firmware metadata (JSON schema + bundled asset) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5920
* feat(firmware): drive event firmware branding from bundled metadata by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5929
* feat(lora): consume region→preset compatibility map + TINY presets (protobufs #951) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5834
* feat(lockdown): firmware lockdown mode (provision / unlock / lock-now) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5939
* feat(lora): gate region→preset map + TINY presets on firmware capability by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5941
* feat(security): surface XEdDSA packet signing in node & messaging UI by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5976
* fix(security): make XEdDSA signing shield green & prominent by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5980
* Prevent Range Test from running on public/default channel by @dubsector in https://github.com/meshtastic/Meshtastic-Android/pull/5986
* feat(network): migrate TcpTransport to ktor-network (commonMain) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5995
* feat(ui): StatusSurface AA legibility + node-details signing/transport polish by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5985
* feat: NFC tag writing for shared contacts and channels by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6030
* feat: Waypoint geofences (editor, map overlays, alert engine)  by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6014
* feat(lora): default US region to LongTurbo preset by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6009
* feat(connections): add deep link to trigger a connection by address by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6036
* feat(desktop): add Flathub screenshots to metainfo.xml by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6042
* feat(testing): debug-only skip_onboarding intent extra for AI/CI tooling by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6044
* feat(discovery): surface received Mesh Beacon invitations by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6043
* feat(firmware): nRF52 legacy BLE DFU — stock-bootloader fixes + stranded-device recovery by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6041
* feat(settings): wire is_unmessagable/is_licensed into DeviceProfile export/import by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6065
* Style GeoJSON overlays from simplestyle-spec (fill/stroke) by @garthvh in https://github.com/meshtastic/Meshtastic-Android/pull/6088
* feat(discovery): Mesh Beacon client with iOS 014-mesh-beacons parity by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6097
* feat(messaging): translate chat messages in-place with on-device ML Kit (google flavor only) by @thebentern in https://github.com/meshtastic/Meshtastic-Android/pull/6103
* feat(database): unify device database across transports by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6096
* feat: compute EPA NowCast AQI from PM2.5 history by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6102
* Add secure key backup/restore/delete for security config by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6105
* feat(messaging): @mention with deep-link to node detail (#6098) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6108
* feat(node): label power channels and fix pressure axis scale by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6111
* Show outgoing message status text by @RCGV1 in https://github.com/meshtastic/Meshtastic-Android/pull/6121
* feat(map): Site Planner coverage integration — import + estimate by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6136
* feat(node): show CO₂ sensor temperature & humidity on Air Quality page by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6143
* feat(node): histogram of nodes per hop distance (#5745) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6146
* feat(map): F-Droid map-layer parity — share layer UI + logic in common source (#6138) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6148
* Promote CO2 temperatures to summary if no other temp is present. by @DaneEvans in https://github.com/meshtastic/Meshtastic-Android/pull/6153
* feat(firmware): Confirm local firmware files before flashing by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6083
* feat(messaging): split Conversations into collapsible Channels/DM sections by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6169
* perf(mqtt): drop payload-less client-proxy downlinks before forwarding by @thebentern in https://github.com/meshtastic/Meshtastic-Android/pull/6171
* feat(map): send a waypoint as a DM or to a specific channel by @joeyleake in https://github.com/meshtastic/Meshtastic-Android/pull/6218
* feat(firmware): nightly preview channel behind the hidden-features unlock by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6225
* perf(r8): enable optimization for release builds (keep unobfuscated) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6275
* feat(analytics): restore RUM view tracking on Nav3 (Google flavor) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6281
* perf(analytics): match iOS Datadog RUM monitoring, drop dead timber dep by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6278
* Align NFC contact import and share dialogs with Design Standards v1.4 by @thebentern in https://github.com/meshtastic/Meshtastic-Android/pull/6332
* feat(settings): add packet authenticity policy by @RCGV1 in https://github.com/meshtastic/Meshtastic-Android/pull/6178
* feat(messaging): redesign message bubbles toward the M3 conversation pattern by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6368
* feat(notifications): align message notifications with Android best practices by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6371
* feat(node): group related metric cards into vertical columns by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6431
* feat(node): show AQI in the air quality graph and table by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6434
* feat(event): DEF CON 34 logo and full brand palette in event theming by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6483
### 🖥️ Desktop
* fix(data): stale firmware/hardware caches — stop cancelling slow API refreshes, prune pulled releases, seed from newer bundles by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6060
* fix(geofence): restrict crossing alerts to creator, add per-geofence opt-in by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6117
* fix(ble): refresh GATT cache around ESP32 OTA profile changes by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6166
* Add firmware update notice by @RCGV1 in https://github.com/meshtastic/Meshtastic-Android/pull/6309
* fix: make NotificationManager.dispatch await the platform send by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6326
* fix(database): make DB updates atomic across device switches by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6256
* fix(ci): defer desktop packaging toolchain resolution by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6401
* fix(settings): retain config session across navigation by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6449
* fix(event): honor disabled node events, gate brand URLs, observe the manifest by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6499
### 🛠️ Fixes
* fix(mqtt): make the MQTT client-id unique per connection by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5755
* fix(ble): Harden BLE connection lifecycle by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5795
* fix(build): isolate ML Kit GenAI to the Google flavor (fix F-Droid rb-check) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5824
* fix(notifications): open node detail when tapping 'New Node Seen' notification by @LesterCheng in https://github.com/meshtastic/Meshtastic-Android/pull/5752
* fix(appfunctions): keep AppSearch document-factory constructors under R8 full mode by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5829
* fix(service): resolve selected-device startup race by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5828
* fix(database): defer FTS backfill on cold start and enforce single-connection pool by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5841
* fix(ble): retrigger connection when bonding is interrupted by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5849
* fix(desktop): terminate process on exit; quit on close when no tray by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5858
* fix(settings): crash opening Position radio-config screen by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5862
* fix(settings): gate Traffic Management config at firmware v2.8.0 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5864
* fix(network): retry transient connection/IO failures to api.meshtastic.org by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5870
* fix(ui): recognize VPN and all networks for network scan availability by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5882
* fix(data): separate refresh timeouts from Room persistence by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5881
* fix(service): recover stalled WiFi/TCP handshakes by cycling active transport by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5856
* fix(ui): prevent duplicate LazyColumn keys in node metrics logs by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5890
* fix(network): preserve TCP reconnect backoff on short sessions by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5893
* fix(connections): coordinate BLE and TCP scan lifecycle by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5887
* fix(ui): show Wi-Fi unavailable banner only during active network scan by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5892
* fix(network): migrate to mqtt-client 0.4.0 (IP-literal TLS fix) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5895
* fix(ble): require fresh advertisement for auto-reconnect by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5912
* fix(firmware): harden ESP32 OTA + nRF DFU update paths (hardware-validated) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5915
* fix(firmware): batch of P3 OTA/DFU cleanups from the #5915 audit by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5916
* fix(firmware): render chirpy mascot via painterResource in update dialog by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5925
* fix(usb): Add serial presence recovery for USB replug by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5923
* fix(data): Persist TAK module config by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5933
* fix(usb): Suppress expected serial close warnings by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5932
* refactor(connections): Derive DeviceType from InterfaceId by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5935
* fix(usb): Surface permission denial as permanent disconnect by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5943
* refactor(ble): Make Kable connect fallback explicitly bounded by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5944
* refactor(connections): Show one active transport pane by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5956
* fix(ble): Restore bounded bonded reconnect fallback by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5960
* fix(docs): preserve #anchor when rewriting sibling links for Docusaurus by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5963
* fix(ble): Bound Android bonding wait by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5967
* fix(ble): Avoid duplicate bonding retries after pairing failure by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5969
* fix(ble): Stop transport connect after failed bonding by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5973
* fix(ble): Fail bonding promptly when polled state returns none by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5982
* fix(car): wire notifications & emergency, fix TabTemplate crash, pin car-app to stable by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5997
* fix(qr): Serialize channel import writes by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/5999
* fix(ui): stop node signal pill from wrapping; restore full-width spread by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6007
* fix(car): suppress INVISIBLE_MEMBER in CarScreensTest for fdroid build by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6010
* fix(docs): stop builds from churning tracked docs screenshots by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6012
* fix(qr): Preserve incoming channels when adding from QR by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6013
* fix(car): notification-only car messaging for production; park templated behind flag by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6015
* fix(firmware): repair nRF USB firmware update and post-update reconnect by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6018
* fix(ble): Handle scan registration failure by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6019
* fix(discovery): show disabled reason below Start Analysis button by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6027
* fix(qr): Stabilize scanner lifecycle and imports by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6040
* fix(connections): label the connecting-card button "Stop Connecting" by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6046
* fix(messages): Refresh channel placeholders after updates by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6054
* fix(qr): Filter duplicate ADD imports by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6056
* fix(ci): rename skip_author to ignore_usernames in .coderabbit.yaml by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6069
* fix(qr): Apply channel replacements reliably by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6072
* fix(logs): Allow access to DebugPanel Logs while disconnected by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6074
* fix: harden against adversarial mesh-fuzz findings (crash, GC-thrash, unbounded growth, OOM) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6093
* fix: remove satellite-count chip from node-list metrics row by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6100
* fix: derive phone-UI units from OS locale, not radio display config by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6101
* fix(ui): align AdaptiveTwoPane split to the adaptive directive breakpoint by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6112
* fix(settings): Apply manual channel writes in order by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6077
* fix(settings): Generate fresh PSK for named manual channels by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6076
* fix(discovery): let default-channel users start a scan by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6120
* fix(discovery): ship a fresh LoRaConfig when switching to a beacon's preset by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6135
* fix(runtime): harden BLE profile, OTA setup, and DB access by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6126
* fix(messaging): use stored contact_key to avoid duplicate LazyColumn key crash (#6131) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6142
* fix(metrics): air-quality chart legend follows plotted data, not selection by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6145
* fix(firmware): Keep bundled release discovery available by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6082
* fix(dfu): Detect legacy bootloaders before secure fallback by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6079
* fix(firmware): Retry ESP32 OTA service connections cleanly by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6081
* fix(database): recover firmware metadata reads after DB pool churn by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6177
* fix: address 2.8.0 release-audit findings by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6189
* fix: keep node-mute authoritative over @mentions by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6190
* fix: dedup node lists to prevent LazyColumn duplicate-key crash by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6193
* fix(discovery): restore radio home config after an interrupted scan by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6192
* fix(service): route notification quick-replies through the send pipeline; drop dead parcelize plugin by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6196
* fix(firmware): never offer an alpha release older than current stable by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6198
* fix(settings): keep the Debug Panel accessible while disconnected by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6199
* fix(database): force Room single-connection pool on all platforms by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6202
* fix(dfu): harden Legacy nRF52 recovery after BLE stalls by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6201
* fix(dfu): classify disconnects from failed Legacy writes by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6209
* fix(database): migrate device identity across firmware 2.8 renumbering by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6228
* fix(database): make completed cross-transport merges retry-idempotent by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6231
* fix(database): route all one-shot DB writes through the merge drain barrier by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6233
* fix(database): make the injected DiscoveryDao follow the active database by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6236
* fix(agents): datadog-rum-investigator blocked by Datadog MCP UUID mount prefix by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6241
* Fix: add back navigation to Clean Node Database screen by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6264
* fix: stabilize traceroute map node identity & fix log metric alignment by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6270
* fix(connections): show device long names in the connection manager (#5808) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6271
* fix: adopt 2024 EPA PM2.5 AQI breakpoints for cross-platform alignment by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6273
* fix(analytics): restore Datadog RUM network tracking (google) & unify service name by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6280
* fix(connections): use a segmented button for transport selection by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6285
* fix: silence false-positive Instantiatable lint on ExtensionAppFunctionService by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6293
* fix: label channel share FAB "Import/Export" and announce Close when expanded by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6303
* fix: normalize F-Droid QR camera frames by @RCGV1 in https://github.com/meshtastic/Meshtastic-Android/pull/6319
* fix: preserve add mode in legacy channel URLs by @RCGV1 in https://github.com/meshtastic/Meshtastic-Android/pull/6320
* fix: align channel QR share contract by @RCGV1 in https://github.com/meshtastic/Meshtastic-Android/pull/6325
* fix: keep cached data flowing when api.meshtastic.org is down by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6335
* Fix literal backslashes in strings with escaped apostrophes by @thebentern in https://github.com/meshtastic/Meshtastic-Android/pull/6336
* fix(map): allow editing/deleting your own locked waypoint by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6344
* fix(waypoint): reject non-owner modification of a stored locked waypoint by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6348
* fix(nodes): refresh distance when display units change by @CatSu-OSM in https://github.com/meshtastic/Meshtastic-Android/pull/6351
* fix(map): retain camera across tab navigation by @CatSu-OSM in https://github.com/meshtastic/Meshtastic-Android/pull/6352
* fix(database): reduce write-lane pressure from one-shot reads by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6255
* fix(nav): register /wifi-provision and /discovery as https App Links by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6365
* fix(node): stop metric-card trailing values crushing to one-char-per-line by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6374
* fix(node-metrics): apply full typography style instead of fontSize-only by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6375
* fix(node): respect display units for position ground speed by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6376
* fix(node): reconcile stale identity replays after renumbering by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6259
* fix(ui): add horizontal padding for position flags list item by @dzmpr in https://github.com/meshtastic/Meshtastic-Android/pull/6369
* fix(messaging): reduce composer recomposition and typing jank by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6318
* fix(ble): harden reconnect sessions and Android scan lifecycle by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6384
* fix(settings): stop dropping admin config responses (0% stall, missing remote channels) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6391
* fix(hardware): throttle repeated catalog refreshes for cache misses by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6399
* fix(firmware): decode manifests independent of content type by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6400
* fix(firmware): don't treat unparseable version as "too old" (#3726) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6408
* fix(channels): store channel set per-device to stop cross-device duplicates (#4623) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6409
* fix(android): avoid retaining activity in Coil singleton factory by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6403
* fix(messaging): use mesh time for message timestamps and grouping by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6422
* fix(strings): correct English subnet label by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6425
* fix(android): avoid resource stalls in connection status by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6398
* fix(node): show node counts without truncation by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6433
* fix(model): gate TAK module config on firmware 2.8.0 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6435
* fix(data): don't let coarse position reports overwrite precise coordinates by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6432
* fix(car): drop CarAppService from production manifests to satisfy Play car-app review by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6438
* fix(map): configure OSMdroid user agent at F-Droid startup by @jeremiah-k in https://github.com/meshtastic/Meshtastic-Android/pull/6448
* fix(strings): remove stray "to" in share location description by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6463
* fix(mqtt): scope user-CA trust to the MQTT connection by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6464
* fix(logging): stop reporting expected conditions as crashes by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6470
* fix(map): stop reporting cancelled layer loads as errors by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6468
* fix(network): resync stream framing and stop reporting expected disconnects as errors by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6469
* fix(notifications): guard blank conversation-shortcut labels by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6472
* fix(service): guarantee startForeground is reached or MeshService stops itself by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6471
* fix(node): disambiguate signal-log packet keys by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6492
* fix(mqtt): log throwable-less client errors at warn by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6493
* fix(connections): dedupe recent-TCP and reaction list keys by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6494
* fix(map): allow local deletion of any waypoint, locked or not by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6497
* fix(model): rssi explicit presence for protobufs 2.7.26.138 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6498
* fix(connections): send set_time_only at MyNodeInfo instead of onNodeDbReady by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6503
* fix(ui): stop discarding measured-zero sensor and RSSI readings by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6507
* fix(mqtt): stop reporting transport failures as credential rejections by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6506
### 📝 Other Changes
* refactor(takserver): commonize TAK SDK pipeline, drop redundant zstd/xpp3 deps by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5871
* refactor(settings): remove Traffic Management module config by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5878
* refactor(firmware): dedupe BLE/DFU OTA transport + handler boilerplate by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5918
* refactor(data): consolidate bundled-asset loading behind BundledAssetReader by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5921
* refactor(core:ui): drop redundant SinglePaneSceneStrategy from NavDisplay by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5934
* refactor: drop two over-engineered seams (enum + stdlib Base64) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5945
* refactor(ui): migrate MapView dialog to Compose M3 + drop legacy material dependency by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5988
* refactor(settings): replace SimpleDateFormat with kotlinx-datetime by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5992
* refactor(car): drop dead FuzzyNodeNameResolver duplicate by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5994
* refactor(qr): apply channel imports atomically via edit-settings transaction by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6170
* refactor(di): drop the F-Droid ApiService stub, use the real API client in both flavors by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6226
* refactor(map): adopt maps-compose 8.4.0 stock clustering, drop custom renderer workaround by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6301
* refactor(map): migrate custom overlays to the maps-utils 5.0 data layer by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6304
* refactor(ui): remove StatusSurface scrim behind status-colored chips by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6367
* perf(docs): skip Dokka when no API sources changed, drop test modules from aggregation by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6412
* fix(desktop): restore eager JBR javaHome pin for ProGuard packaging by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6414
* Clean up configuration menus by @pdxlocations in https://github.com/meshtastic/Meshtastic-Android/pull/6478
* chore(deps): update org.meshtastic:mqtt-client to v0.8.0 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/6508

## New Contributors
* @LesterCheng made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/5752
* @dubsector made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/5986
* @garthvh made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/6088
* @coderabbitai[bot] made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/6180
* @madeofstown made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/6210
* @joeyleake made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/6218
* @sashko made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/6315
* @CatSu-OSM made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/6351
* @dzmpr made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/6369
* @pdxlocations made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/6478


## [2.7.14] - 2026-06-03

### 🏗️ Features
* refactor(ble): Centralize BLE logic into a core module by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4550
* feat(ble): Add support for `FromRadioSync` characteristic by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4609
* feat(widget): Add Local Stats glance widget by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4642
* chore(deps): bump deps to take advantage of new functionality by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4658
* feat(maps): Google maps improvements for network and offline tilesources by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4664
* feat: Improve edge-to-edge and display cutout handling by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4669
* feat: upcoming support for tak and trafficmanagement configs, device hw by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4671
* feat: settings rework by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4678
* feat: settings rework part 2, domain and usecase abstraction, tests by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4680
* feat: service decoupling by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4685
* refactor: migrate :core:database to Room Kotlin Multiplatform by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4702
* refactor(ble): improve connection lifecycle and enhance OTA reliability by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4721
* refactor: migrate preferences to DataStore and decouple core:domain for KMP by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4731
* refactor: migrate core modules to Kotlin Multiplatform and consolidat… by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4735
* feat: Migrate project to Kotlin Multiplatform (KMP) architecture by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4738
* refactor: migrate from Hilt to Koin and expand KMP common modules by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4746
* refactor: migrate core UI and features to KMP, adopt Navigation 3 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4750
* feat: introduce Desktop target and expand Kotlin Multiplatform (KMP) architecture by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4761
* build(desktop): enable ProGuard for release builds by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4772
* feat(desktop): implement DI auto-wiring and validation by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4782
* feat(desktop): expand supported native distribution formats by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4783
* feat: Complete ViewModel extraction and update documentation by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4817
* refactor: Replace Nordic, use Kable backend for Desktop and Android with BLE support by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4818
* feat: Integrate notification management and preferences across platforms by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4819
* feat: service extraction by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4828
* feat: build logic by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4829
* feat: Desktop USB serial transport by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4836
* Add "Exclude MQTT" filter to Nodes view. by @VictorioBerra in https://github.com/meshtastic/Meshtastic-Android/pull/4825
* feat: mqtt by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4841
* feat: Integrate Mokkery and Turbine into KMP testing framework by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4845
* feat: Complete app module thinning and feature module extraction by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4844
* feat: Enhance test coverage  by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4847
* feat: Implement KMP ServiceDiscovery for TCP devices by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4854
* feat: Add KMP URI handling, import, and QR code generation support by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4856
* feat: KMP Debug Panel Migration and Update Documentation by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4859
* feat: Migrate to Room 3.0 and update related documentation and tracks by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4865
* feat: Implement iOS support and unify Compose Multiplatform infrastructure by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4876
* Add InlineMap implementation for F-Droid build by @theKorzh in https://github.com/meshtastic/Meshtastic-Android/pull/4877
* refactor(desktop): remove native MenuBar from main window by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4888
* feat: Migrate networking to Ktor and enhance multiplatform support by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4890
* refactor: adaptive UI components for Navigation 3 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4891
* feat: Integrate AlertHost into desktop application and add UI tests by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4893
* feat: implement global SnackbarManager and consolidate common UI setup by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4909
* feat: implement unified deep link routing for Kotlin Multiplatform by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4910
* refactor: BLE transport and UI for Kotlin Multiplatform unification by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4911
* Refactor map layer management and navigation infrastructure by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4921
* feat: migrate to Material 3 Expressive APIs by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4934
* Refactor nav3 architecture and enhance adaptive layouts by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4944
* feat(tak): introduce built-in Local TAK Server and mesh integration by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4951
* feat(analytics): expand DataDog RUM integration and align with iOS parity by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4970
* feat(wifi): introduce BLE-based WiFi provisioning for nymea-compatible devices by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4968
* feat(wifi-provision): add mPWRD-OS branding and disclaimer banner by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4978
* feat(charts): adopt Vico best practices, add sensor data, and migrate TracerouteLog by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5026
* refactor(icons): migrate to self-hosted VectorDrawable XMLs via MeshtasticIcons by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5030
* feat(messaging): add IME Send action to message input by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5047
* feat(metrics): redesign position log with SelectableMetricCard and add CSV export to all metrics screens by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5062
* feat(core/ui): add safeLaunch, UiState, KMP permissions, and CMP lifecycle modernization by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5118
* feat(desktop): add entitlements and wire MeshConnectionManager into orchestrator by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5127
* feat(environment): add 1-Wire multi-thermometer (DS18B20) display support by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5130
* feat: add high-contrast theme with accessible message bubbles by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5135
* feat(mqtt): migrate to MQTTastic-Client-KMP by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5165
* feat(mqtt): adopt mqttastic-client-kmp 0.2.0 — disconnect reasons + Test Connection by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5181
* feat(firmware): nRF52 BLE Legacy DFU support by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5209
* feat(service): send polite ToRadio(disconnect=true) before transport close by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5210
* feat(node): smoother remote-admin UX with per-node session tracking by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5217
* fix(ble): unblock reconnect + kable audit (logging, priority, backoff, StateFlow) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5222
* feat: Enhance mPWRD-os WiFi provisioning success state and UI components by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5225
* feat(messaging): add entry points for filter settings by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5229
* feat(messaging): send message on Enter keypress by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5246
* feat(desktop): native OS notifications via libnotify/osascript/PowerShell by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5253
* feat(auto): enable Android Auto messaging notifications by @riddlemd in https://github.com/meshtastic/Meshtastic-Android/pull/5265
* fix: update emoji catalog metadata and improve picker synchronization by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5292
* fix: update notification icon by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5293
* feat(connections): connection sorting & conversation empty channel ranking by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5295
* fix(connections): improve BLE scan reliability and UI lifecycle by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5329
* feat: event firmware easter egg with ambient branding by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5354
* feat: align theme with Design Standards v1.3, remove contrast setting by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5355
* feat(desktop): fix mac notifications, new desktop icons by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5403
* Update notification intents and deep link URI format by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5408
* fix: clarify position precision as ± radius  by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5428
* feat: TAK v2 protocol integration with zstd compression and full CoT type support by @thebentern in https://github.com/meshtastic/Meshtastic-Android/pull/5434
* feat(flatpak): reconstruct standard maven filenames from local Gradle cache by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5538
* fix: use single-shot low battery notifications by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5550
* feat: align node list context menu to canonical 6-item order by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5548
* feat: enable WAL connection pool for parallel reads by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5372
* feat: node list density switching with compact layout and field toggles by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5444
* feat(ai): upgrade Chirpy on-device AI with proper APIs, download UX, and streaming by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5579
* feat: replace LoRa bandwidth text input with constrained dropdown by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5687
* feat: Save unsent chat message as draft by @Copilot in https://github.com/meshtastic/Meshtastic-Android/pull/5686
### 🖥️ Desktop
* fix(desktop): keep Vico package to prevent bytecode verification errors by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5424
### 🛠️ Fixes
* fix(strings): replace plurals by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4596
* fix: replace fdroid map_style_selection string by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4598
* refactor(test): Introduce MeshTestApplication for robust testing by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4602
* fix: spotless by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4604
* feat(build): Implement flavor-specific barcode scanning and build improvements by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4611
* fix(qr): add channels as key to remember block to fix add-channel rac… by @nreisbeck in https://github.com/meshtastic/Meshtastic-Android/pull/4607
* chore(ble): Add Proguard rules for Nordic BLE library by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4618
* ci(release): Use wildcards for APK paths in release workflow by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4619
* chore(ci): Use wildcard for APK paths in release workflow by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4622
* chore(ci): Refine analytics task filtering and improve release debugging by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4624
* Fix/splits by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4626
* Align FDroid MapView constructor with Google version (Issue #4576) by @ujade in https://github.com/meshtastic/Meshtastic-Android/pull/4630
* refactor(analytics): reduce tracking footprint by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4649
* fix(map): location perms and button visibility, breadcrumb taps by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4651
* fix(strings): Correct capitalization of Ham by @alecperkins in https://github.com/meshtastic/Meshtastic-Android/pull/4620
* ci: Split Google artifact attestations and ensure F-Droid uploads by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4665
* fix: Replace strings.xml with app_name resource by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4666
* Disable generate_release_notes in release workflow by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4668
* fix: ui tweaks by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4696
* refactor: simplify traceroute tracking and unify cooldown button logic by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4699
* feat: Add "Mark all as read" and unread message count indicators by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4720
* fix(widget): ensure local stats widget gets updates by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4722
* refactor(ble): increase default timeout for BLE profiling by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4728
* refactor: enhance handshake stall guard and extend coverage to Stage 2 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4730
* build(ci): optimize release workflow and update Room configuration by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4775
* Disable ProGuard for desktop release and add application icon by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4776
* fix(ble): implement scanning for unbonded devices in common connections ui by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4779
* fix: fix animation stalls and update dependencies for stability by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4784
* build(desktop): include `java.net.http` module in native distribution by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4787
* build: remove PKG from desktop distribution targets by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4788
* build: Update desktop app icons, versioning, and packaging configuration by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4789
* refactor(settings): improve destination node handling in RadioConfigViewModel by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4790
* feat(desktop): add enter-to-send functionality in messaging by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4793
* feat: enhance map navigation and waypoint handling by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4814
* build: fix license generation and analytics build tasks by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4820
* fix: resolve crashes and debug filter issues in Metrics and MapView by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4824
* fix(map, settings): allow null IDs and implement request timeout by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4851
* docs: Unify notification channel management and migrate unit tests by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4867
* fix: Implement reconnection logic and stabilize BLE connection flow by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4870
* fix: Update messaging feature with contact item keys and MQTT limits by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4871
* fix: specify jetbrains in gradle-daemon-jvm.properties by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4872
* fix(settings): remove redundant regex option in DebugViewModel by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4881
* refactor(service): update string formatting for local stats notif by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4885
* refactor(messaging): fix contact key derivation in ContactsViewModel by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4887
* feat: optimistically persist local configs and channels by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4898
* refactor(di): specify disk cache directory for ImageLoader by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4899
* refactor: null safety, update date/time libraries, and migrate tests by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4900
* refactor: remove demoscenario and enhance BLE connection stability by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4914
* refactor(ui): remove labels from navigation suite items by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4924
* build: enable `-Xjvm-default=all` compiler flag by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4929
* fix(ci): update APP_VERSION_NAME output reference in workflows by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4935
* fix(strings): Fix public key description by @Klavionik in https://github.com/meshtastic/Meshtastic-Android/pull/4957
* feat: implement XModem file transfers and enhance BLE connection robustness by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4959
* Refactor navigation to use NodeDetail route and fix radio settings by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4960
* Refactor and unify firmware update logic across platforms by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4966
* fix: improve PKI message routing and resolve database migration racecondition by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4996
* fix: resolve correct node public key in sendSharedContact and favoriteNode by @Copilot in https://github.com/meshtastic/Meshtastic-Android/pull/5005
* fix: resolve bugs across connection, PKI, admin, packet flow, and stability subsystems by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5011
* fix(tak): resolve frequent TAK client disconnections by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5015
* fix(service): resolve MeshService crash from eager notification channel init by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5034
* style: update ic_no_cell and ic_place vector drawables by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5040
* fix(build): prevent DataDog asset transform from stripping fdroid release assets by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5044
* fix(icons): replace outline (FILL=0) pathData with filled (FILL=1) from upstream Material Symbols by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5056
* fix(charts): hoist rememberVicoZoomState above vararg layers to prevent ClassCastException by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5060
* fix(ui): add missing @ParameterName annotations on actual rememberReadTextFromUri declarations by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5072
* fix(settings): hide Status Message config until firmware v2.8.0 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5070
* fix(transport): Kable BLE audit + thread-safety, MQTT, and logging fixes across transport layers by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5071
* fix(build): remove Compose BOM to resolve compileSdk 37 conflict by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5088
* fix(connections): show device name during connecting state by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5085
* fix(build): add explicit compose-multiplatform-animation dependency by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5095
* fix(nav): restore broken traceroute map navigation by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5104
* fix(build): overhaul R8 rules and DRY up build-logic conventions by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5109
* fix(proguard): disable shrinking for Compose animation classes  by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5116
* fix(icons): audit and correct icon migration regressions from #5030 #5040 #5056 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5136
* fix: align BLE connection handshake with firmware protocol expectations by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5141
* fix(app): add R8 keep rules for Compose animation/runtime/ui by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5146
* perf(messaging): batch node + reply lookups in message loading by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5149
* fix(app): disable R8 optimization to fix Compose animation freeze by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5150
* fix(node): don't recreate Vico CartesianChartModelProducer on channel switch by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5160
* refactor: use injected ioDispatcher and ApplicationCoroutineScope by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5167
* fix: redact MeshLog proto secrets and centralize Compose keep-rules by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5166
* fix(ui): stable LazyColumn keys, semantic roles, and content descriptions by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5168
* fix(ui): finish accessibility roles and action labels for clickable surfaces by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5170
* fix(widget): drive updates via debounced state observer by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5185
* fix(transport): improve BLE / TCP / USB reconnect and handshake resilience by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5196
* fix(fdroid): prevent NotImplementedError crash on firmware release fetch by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5197
* fix(compass): stop coarse network fixes from clobbering GPS fixes by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5200
* fix(canned-messages): enable multiline text editing for long message lists by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5203
* fix(settings): restore Import/Export button functionality in #4913 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5204
* refactor: eliminate Accompanist permissions library by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5211
* fix: MQTT proxy connection and probe test failures by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5215
* fix(ble): ensure GATT cleanup runs under NonCancellable on cancellation by @jdogg172 in https://github.com/meshtastic/Meshtastic-Android/pull/5207
* fix(ble): cleanup races discovered while reviewing #5207 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5221
* fix(ui): make footer buttons expand downwards by @zt64 in https://github.com/meshtastic/Meshtastic-Android/pull/5226
* fix(desktop): suppress Vico ColorScale ProGuard warnings by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5232
* fix(desktop): unbreak release crash via correct ProGuard rules by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5236
* fix(crashlytics): resolve beta 2.7.14 crash issues by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5245
* fix: Resolve top Crashlytics issues for 29320633 beta release by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5278
* fix: persist language switching and correctly map locales by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5287
* fix: ensure snackbar respects safe drawing padding over host modifiers by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5290
* fix(ui): align Cancel and Send enabled state by @elagin in https://github.com/meshtastic/Meshtastic-Android/pull/5284
* fix(data): default new-node notifications off for event firmware by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5323
* fix(network): resolve empty MQTT address and enforce TLS on default server by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5333
* fix(mqtt): harden TLS enforcement, add user CA trust, and improve error diagnostics by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5365
* fix: clamp future lastHeard timestamps to current time on ingestion by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5418
* revert: Update retry settings in gradle-wrapper.properties by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5430
* fix: update screenshots by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5435
* fix(database): make withDb retry logic resilient to varying close messages by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5474
* fix(settings): add input validation for BLE PIN, LoRa modem, and ambient lighting by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5477
* fix(nav): remote admin nodenum + Nav3 consolidation and improvements by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5478
* fix(database): update @Relation annotations for Room 3.0.0-alpha05 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5507
* fix: prevent node details hang when device hardware API is unreachable by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5514
* fix(settings): remote admin always showed local node config by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5560
* fix: hide battery indicator when level is 0 (never reported) by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5595
* fix: consistent column width for compact node list items by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5596
* fix(emoji): enable androidResources for core:ui to package emoji-data.json by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5597
* fix(proto): prune TakTalkMessage and TakTalkRoomData from Wire codegen by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5624
* fix(database): stabilize flaky DatabaseManagerWithDbRetryTest by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5635
* fix(ble): stop BLE scan on background and downgrade connection priority by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5644
* fix: remove Android Auto manifest entry causing Play Store rejection by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5662
* fix(takserver): emit *:-1:stcp contact endpoint so directed TAK-Talk/GeoChat routes over the mesh by @thebentern in https://github.com/meshtastic/Meshtastic-Android/pull/5661
* fix(takserver): drop CoT the mesh delivers more than once by @thebentern in https://github.com/meshtastic/Meshtastic-Android/pull/5667
* fix: address top Crashlytics crashes in beta 2.7.14 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5672
* fix(flatpak): source desktop metadata from in-repo packaging dir by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5673
* Rename Desktop application to 'Meshtastic Desktop' by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5677
* fix: address top Crashlytics crashes and non-fatals for build 29320984 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5684
* fix: show loading overlay immediately for remote config sub-screens by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5694
* fix(node): restore view-tree owners on map dispose so node-list popups aren't invisible by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5699
* fix(firmware): surface error state when BLE OTA connection attempts are exhausted by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5700
* fix(map): replace MarkerComposable with Canvas-rendered bitmaps by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5702
* fix(map): remove manual ViewTree lifecycle owner workarounds by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5704
* fix(map): scope cluster-renderer ViewTreeLifecycleOwner to map host view by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5708
* fix(map): initialize Maps SDK before building marker bitmap descriptors by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5709
* fix(map): eliminate cluster-renderer FATAL and harden black-map paths by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5715
* fix(map): revert app-side Maps SDK init to library-idiomatic, fix inline-map crash by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5719
* fix(map): render cluster markers in-scope to kill ClusterRenderer FATAL by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5723
* fix(map): apply kotlinx-serialization compiler plugin to androidApp by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5726
* fix(map): keep compass icon visible while following bearing by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5728
### 📝 Other Changes
* refactor(ui): compose resources, domain layer by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4628
* Add per-message transport method icons for new message format by @Kealper in https://github.com/meshtastic/Meshtastic-Android/pull/4643
* build: apply instrumented test dependencies conditionally by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4698
* docs: summarize KMP migration progress and architectural decisions by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4770
* ci(release): pass app version to desktop build via environment variable by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4774
* ai: Establish conductor documentation and governance framework by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4780
* fix: fix wrong getChannelUrl() call causing loss of "add" flag and un… by @skobkin in https://github.com/meshtastic/Meshtastic-Android/pull/4809
* chore: Enhance CI coverage reporting and add main branch workflow by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4873
* build(desktop): enable ProGuard minification and tree-shaking by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4904
* build: update Compose Multiplatform and migrate lifecycle dependencies by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4932
* chore: standardize resources and update documentation for Navigation 3 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/4961
* feat(settings): add DNS support and fix UDP protocol toggle by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5013
* fix: use payload labels in pr_enforce_labels.yml to avoid rate limiting by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5018
* fix: scope labeler trigger to reduce rate limiting and fix bugfix typo by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5020
* test(prefs): migrate DataStore tests from androidHostTest to commonTest by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5092
* fix(resources): add resourcePrefix to KMP + widget modules, rename prefixed resources by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5111
* fix(charts): apply Vico 3.1.0 best-practice audit fixes by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5138
* refactor(di): adopt @KoinApplication with startKoin<T>() compiler plugin API by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5152
* test: migrate MigrationTest to runTest and add missing repository fakes by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5171
* refactor: consolidate metric formatting through MetricFormatter by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5169
* chore(r8): remove redundant keep rules covered by consumer rules by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5172
* Revert "diag(r8): disable minify for release builds (animation-freeze diagnostic)" by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5176
* Fix node-details remove action to preserve confirmation flow by @Copilot in https://github.com/meshtastic/Meshtastic-Android/pull/5192
* Change default ContrastLevel from STANDARD to MEDIUM by @somenice in https://github.com/meshtastic/Meshtastic-Android/pull/5325
* Extract node list display settings to dedicated screen by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5580
* Upgrade takpacket-sdk to version 0.3.0 by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5621
* repo: Add Meshtastic Desktop icon SVGs by @vidplace7 in https://github.com/meshtastic/Meshtastic-Android/pull/5623
* Enhance TAKTALK support with message and room handling, update SDK to v0.3.2 by @thebentern in https://github.com/meshtastic/Meshtastic-Android/pull/5634
* Revert "feat: replace LoRa bandwidth text input with constrained dropdown" by @jamesarich in https://github.com/meshtastic/Meshtastic-Android/pull/5691

## New Contributors
* @nreisbeck made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/4607
* @ujade made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/4630
* @alecperkins made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/4620
* @skobkin made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/4809
* @VictorioBerra made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/4825
* @theKorzh made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/4877
* @Klavionik made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/4957
* @jdogg172 made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/5207
* @zt64 made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/5226
* @riddlemd made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/5265
* @elagin made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/5284
* @somenice made their first contribution in https://github.com/meshtastic/Meshtastic-Android/pull/5325

<!-- RELEASED_END -->
