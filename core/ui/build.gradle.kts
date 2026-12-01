/*
 * Copyright (c) 2026 Meshtastic LLC
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

plugins {
    alias(libs.plugins.meshtastic.kmp.library)
    alias(libs.plugins.meshtastic.kmp.web)
    alias(libs.plugins.meshtastic.kmp.library.compose)
    alias(libs.plugins.meshtastic.kotlinx.serialization)
    alias(libs.plugins.meshtastic.kmp.jvm.android)
    alias(libs.plugins.meshtastic.metro)
}

kotlin {
    // No withHostTest: commonTest holds Compose UI tests, which NPE on the host-test stubs' null Build.FINGERPRINT.

    // Required for CMP files/ resources (emoji-data.json) to be packaged as Android assets.
    // Without this, Res.readBytes() throws MissingResourceException at runtime.
    android { androidResources.enable = true }

    sourceSets {
        commonMain.dependencies {
            // The label print sheet drives a Niimbot printer through core:ble.
            implementation(projects.core.ble)
            implementation(projects.core.common)
            implementation(projects.core.model)
            implementation(projects.core.navigation)
            implementation(libs.meshtastic.protobufs)
            implementation(projects.core.repository)
            implementation(projects.core.resources)

            implementation(libs.compose.multiplatform.animation)
            implementation(libs.compose.multiplatform.material3)
            implementation(libs.compose.multiplatform.ui)
            implementation(libs.compose.multiplatform.foundation)
            api(libs.compose.multiplatform.ui.tooling.preview)

            implementation(libs.coil)
            implementation(libs.jetbrains.markdown)
            implementation(libs.kermit)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.metrox.viewmodel.compose)
            implementation(libs.qrcode.kotlin)
            implementation(libs.jetbrains.compose.material3.adaptive)
            implementation(libs.jetbrains.compose.material3.adaptive.layout)
            implementation(libs.jetbrains.compose.material3.adaptive.navigation)
            implementation(libs.jetbrains.compose.material3.adaptive.navigation.suite)
            api(libs.jetbrains.navigation3.ui)
            // Pinned past navigation3-ui's transitive 1.1.1 — the JetBrains mirror never
            // published 1.1.6's SaveableStateHolder fix. Consumers import
            // androidx.navigation3.runtime.* (NavKey, NavBackStack) directly from commonMain.
            api(libs.androidx.navigation3.runtime)
            // navigation3-ui's own POM marks this runtime-scope, so it never reaches any
            // compile classpath transitively — declare it directly. Consumers (e.g.
            // feature:docs) import androidx.navigationevent.compose.* directly.
            api(libs.jetbrains.navigationevent.compose)
            implementation(libs.jetbrains.compose.material3.adaptive.navigation3)
            implementation(libs.jetbrains.lifecycle.viewmodel.navigation3)
            implementation(libs.jetbrains.lifecycle.viewmodel.compose)
            implementation(libs.jetbrains.lifecycle.runtime.compose)
        }

        androidMain.dependencies { implementation(libs.androidx.activity.compose) }

        meshtasticWeb.wasmJsMain {
            dependencies {
                implementation(libs.kotlinx.browser)
                // QR decoding where the browser has no BarcodeDetector for QR codes. Apache-2.0, no dependencies.
                implementation(npm("jsqr", libs.versions.jsqr.get()))
            }
        }

        commonTest.dependencies {
            implementation(projects.core.testing)
            implementation(libs.compose.multiplatform.ui.test)
        }

        jvmTest.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.junit)
        }
    }
}

// These fail in headless Chrome. Some compute their expected text with the blocking getString(), which has no wasmJs
// implementation; the others find no displayed node or cannot inject input. ScannedQrCodeDialogUiTest asserts on
// rendered string resources, which Karma does not serve (404 on composeResources/.../strings.commonMain.cvr), and
// ScannedQrCodeViewModelTest asserts on a snackbar built from them.
meshtasticWeb.browserTestExclusions.addAll(
    "*DropDownPreferenceUiTest.*",
    "*ImportFabUiTest.*",
    "*IndoorAirQualityLabelTest.*",
    "*LoraSignalIndicatorUiTest.*",
    "*NodeItemDistanceUnitsTest.*",
    "*NodeItemUnheardMarkerTest.*",
    "*PositionPrecisionPreferenceUiTest.*",
    "*ScannedQrCodeDialogUiTest.*",
    "*ScannedQrCodeViewModelTest.*",
    "*SignalInfoUiTest.*",
)
