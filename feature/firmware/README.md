# `:feature:firmware`

## Firmware Update System

The `:feature:firmware` module provides a unified interface for updating Meshtastic devices across different platforms and connection types.

### Supported Platforms & Methods

`DefaultFirmwareUpdateManager` picks the flow from the active connection and the device architecture: BLE reaches `Esp32OtaUpdateHandler` on ESP32 and `SecureDfuHandler` otherwise, TCP reaches `Esp32OtaUpdateHandler` (ESP32 only), and USB serial reaches `UsbUpdateHandler` (not ESP32). Five flows result:

#### 1. ESP32 Unified OTA (Wi-Fi & BLE)
Used for ESP32 devices (for example Heltec V3, T-Beam S3). This method uses the **Unified OTA Protocol** over TCP (port 3232) or BLE. The BLE transport uses the **Kable** multiplatform library.

**Key Features:**
- **Pre-shared Hash Verification**: The app sends the firmware SHA-256 hash in the `AdminMessage` `ota_request` trigger. The firmware saves it with the OTA config before rebooting into the OTA loader, and the loader verifies the incoming stream against it.
- **Trigger Confirmation**: The firmware answers the trigger with a `ClientNotification` ("Rebooting to BLE OTA" / "Rebooting to WiFi OTA" on success, a "Cannot start OTA: ..." warning on rejection), which the handler waits for before tearing down the mesh connection.
- **Connection Retry**: The handler retries the connection while the device reboots and starts the OTA listener.
- **Automatic MTU Handling & Fragmentation**: The BLE transport detects the negotiated MTU, fragments data chunks into packets that fit, and waits for an acknowledgment per packet.

```mermaid
sequenceDiagram
    participant App as Android App
    participant Radio as Mesh Node (Admin)
    participant OTA as ESP32 OTA Mode

    Note over App: Phase 1: Preparation
    App->>App: Calculate SHA256 Hash

    Note over App, Radio: Phase 2: Trigger Reboot
    App->>Radio: AdminMessage (ota_request = mode + hash)
    Radio-->>App: ClientNotification ("Rebooting to <mode> OTA")
    Radio->>Radio: Save Hash & Reboot into OTA Loader

    Note over App, OTA: Phase 3: Connection & Update
    App->>OTA: Connect (TCP:3232 or BLE)
    App->>OTA: OTA <size> <sha256>
    OTA-->>App: ERASING, then OK
    loop Streaming
        App->>OTA: Stream Data Chunks
        OTA-->>App: ACK (BLE only)
    end
    OTA-->>App: OK (hash verified)
```

#### 2. nRF52 BLE DFU
The standard update method for nRF52-based devices (for example RAK4631). Uses a **pure KMP Nordic DFU implementation** built on Kable, with no dependency on the Nordic DFU library. The Secure DFU stack (`SecureDfuTransport`, `SecureDfuProtocol`, `SecureDfuHandler`) handles DFU ZIP parsing, init packet validation, firmware streaming with CRC verification, and PRN-based flow control. Bootloaders that advertise the Legacy DFU service (`1530`) get `LegacyDfuTransport` / `LegacyDfuProtocol` instead. When the scan sees neither `1530` nor Secure DFU's `FE59`, `SecureDfuHandler` tries Legacy first and falls back to Secure if Legacy fails before the bootloader engages.

```mermaid
sequenceDiagram
    participant App as Android App
    participant Radio as Mesh Node
    participant DFU as nRF DFU Bootloader

    App->>Radio: Trigger DFU Mode
    Radio->>Radio: Reboot into Bootloader
    App->>DFU: Connect via BLE
    App->>DFU: Initialize DFU Transaction
    loop Transfer
        App->>DFU: Stream ZIP Segments
        DFU-->>App: Progress
    end
    DFU->>DFU: Verify, Swap & Reboot
```

Firmware guards the DFU service with MITM in every pairing mode, so a No PIN (Just Works) bond cannot trigger DFU mode. For an nRF52 on BLE whose pairing mode is No PIN, the screen offers Open Bluetooth settings in place of any update (`FirmwareUpdateState.Ready.blePairingNeedsPin`) until the mode changes.

