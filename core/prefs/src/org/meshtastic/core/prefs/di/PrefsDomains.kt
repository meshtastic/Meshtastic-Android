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
package org.meshtastic.core.prefs.di

import org.meshtastic.core.prefs.store.PrefsStore

/**
 * The storage names of one preference domain. Each is an on-disk identity: changing one orphans the user's saved
 * preferences on that platform.
 *
 * @property desktop the desktop DataStore file stem, `<desktop>.preferences_pb` under the data directory.
 * @property androidFile the Android DataStore file name.
 * @property androidLegacy the Android SharedPreferences file the domain migrates from on first access.
 * @property web the browser `localStorage` namespace.
 */
class PrefsNames(val desktop: String, val androidFile: String, val androidLegacy: String, val web: String)

/** One preference domain: where each platform keeps it and how its [PrefsStore] is presented as the domain's type. */
class PrefsDomain<T : PrefsStore>(val names: PrefsNames, val adapt: (PrefsStore) -> T)

/** Every preference domain, so adding one is a line here, its type in `PrefsDataStores.kt` and a provider. */
object PrefsDomains {
    val Analytics =
        PrefsDomain(PrefsNames("analytics", "analytics_ds", "analytics-prefs", "analytics_ds")) {
            it.asAnalyticsDataStore()
        }
    val HomoglyphEncoding =
        PrefsDomain(
            PrefsNames(
                "homoglyph_encoding",
                "homoglyph_encoding_ds",
                "homoglyph-encoding-prefs",
                "homoglyph_encoding_ds",
            ),
        ) {
            it.asHomoglyphEncodingDataStore()
        }
    val App = PrefsDomain(PrefsNames("app", "app_ds", "prefs", "app_ds")) { it.asAppDataStore() }
    val CustomEmoji =
        PrefsDomain(PrefsNames("custom_emoji", "custom_emoji_ds", "org.geeksville.emoji.prefs", "custom_emoji_ds")) {
            it.asCustomEmojiDataStore()
        }
    val Map = PrefsDomain(PrefsNames("map", "map_ds", "map_prefs", "map_ds")) { it.asMapDataStore() }
    val MapConsent =
        PrefsDomain(PrefsNames("map_consent", "map_consent_ds", "map_consent_preferences", "map_consent_ds")) {
            it.asMapConsentDataStore()
        }
    val MapTileProvider =
        PrefsDomain(
            PrefsNames("map_tile_provider", "map_tile_provider_ds", "map_tile_provider_prefs", "map_tile_provider_ds"),
        ) {
            it.asMapTileProviderDataStore()
        }
    val Mesh = PrefsDomain(PrefsNames("mesh", "mesh_ds", "mesh-prefs", "mesh_ds")) { it.asMeshDataStore() }
    val Radio = PrefsDomain(PrefsNames("radio", "radio_ds", "radio-prefs", "radio_ds")) { it.asRadioDataStore() }
    val Ui = PrefsDomain(PrefsNames("ui", "ui_ds", "ui-prefs", "ui_ds")) { it.asUiDataStore() }
    val MeshLog =
        PrefsDomain(PrefsNames("meshlog", "meshlog_ds", "meshlog-prefs", "meshlog_ds")) { it.asMeshLogDataStore() }
    val Filter = PrefsDomain(PrefsNames("filter", "filter_ds", "filter-prefs", "filter_ds")) { it.asFilterDataStore() }
}

/** Opens the platform's [PrefsStore] for a domain's [PrefsNames]; each platform binds its own. */
interface PrefsStoreFactory {
    fun create(names: PrefsNames): PrefsStore
}

/** The [domain]'s typed store, opened on this platform. */
fun <T : PrefsStore> PrefsStoreFactory.open(domain: PrefsDomain<T>): T = domain.adapt(create(domain.names))
