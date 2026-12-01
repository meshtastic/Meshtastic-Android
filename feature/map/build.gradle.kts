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
    alias(libs.plugins.meshtastic.kmp.feature)
    alias(libs.plugins.meshtastic.kmp.jvm.android)
    alias(libs.plugins.meshtastic.kmp.web)
    alias(libs.plugins.meshtastic.kotlinx.serialization)
}

kotlin {
    // Desktop needs this module: MapScreen and the shared map view models are common code, and
    // :feature:map-maplibre renders them on the JVM target.
    jvm()

    android { withHostTest { isIncludeAndroidResources = true } }

    sourceSets {
        commonMain.dependencies {
            // KML import parses through the same xmlutil the app already resolves for CoT XML.
            implementation(libs.xmlutil.core)
            implementation(projects.core.model)
            implementation(projects.core.navigation)
            // NetworkRepository backs the offline-basemap auto-fallback (see OfflineFallback.kt).
            implementation(projects.core.network)
            implementation(projects.core.repository)
            implementation(libs.meshtastic.protobufs)
            implementation(projects.core.resources)
            implementation(projects.core.ui)
            implementation(projects.core.di)
            // The imported-layer store: Okio for the files it keeps, Ktor for the network layers it fetches.
            implementation(libs.okio)
            implementation(libs.ktor.client.core)
        }

        // The camera mesh view's preview, lens intrinsics and overlaid stills.
        androidMain.dependencies {
            implementation(libs.androidx.camera.camera2)
            implementation(libs.androidx.camera.compose)
            implementation(libs.androidx.camera.core)
            implementation(libs.androidx.camera.effects)
            implementation(libs.androidx.camera.lifecycle)
        }

        meshtasticWeb.wasmJsMain { dependencies { implementation(libs.okio.fakefilesystem) } }

        // PacketRepository returns PagingData, which core:repository takes as implementation. A mock of it needs the
        // type on the test classpath, and on wasmJs nothing else puts it there.
        commonTest.dependencies { implementation(libs.androidx.paging.common) }

        // Compose UI tests live in jvmTest, not commonTest: this module enables Android host tests, and
        // `runComposeUiTest` has no Robolectric host there — the same tests NPE the moment they run under it.
        jvmTest.dependencies {
            implementation(libs.compose.multiplatform.ui.test)
            implementation(compose.desktop.currentOs)
        }
    }
}