#### 3. USB / UF2 (RP2040, nRF52, STM32)
For devices supporting USB Mass Storage updates. The app triggers the device into its native bootloader mode, then guides the user to save the UF2 firmware file to the mounted drive.

```mermaid
sequenceDiagram
    participant App as Android App
    participant Radio as Mesh Node
    participant USB as USB Mass Storage

    App->>Radio: rebootToDfu()
    Radio->>Radio: Mounts as UF2 bootloader drive
    App->>App: Prompt User to Save UF2
    App->>USB: Write firmware.uf2
    USB->>USB: Auto-Flash & Reboot
```

#### 4. USB Maintenance: Factory Erase & OTAFIX Bootloader Upgrade
An nRF52/RP2040 device can also run a **factory erase** (wipes the internal filesystem, useful for a device stuck in a bad state or carrying stale event-firmware state) or, on boards OTAFIX ships a bootloader for, a **bootloader self-update**. The erase is reached through the update screen's "Erase device during update" opt-in (default off) rather than a standalone action, so a wipe always ends with the selected release installed; over BLE/Wi-Fi the same opt-in instead sends an admin factory reset once the update is verified. Both USB flows are two-pass sequences: the maintenance image (erase or OTAFIX) is written first, after which the device re-enters its bootloader (bare of any application after the SoftDevice erase sketch or an OTAFIX self-update, application intact after a bootloader-driven erase); the release firmware is then written as the second, ordinary UF2 pass.

There are two nRF52 erase paths, chosen from what the mounted volume reports — never by the user:

