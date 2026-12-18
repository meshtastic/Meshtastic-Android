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
package org.meshtastic.core.konsist

import com.lemonappdev.konsist.api.declaration.KoFileDeclaration
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Production code takes its coroutine scope from an owner (`ApplicationCoroutineScope`, `ServiceScope`, a lifecycle
 * scope or a constructor parameter) rather than calling `CoroutineScope(...)` itself: a self-made scope has no owner to
 * cancel it, no exception handler, and nothing a test can swap in. The allowlist is the current set of sites, one entry
 * per call, keyed `<module>/<source set directory>/<file>`. It is pinned exactly, so a removed site comes off the list
 * too. Test source sets and `core:testing` build scopes on purpose and are not scanned.
 */
class CoroutineScopeConstructionTest {

    private val allowed =
        listOf(
            "apps/android-google/src/AppFunctionStateSync.kt",
            "apps/android-google/src/GoogleMapsPrefs.kt",
            "androidApp/main/MeshUtilApplication.kt",
            "core/data/src/MockRadioTransport.kt",
            "core/data/src/ReplayRadioTransport.kt",
            "core/data/src/SingleFlightRefresher.kt",
            "core/database/src@nonWeb/DatabaseManager.kt",
            "core/datastore/src/CoreDatastoreBindings.kt",
            "core/di/src/CoroutineDispatchers.kt",
            "core/network/src/MQTTRepositoryImpl.kt",
            "core/prefs/src@android/AndroidPrefsStoreFactory.kt",
            "core/prefs/src@jvm/JvmPrefsStoreFactory.kt",
            "core/prefs/src/AnalyticsPrefsImpl.kt",
            "core/prefs/src/AppFunctionsPrefsImpl.kt",
            "core/prefs/src/CustomEmojiPrefsImpl.kt",
            "core/prefs/src/DiscoveryPrefsImpl.kt",
            "core/prefs/src/FilterPrefsImpl.kt",
            "core/prefs/src/HomoglyphPrefsImpl.kt",
            "core/prefs/src/MapConsentPrefsImpl.kt",
            "core/prefs/src/MapPrefsImpl.kt",
            "core/prefs/src/MapTileProviderPrefsImpl.kt",
            "core/prefs/src/MeshBeaconPrefsImpl.kt",
            "core/prefs/src/MeshLogPrefsImpl.kt",
            "core/prefs/src/MeshPrefsImpl.kt",
            "core/prefs/src/NotificationPrefsImpl.kt",
            "core/prefs/src/RadioPrefsImpl.kt",
            "core/prefs/src/TakPrefsImpl.kt",
            "core/prefs/src/UiPrefsImpl.kt",
            "core/service/src@android/BootCompleteHandler.kt",
            "core/service/src@android/ConversationActionService.kt",
            "core/service/src@android/MeshService.kt",
            "core/service/src/CoreServiceBindings.kt",
            "core/service/src/InProcessMessageQueue.kt",
            "core/service/src/MeshServiceOrchestrator.kt",
            "core/service/src/MeshServiceOrchestrator.kt",
            "core/service/src/SharedRadioInterfaceService.kt",
            "core/takserver/src@jvmAndroid/TAKClientConnection.kt",
            "desktopApp/main/DesktopPreferencesDataSource.kt",
            "feature/coverage/src/MapterhornElevation.kt",
            "feature/discovery/src/DiscoveryScanEngine.kt",
            "feature/docs/src/ChirpySessionHolder.kt",
            "feature/map-maplibre/src/OfflineTerrainRepository.kt",
            "feature/map/src/CustomTileProviderRepository.kt",
            "feature/map/src/LayerOpacityStore.kt",
            "feature/map/src/MapLayersManager.kt",
            "feature/widget/main/AndroidAppWidgetUpdater.kt",
            "feature/widget/main/LocalStatsWidgetState.kt",
            "feature/wifi-provision/src/NymeaWifiService.kt",
        )

    /** A call to the `CoroutineScope(context)` factory; `rememberCoroutineScope()` has no word break before it. */
    private val construction = Regex("""\bCoroutineScope\(""")

    private val productionFiles =
        repoFiles().filterNot { it.isTestSource }.filterNot { it.scanPath.startsWith("/core/testing/") }

    private data class Site(val key: String, val location: String)

    private val KoFileDeclaration.allowlistKey: String
        get() = "$moduleDir/$sourceSet/${scanPath.substringAfterLast('/')}"

    private val sites: List<Site> = productionFiles.flatMap { file ->
        file.text.lines().withIndex().mapNotNull { (index, line) ->
            val code = line.trim()
            val isComment = code.startsWith("//") || code.startsWith("*") || code.startsWith("/*")
            if (!isComment && construction.containsMatchIn(code)) {
                Site(file.allowlistKey, "${file.scanPath}:${index + 1}: $code")
            } else {
                null
            }
        }
    }

    @Test
    fun `the scan actually reaches production sources`() {
        val paths = productionFiles.map { it.scanPath }

        assertTrue(paths.isNotEmpty(), emptyScanMessage("production source scan"))
        assertTrue(
            paths.any { it.endsWith("/core/prefs/src/org/meshtastic/core/prefs/ui/UiPrefsImpl.kt") },
            "/expected core/prefs commonMain sources in scope; got ${paths.size} files, e.g. ${paths.take(3)}",
        )
        assertTrue(sites.isNotEmpty(), "found no CoroutineScope( call at all, so the pattern matches nothing")
    }

    @Test
    fun `no production code constructs a CoroutineScope outside the allowlist`() {
        val allowedCounts = allowed.groupingBy { it }.eachCount()
        val offenders =
            sites.groupBy { it.key }.filter { (key, found) -> found.size > (allowedCounts[key] ?: 0) }.values.flatten()

        assertTrue(
            offenders.isEmpty(),
            "Inject ApplicationCoroutineScope or ServiceScope (or take a CoroutineScope parameter) instead of " +
                "constructing a scope in the class. New CoroutineScope( sites:\n" +
                offenders.joinToString("\n") { it.location },
        )
    }

    @Test
    fun `the allowlist still matches real sites`() {
        val foundCounts = sites.groupingBy { it.key }.eachCount()
        val stale =
            allowed.groupingBy { it }.eachCount().filter { (key, count) -> count > (foundCounts[key] ?: 0) }.keys

        assertTrue(
            stale.isEmpty(),
            "These files construct fewer CoroutineScopes than the allowlist says; take the extra entries off so " +
                "this rule keeps verifying something:\n" +
                stale.joinToString("\n"),
        )
    }
}
