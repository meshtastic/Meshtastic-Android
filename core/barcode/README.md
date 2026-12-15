# `:core:barcode`

## Overview
The `:core:barcode` module provides barcode and QR code scanning capabilities using CameraX, with the decoder supplied by each app. It is used for scanning channel sets, shared contacts, connect codes (`meshtastic://meshtastic/connections?address=…`, checked by `connectLinkFrom` in `:feature:connections`), and Wi-Fi credentials.

The shared contract (`BarcodeScanner` interface + `LocalBarcodeScannerProvider`) lives in `core:ui`'s common `src`, keeping this module Android-only.

## Key Components

### 1. `rememberBarcodeScanner`
A Composable function that provides camera permission handling, a full-screen scanner dialog with live preview and reticule overlay, and returns a `BarcodeScanner` instance.

- **Technology:** Uses **CameraX** for camera lifecycle management.
- **Decoders:** Barcode decoding is the only app-specific code. Each decoder module defines `createBarcodeAnalyzer()` in the same package, and each app depends on one of them:
  - `core/barcode-mlkit` (`android-google`): **ML Kit** (`BarcodeScanning` + `InputImage`)
  - `core/barcode-zxing` (`android-foss`): **ZXing** (`MultiFormatReader` + `PlanarYUVLuminanceSource`)
- All shared UI (dialog, reticule, permissions, camera lifecycle) lives in this module.

## Source Layout

```text
core/barcode/
├── src/    BarcodeScannerProvider.kt (shared UI), SingleScanResultGate.kt
└── test/   Unit tests
core/barcode-mlkit/src/   BarcodeAnalyzerFactory.kt (ML Kit decoder)
core/barcode-zxing/
├── src/    BarcodeAnalyzerFactory.kt (ZXing decoder)
└── test/   ZXing decoder tests
```

## Usage

```kotlin
// In a Composable (MainActivity wires it through LocalBarcodeScannerProvider)
val scanner = rememberBarcodeScanner(::createBarcodeAnalyzer) { result ->
    // Handle scanned QR code string (or null on dismiss)
}
scanner.startScan()
```

## Module dependency graph

<!--region graph-->
```mermaid
graph TB
  :core:barcode[barcode]:::android-library
  :core:barcode -.-> :core:resources
  :core:barcode -.-> :core:ui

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