- **Bootloader-driven erase** (`erase.nrf52Bootloader`, OTAFIX PR #41 onwards). A bootloader that advertises `Factory-Erase: UF2 family 0x4D455348` in `INFO_UF2.TXT` consumes a single 512-byte, board-agnostic UF2 block (`meshtastic_factory_erase.uf2`) as a command: it erases its whole App Data reservation (LittleFS config/keys/bonds plus the firmware's node-DB ring) and leaves MBR, SoftDevice, bootloader *and application* untouched, then detaches ~500 ms later and returns as a UF2 drive in 1–2 s. `bootloaderEraseUf2For()` resolves it only when the advertised family equals the manifest entry's `expectedFamilyId`; its integrity contract is the family ID in the block header (`uf2FamilyId()`, flag `0x2000` + u32 at offset 28) rather than a target address, because its `targetAddr` is 0. **No CDC unblock** follows it — the only port present afterwards is the bootloader's own.
- **SoftDevice-specific erase sketch** (`erase.nrf52`, every earlier bootloader — those silently ignore the block above). This is the path whenever the `Factory-Erase:` line is absent or names another family.

Two runtime facts make the sketch path safety-critical, not just another UF2 write:

- **The nRF52 erase sketch is SoftDevice-version-specific.** Writing the S140 6.1.1 image to a 7.3.0 device (or vice versa) corrupts the SoftDevice with no on-device recovery. `MaintenanceUf2.kt` treats the mounted volume's own `INFO_UF2.TXT` `SoftDevice:` line as authoritative over the bundled hardware-catalog hint — the two must agree, or the app refuses rather than guessing (`EraseImageResolution.Conflict`). The sketch also blocks in `while (!Serial)` until a host asserts DTR, which is what `UsbPassWriter`'s CDC unblock step is for (`MaintenanceUf2.requiresCdcUnblock`).
- **OTAFIX bootloaders are resolved by `Board-ID`, not by build target or USB VID/PID** — both of the latter collide across multiple boards. `otafixUf2ForBoardId()` looks up the exact bootloader image for the `Board-ID:` line the volume reports; the Meshtastic build-target name is only ever used to decide whether to *offer* the action in the UI.

A bootloader upgrade stops at `FirmwareUpdateState.ReviewingBootloader` once the drive is read and before anything is downloaded: `parseUf2BootloaderVersion()` takes the installed version from the `UF2 Bootloader` line and `reviewBootloader()` sets it beside the manifest's `otafixReleaseTag`. An exact match reads as up to date and skips the bootloader write; anything else is only "different", since bench and vendor tags carry no order. The drive is the first point the app knows the installed version on firmware that predates `DeviceMetadata.bootloader_version`; newer firmware reports it while running (see below).

```mermaid
sequenceDiagram
    participant App as Android App
    participant Radio as Mesh Node
    participant USB as USB Mass Storage

    App->>Radio: rebootToDfu()
    Radio->>Radio: Mounts as UF2 bootloader drive
    App->>USB: Read INFO_UF2.TXT (Board-ID, SoftDevice, Factory-Erase)
    App->>App: Resolve erase/OTAFIX image, verify digest + target address / family ID
    App->>USB: Write maintenance image
    USB->>USB: Consume image & re-enter bootloader
    App->>Radio: CDC unblock (SoftDevice erase sketch only)
    App->>App: Prompt User to Save release firmware
    App->>USB: Write firmware.uf2 (pass 2)
    USB->>USB: Auto-Flash & Reboot
```

`FirmwareUpdateViewModel` holds a `RadioOperation.FirmwareMaintenance` lease on `RadioOperationLock` (`:core:common`) for the duration of the sequence. That operation suppresses the transport, so `SharedRadioInterfaceService` closes the radio's link and nothing reopens it to claim the erase firmware's bare CDC port out from under the flow. The lease is released when the sequence's terminal pass completes, fails, or the ViewModel is cleared mid-sequence. OTA and DFU flashes hold `RadioOperation.FirmwareUpdate` instead, which leaves the transport running for post-flash verification.

#### 5. nRF52 bootloader upgrade over BLE
A node that reports its bootloader (`DeviceMetadata.bootloader_version`, decoded by `decodeBootloaderVersion` in `BootloaderStatus.kt` as `major << 16 | minor << 8 | patch`) gets a **Bootloader** row on every transport. `0` or a major past one byte reads as no version, and `0.9.2`, which stock Adafruit and every Meshtastic nRF52 Bootloader before 2.6.0 report alike, reads as `OlderThanFirstNumbered`. `bleBootloaderUpgradeFor` offers the upgrade for an nRF52 node on BLE whose reported bootloader is older than the latest release or not reported at all (firmware that predates the field). The firmware put back is chosen by `bleBootloaderReinstall`: the release the node runs when a channel lists it, else the newest stable that is not older, else the alpha when it is not older; a nightly only when it is the running build, and the confirmation names the version. `FirmwareImageObtainer` downloads and verifies both packages first. In DFU mode `SecureDfuHandler` writes the bootloader over Legacy DFU only (a bootloader that speaks Secure DFU is reset with nothing written), and only after the bootloader's DIS reports the board and SoftDevice the package was built for. `STOCK_BOOTLOADER_MODELS` lets a package also take the stock bootloader its board ships with (a WisMesh Tag comes with the RAK4631 bootloader, a SenseCAP Solar Node P1 with the XIAO nRF52840 one). A bootloader that already runs the package's own build at its version or newer is reset with nothing written and reported as not needed. It then waits out the swap and reinstalls the firmware as step 2 of 2. A bootloader that afterwards reports another build or version, or no version, is reported as not upgraded once the reinstalled firmware is verified.

Whatever stops the run, the radio is sent back to its firmware when it can be: a cancel before any bootloader session connects sends the RESET itself, a refusal sends it from the session's cleanup, and a refusal whose RESET write failed keeps the recovery record. Until that run lets go of the radio, the update screen, including one reopened after Stop, shows Stopping and offers nothing. A failure after a transfer began says the device may have no firmware until an update finishes.

### Key Classes

- `BootloaderStatus.kt`: Decodes the reported bootloader version and compares it with the manifest's latest release.


- `FirmwareUpdateManager.kt` / `DefaultFirmwareUpdateManager.kt`: Top-level orchestrator that routes an update to a handler by connection type and architecture.
- `FirmwareUpdateViewModel.kt`: UI state management (MVI pattern) for the firmware update screen.
- `FirmwareRetriever.kt`: Handles downloading and extracting firmware assets (ZIP/BIN/UF2) with manifest-based ESP32 resolution. An ESP32 image that fails its `.mt.json` size or md5 check is deleted and the retrieval fails with no fallback; the filename fallbacks apply only when no manifest, no `app0` entry, or no downloadable image exists. Bootloader images resolve only against `https://github.com/meshtastic/nRF52_Bootloader/releases/download/<tag>` (`isBootloaderReleaseBase`), and any single download stops and is deleted past `MAX_FIRMWARE_ZIP_BYTES`.
- `Esp32OtaUpdateHandler.kt`: Orchestrates the Unified OTA flow for ESP32 devices.
- `WifiOtaTransport.kt`: Implements the TCP transport logic for ESP32 OTA.
- `BleOtaTransport.kt`: Implements the BLE transport logic for ESP32 OTA using Kable.
- `UnifiedOtaProtocol.kt`: Shared OTA protocol framing (handshake, streaming, acknowledgment).
- `SecureDfuHandler.kt`: Orchestrates the nRF52 Secure DFU flow (bootloader entry, DFU ZIP parsing, firmware transfer).
- `SecureDfuProtocol.kt`: Low-level Nordic Secure DFU protocol operations (init packet, data transfer, CRC verification).
- `SecureDfuTransport.kt`: BLE transport layer for Secure DFU using Kable (control/data point characteristics, PRN flow control).
- `LegacyDfuProtocol.kt` / `LegacyDfuTransport.kt`: Nordic Legacy DFU for bootloaders that advertise the `1530` service.
- `DfuZipParser.kt`: Parses Nordic DFU ZIP archives (manifest, init packet, firmware binary).
- `WifiOtaDiscovery.kt`: Listens for the OTA loader's UDP discovery broadcast to learn the device's post-reboot IP, which DHCP may have changed.
- `UsbUpdateHandler.kt`: Handles USB/UF2 firmware updates across platforms.
- `MaintenanceUf2.kt`: Pinned erase/OTAFIX image resolution, `INFO_UF2.TXT` parsing (bootloader version, Board-ID, SoftDevice, Factory-Erase family), the drive-vs-catalog SoftDevice resolution used to pick a safe erase sketch, and the bootloader-driven erase resolver that pre-empts it.
- `Uf2Header.kt`: UF2 block-header readers (first target address, family ID) that `FirmwareRetriever` checks a downloaded maintenance image against before it can be written.
- `UsbMaintenance.kt`: Pure gating (`usbMaintenanceGate`) and volume-inspection/image-choice types for the factory-erase and bootloader-upgrade actions.
- `UsbUpdateSupport.kt`: Sequences a maintenance pass (download → reboot to DFU → vet volume → write → confirm landed) and drives the two-pass state machine.
- `game/`: Chirpy Hop, the mini-game offered while an update runs (`ChirpyHopScreen`, `ChirpyHopEngine`, `ChirpyHopViewModel`).

## Testing

`./gradlew :feature:firmware:allTests` runs `commonTest` on JVM and as Android host tests, plus the JVM-only file-handler, ZIP-extraction and USB-pass tests in `jvmTest`.

## Dependency Graph

<!--region graph-->
```mermaid
graph TB
  :feature:firmware[firmware]:::kmp-feature
  :feature:firmware -.-> :core:ble
  :feature:firmware -.-> :core:common
  :feature:firmware -.-> :core:datastore
  :feature:firmware -.-> :core:di
  :feature:firmware -.-> :core:model
  :feature:firmware -.-> :core:navigation
  :feature:firmware -.-> :core:network
  :feature:firmware -.-> :core:repository
  :feature:firmware -.-> :core:resources
  :feature:firmware -.-> :core:ui
  :feature:firmware -.-> :core:testing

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
