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
package org.meshtastic.core.repository

import kotlinx.coroutines.flow.StateFlow
import org.meshtastic.core.model.DeviceAddress
import org.meshtastic.core.model.DeviceType
import org.meshtastic.core.model.InterfaceId

/** Reactive interface for analytics-related preferences. */
interface AnalyticsPrefs {
    val analyticsAllowed: StateFlow<Boolean>

    /** Flips the stored value, not [analyticsAllowed]'s snapshot, which lags a pending write. */
    fun toggleAnalyticsAllowed()

    val installId: StateFlow<String>
}

/** Reactive interface for homoglyph encoding preferences. */
interface HomoglyphPrefs {
    val homoglyphEncodingEnabled: StateFlow<Boolean>

    /** Flips the stored value, not [homoglyphEncodingEnabled]'s snapshot, which lags a pending write. */
    fun toggleHomoglyphEncodingEnabled()
}

/** Reactive interface for message filtering preferences. */
interface FilterPrefs {
    val filterEnabled: StateFlow<Boolean>

    fun setFilterEnabled(enabled: Boolean)

    val filterWords: StateFlow<Set<String>>

    fun setFilterWords(words: Set<String>)
}

/** Persisted policy used by background mesh-log cleanup. */
data class MeshLogCleanupPolicy(
    val loggingEnabled: Boolean,
    val retentionDays: Int,
    /** Not every radio's log is cleared yet of what was received up to this time, in epoch millis. */
    val unfinishedClearUpTo: Long? = null,
)

/** Reactive interface for mesh log preferences. */
interface MeshLogPrefs {
    val retentionDays: StateFlow<Int>

    fun setRetentionDays(days: Int)

    val loggingEnabled: StateFlow<Boolean>

    /** Turning logging off also does what [requestClear] does, in the same write. */
    fun setLoggingEnabled(enabled: Boolean)

    /**
     * Stores that every radio's log is to be cleared of what was received up to now, and returns once that is written.
     */
    suspend fun requestClear()

    /** Every radio's log is cleared up to [upTo]. A clear requested after that one stays unfinished. */
    suspend fun setClearFinished(upTo: Long)

    /** The cleanup settings from one persisted snapshot; suspends until the store's initial load completes. */
    suspend fun awaitCleanupPolicy(): MeshLogCleanupPolicy

    companion object {
        const val DEFAULT_RETENTION_DAYS = 30

        /** The lowest selectable setting is the one-hour sentinel, not a day count. */
        const val MIN_RETENTION_DAYS = MeshLogRetention.ONE_HOUR
        const val MAX_RETENTION_DAYS = 365
    }
}

/** Reactive interface for emoji preferences. */
interface CustomEmojiPrefs {
    val customEmojiFrequency: StateFlow<String?>
    val preferredSkinToneIndex: StateFlow<Int>

    fun setCustomEmojiFrequency(frequency: String?)

    fun setPreferredSkinToneIndex(index: Int)
}

/** Reactive interface for general UI preferences. */
@Suppress("TooManyFunctions")
interface UiPrefs {
    val appIntroCompleted: StateFlow<Boolean>

    fun setAppIntroCompleted(completed: Boolean)

    /** Node numbers of the radios the radio setup has already opened for on its own. */
    val radioSetupOfferedNodes: StateFlow<Set<Int>>

    fun markRadioSetupOffered(nodeNum: Int)

    val theme: StateFlow<Int>

    fun setTheme(value: Int)

    /** The in-app units choice as a [org.meshtastic.core.common.util.UnitsOverride] value; 0 follows the OS locale. */
    val unitsOverride: StateFlow<Int>

    fun setUnitsOverride(value: Int)

    val locale: StateFlow<String>

    fun setLocale(languageTag: String)

    val nodeSort: StateFlow<Int>

    fun setNodeSort(value: Int)

    /**
     * Every node-list filter, as one value.
     *
     * One flow rather than one per toggle: the store already holds them together, and splitting them apart only to
     * recombine them downstream costs a `combine` argument per filter — a cap the typed overloads hit at five.
     */
    val nodeFilters: StateFlow<NodeFilterPrefs>

    /** Applies [transform] to the stored filters. Read-modify-write happens inside the store's own transaction. */
    fun updateNodeFilters(transform: (NodeFilterPrefs) -> NodeFilterPrefs)

    val hasShownNotPairedWarning: StateFlow<Boolean>

    fun setHasShownNotPairedWarning(shown: Boolean)

    val showQuickChat: StateFlow<Boolean>

    /** Flips the stored value, not [showQuickChat]'s snapshot, which lags a pending write. */
    fun toggleShowQuickChat()

    /**
     * Metrics chart series the user turned on or off, by chart key then series id. A series with no entry shows its
     * chart's default, so only choices are stored, never defaults.
     */
    val chartSeriesChoices: StateFlow<Map<String, Map<String, Boolean>>>

    fun setChartSeriesChoice(chart: String, series: String, shown: Boolean)

    /** Whether conversation message headers and actions always show both the date and time. */
    val showFullMessageTimestamps: StateFlow<Boolean>

    fun setShowFullMessageTimestamps(show: Boolean)

    /** The image editor's last tool, color and width, in the editor's own encoding; empty before the first. */
    val imageBrush: StateFlow<String>

    fun setImageBrush(brush: String)

    /**
     * Whether to apply an event edition's ambient theme (accent wash + custom typeface) app-wide (opt-out; default on).
     */
    val eventThemeEnabled: StateFlow<Boolean>

    fun setEventThemeEnabled(enabled: Boolean)

    /** Whether BLE scanning should auto-start when the Connections screen is opened. */
    val bleAutoScan: StateFlow<Boolean>

    fun setBleAutoScan(enabled: Boolean)

    /** Whether NSD network scanning should auto-start when the Connections screen is opened. */
    val networkAutoScan: StateFlow<Boolean>

    fun setNetworkAutoScan(enabled: Boolean)

    /** User-selected Connections transport pane, or null when the screen should derive a default. */
    val selectedConnectionTransport: StateFlow<DeviceType?>

    fun setSelectedConnectionTransport(type: DeviceType)

    /** Keys for firmware-update notifications already scheduled on this device. */
    val firmwareUpdateNotificationKeys: StateFlow<Set<String>>

    /** Records a notification key after the platform notification has been scheduled successfully. */
    fun recordFirmwareUpdateNotificationKey(key: String)

    /** Node nums the user chose to keep from the node list's unheard banner, so it stops offering them. */
    val keptUnheardNodes: StateFlow<Set<Int>>

    fun keepUnheardNodes(nodeNums: Set<Int>)

    /** Drops [nodeNums] from [keptUnheardNodes], so the banner offers them again if they go unheard later. */
    fun forgetKeptUnheardNodes(nodeNums: Set<Int>)

    fun shouldProvideNodeLocation(nodeNum: Int): StateFlow<Boolean>

    fun setShouldProvideNodeLocation(nodeNum: Int, provide: Boolean)

    // Node list layout preferences

    /** Active density mode stored as the enum name (e.g. "COMPLETE", "COMPACT"). */
    val nodeListDensity: StateFlow<String>

    fun setNodeListDensity(value: String)

    val shouldShowPower: StateFlow<Boolean>

    fun setShouldShowPower(value: Boolean)

    val shouldShowLastHeard: StateFlow<Boolean>

    fun setShouldShowLastHeard(value: Boolean)

    val lastHeardIsRelative: StateFlow<Boolean>

    fun setLastHeardIsRelative(value: Boolean)

    val shouldShowLocation: StateFlow<Boolean>

    fun setShouldShowLocation(value: Boolean)

    val shouldShowHops: StateFlow<Boolean>

    fun setShouldShowHops(value: Boolean)

    val shouldShowSignal: StateFlow<Boolean>

    fun setShouldShowSignal(value: Boolean)

    val shouldShowChannel: StateFlow<Boolean>

    fun setShouldShowChannel(value: Boolean)

    val shouldShowRole: StateFlow<Boolean>

    fun setShouldShowRole(value: Boolean)

    val shouldShowTelemetry: StateFlow<Boolean>

    fun setShouldShowTelemetry(value: Boolean)

    /** Highest Chirpy Hop score reached on this device. */
    val chirpyHopBestScore: StateFlow<Int>

    /** Stores [score] if it beats [chirpyHopBestScore]; lower scores are ignored. */
    fun recordChirpyHopScore(score: Int)
}

/** Reactive interface for notification preferences. */
interface NotificationPrefs {
    val messagesEnabled: StateFlow<Boolean>

    fun setMessagesEnabled(enabled: Boolean)

    val nodeEventsEnabled: StateFlow<Boolean>

    fun setNodeEventsEnabled(enabled: Boolean)

    val nodeEventsAutoDisabledForEvent: StateFlow<Boolean>

    /**
     * Applies the node-event notification default for the connected firmware, as a single atomic update.
     *
     * The decision reads both [nodeEventsEnabled] and [nodeEventsAutoDisabledForEvent] and conditionally writes both,
     * so it cannot be expressed as separate reads and setter calls: the setters are asynchronous and the StateFlows lag
     * them, so a caller doing it by hand can read stale values or clobber a concurrent user toggle.
     *
     * On event firmware, node events are disabled and the restore is claimed — but only if they were actually on, so a
     * user who had already turned them off is not re-enabled later. On vanilla firmware, a previously claimed restore
     * is honored and released.
     */
    fun applyEventFirmwareNodeEventDefault(isEventFirmware: Boolean)

    fun setNodeEventsAutoDisabledForEvent(disabled: Boolean)

    val lowBatteryEnabled: StateFlow<Boolean>

    fun setLowBatteryEnabled(enabled: Boolean)

    /** Desktop opt-in for emoji reaction notifications; Android uses the system channel setting instead. */
    val reactionsEnabled: StateFlow<Boolean>

    fun setReactionsEnabled(enabled: Boolean)

    /** The persisted [reactionsEnabled] value; unlike the StateFlow it never reports the pre-load default. */
    suspend fun loadReactionsEnabled(): Boolean

    /** Desktop opt-in for new waypoint notifications; Android uses the system channel setting instead. */
    val newWaypointsEnabled: StateFlow<Boolean>

    fun setNewWaypointsEnabled(enabled: Boolean)

    /** The persisted [newWaypointsEnabled] value; unlike the StateFlow it never reports the pre-load default. */
    suspend fun loadNewWaypointsEnabled(): Boolean

    /**
     * Waypoint ids of foreign (not locally-created) geofences the user has opted in to receiving crossing alerts for.
     * Geofences are mesh-broadcast, so by default only the creator is alerted; this is the per-geofence opt-in.
     */
    val geofenceAlertOptIns: StateFlow<Set<Int>>

    fun setGeofenceAlertOptIn(waypointId: Int, enabled: Boolean)
}

/** Reactive interface for general map preferences. */
@Suppress("TooManyFunctions")
interface MapPrefs {
    val mapStyle: StateFlow<Int>

    fun setMapStyle(style: Int)

    /**
     * Persisted [mapStyle]; suspends for the first disk load to avoid a cold-start default.
     *
     * [mapStyle] is shared eagerly and starts at `0` before the first disk read completes, same as [hiddenLayerUrls]'s
     * empty-set default. A caller that renders a basemap from the eager value before this resolves can render the wrong
     * one and then swap moments later — which, for a MapLibre style, means tearing down and rebuilding the whole style
     * subcomposition out from under sources still attaching to it.
     */
    suspend fun awaitMapStyle(): Int

    /**
     * Every map filter, as one value — the same shape, and for the same reason, as [UiPrefs.nodeFilters]. The map keeps
     * its own copy of the node-list vocabulary: filtering the map to routers is not a statement about the contact list.
     */
    val mapFilters: StateFlow<MapFilterPrefs>

    /** Applies [transform] to the stored filters. Read-modify-write happens inside the store's own transaction. */
    fun updateMapFilters(transform: (MapFilterPrefs) -> MapFilterPrefs)

    /** URIs of imported map layers the user has toggled off; a layer is visible unless its URI is in this set. */
    val hiddenLayerUrls: StateFlow<Set<String>>

    /** Atomically mutate [hiddenLayerUrls]; [transform] runs against the persisted value, avoiding lost updates. */
    fun updateHiddenLayerUrls(transform: (Set<String>) -> Set<String>)

    /** Persisted [hiddenLayerUrls]; suspends for the first disk load to avoid a cold-start empty default. */
    suspend fun awaitHiddenLayerUrls(): Set<String>

    /**
     * Per-layer opacity, each entry encoded as `key|:|opacity`. A layer absent from the set is fully opaque.
     *
     * One set spans both kinds of layer: a built-in overlay keyed by its catalogue id, an imported one by its URI — the
     * same key [hiddenLayerUrls] uses, and for the same reason (a file-backed layer's id is regenerated on load).
     */
    val layerOpacity: StateFlow<Set<String>>

    /** Atomically mutate [layerOpacity]; [transform] runs against the persisted value, avoiding lost updates. */
    fun updateLayerOpacity(transform: (Set<String>) -> Set<String>)

    /** Persisted network (URL-backed) map layers, each encoded as `id|:|name|:|uri`. */
    val networkMapLayers: StateFlow<Set<String>>

    /** Atomically mutate [networkMapLayers]; [transform] runs against the persisted value, avoiding lost updates. */
    fun updateNetworkMapLayers(transform: (Set<String>) -> Set<String>)

    /** Persisted [networkMapLayers]; suspends for the first disk load to avoid a cold-start empty default. */
    suspend fun awaitNetworkMapLayers(): Set<String>

    /** Persist the FOSS map camera as one atomic preference update. */
    fun setCameraPosition(position: MapCameraPosition)

    /** Load the complete persisted camera, or null before the map has ever been positioned. */
    suspend fun awaitCameraPosition(): MapCameraPosition?

    /** True once the user has dismissed the mesh view's first-run coaching. */
    val meshHudCoachSeen: StateFlow<Boolean>

    fun setMeshHudCoachSeen(seen: Boolean)

    /** Whether the app keeps terrain for the 3D map's area on the device without asking. On until turned off. */
    val terrainAutoDownload: StateFlow<Boolean>

    fun setTerrainAutoDownload(enabled: Boolean)
}

data class MapCameraPosition(val latitude: Double, val longitude: Double, val zoom: Double)

/**
 * A spatial anchor the app persisted on an XR headset.
 *
 * @param uuid the id the system gave the anchor when it was persisted
 * @param savedAtMillis when the anchor was placed or last restored, in epoch milliseconds
 * @param failedLoads session starts in a row where the anchor did not come back
 * @param northYawDegrees the turn from the anchor's forward to true north, null until calibrated
 */
data class SpatialAnchorRecord(
    val uuid: String,
    val savedAtMillis: Long,
    val failedLoads: Int = 0,
    val northYawDegrees: Float? = null,
)

/** Where the XR terrain table was anchored to a real table, kept between sessions. */
interface SpatialAnchorPrefs {
    /** The table's anchor, or null when it has none; suspends for the first disk load. */
    suspend fun awaitTableAnchor(): SpatialAnchorRecord?

    /** Stores [record] in place of the table's anchor as one update; null forgets it. */
    fun setTableAnchor(record: SpatialAnchorRecord?)
}

/**
 * How the XR terrain table drapes Site Planner coverage, kept between sessions as the stored keys of the map's coverage
 * mode and opacity. A key is null until its choice is first made.
 */
interface SpatialCoveragePrefs {
    val mode: StateFlow<String?>

    val opacity: StateFlow<String?>

    fun setMode(key: String)

    fun setOpacity(key: String)
}

/** Reactive interface for map consent. */
interface MapConsentPrefs {
    fun shouldReportLocation(nodeNum: Int?): StateFlow<Boolean>

    fun setShouldReportLocation(nodeNum: Int?, report: Boolean)
}

/** Reactive interface for map tile provider settings. */
interface MapTileProviderPrefs {
    val customTileProviders: StateFlow<String?>
    val selectedCustomTileProviderId: StateFlow<String?>

    suspend fun awaitCustomTileProviders(): String?

    suspend fun awaitSelectedCustomTileProviderId(): String?

    suspend fun setCustomTileProviders(providers: String?)

    suspend fun setSelectedCustomTileProviderId(providerId: String?)
}

/** Reactive interface for radio settings. */
interface RadioPrefs {
    val devAddr: StateFlow<String?>

    /** The saved address once the store has loaded; [devAddr] reads null until then. */
    suspend fun awaitDevAddr(): String?

    /** The persisted user-visible name of the connected device (e.g. "Meshtastic_1234"). */
    val devName: StateFlow<String?>

    fun setDevAddr(address: String?)

    fun setDevName(name: String?)
}

/** The saved selection, parsed; `null` when nothing is selected. */
val RadioPrefs.selectedDevice: DeviceAddress?
    get() = DeviceAddress.parse(devAddr.value)

fun RadioPrefs.isBle() = selectedDevice?.interfaceId == InterfaceId.BLUETOOTH

fun RadioPrefs.isSerial() = selectedDevice?.interfaceId == InterfaceId.SERIAL

fun RadioPrefs.isMock() = selectedDevice?.interfaceId == InterfaceId.MOCK

fun RadioPrefs.isTcp() = selectedDevice?.interfaceId == InterfaceId.TCP

/** Reactive interface for mesh connection settings. */
interface MeshPrefs {
    val deviceAddress: StateFlow<String?>

    fun setDeviceAddress(address: String?)

    /** Persisted selected-device address; suspends for the first disk load instead of returning the flow's default. */
    suspend fun awaitDeviceAddress(): String?

    fun getStoreForwardLastRequest(address: String?): StateFlow<Int>

    fun setStoreForwardLastRequest(address: String?, timestamp: Int)
}

/** Reactive interface for TAK server settings. */
interface TakPrefs {
    val isTakServerEnabled: StateFlow<Boolean>

    fun setTakServerEnabled(enabled: Boolean)

    /**
     * Whether mesh nodes are synthesized into CoT contacts for connected TAK clients. Opt-in and default off; only
     * takes effect while [isTakServerEnabled] is also true.
     */
    val isMeshToCotEnabled: StateFlow<Boolean>

    fun setMeshToCotEnabled(enabled: Boolean)

    /**
     * Meshtastic channel index used for outbound TAK traffic (TAK client -> mesh). Parity with iOS's `takServerChannel`
     * setting and the legacy ATAK plugin's channel option. Defaults to 0 (the primary channel).
     */
    val takServerChannel: StateFlow<Int>

    fun setTakServerChannel(index: Int)
}

/** One App Functions switch: the master toggle or a single function's. */
enum class AppFunctionsSetting {
    MASTER,
    SEND_MESSAGE,
    GET_MESH_STATUS,
    GET_NODE_LIST,
    GET_CHANNEL_INFO,
    GET_DEVICE_STATUS,
    GET_NODE_DETAILS,
    GET_MESH_METRICS,
    GET_RECENT_MESSAGES,
    GET_UNREAD_SUMMARY,
}

/** Reactive interface for App Functions (system AI integration) preferences. */
interface AppFunctionsPrefs {
    val masterEnabled: StateFlow<Boolean>
    val sendMessageEnabled: StateFlow<Boolean>
    val getMeshStatusEnabled: StateFlow<Boolean>
    val getNodeListEnabled: StateFlow<Boolean>
    val getChannelInfoEnabled: StateFlow<Boolean>
    val getDeviceStatusEnabled: StateFlow<Boolean>
    val getNodeDetailsEnabled: StateFlow<Boolean>
    val getMeshMetricsEnabled: StateFlow<Boolean>
    val getRecentMessagesEnabled: StateFlow<Boolean>
    val getUnreadSummaryEnabled: StateFlow<Boolean>

    /** Flips [setting]'s stored value, not its flow's snapshot, which lags a pending write. */
    fun toggle(setting: AppFunctionsSetting)
}

/** Consolidated interface for all application preferences. */
interface AppPreferences {
    val analytics: AnalyticsPrefs
    val appFunctions: AppFunctionsPrefs
    val homoglyph: HomoglyphPrefs
    val filter: FilterPrefs
    val meshLog: MeshLogPrefs
    val emoji: CustomEmojiPrefs
    val ui: UiPrefs
    val map: MapPrefs
    val mapConsent: MapConsentPrefs
    val mapTileProvider: MapTileProviderPrefs
    val radio: RadioPrefs
    val mesh: MeshPrefs
    val tak: TakPrefs
    val discovery: DiscoveryPrefs
}

/** Reactive interface for Local Mesh Discovery scan preferences. */
interface DiscoveryPrefs {
    val dwellMinutes: StateFlow<Int>

    fun setDwellMinutes(minutes: Int)

    val selectedPresets: StateFlow<Set<String>>

    fun setSelectedPresets(presets: Set<String>)

    val aiEnabled: StateFlow<Boolean>

    fun setAiEnabled(enabled: Boolean)

    val topologyOverlayEnabled: StateFlow<Boolean>

    fun setTopologyOverlayEnabled(enabled: Boolean)

    companion object {
        /**
         * Minutes to dwell on each preset by default.
         *
         * Deliberately short. The dwell is per preset, so this multiplies: at the previous default of 15 a three-preset
         * sweep ran for 45 minutes, which outlived the wake lock that keeps the CPU up for it. Longer dwells hear more,
         * so every previous option is still offered in the picker — this only changes what an untouched first scan
         * costs.
         */
        const val DEFAULT_DWELL_MINUTES = 5
    }
}

/**
 * Reactive persistence for received Mesh Beacon invitations. Records are opaque, self-describing strings (see
 * `MeshBeaconOffer.encode`) so this prefs layer stays free of proto/model types.
 */
interface MeshBeaconPrefs {
    val storedBeacons: StateFlow<List<String>>

    fun setStoredBeacons(records: List<String>)
}

/** What the label print sheet remembers between uses. */
interface LabelPrintPrefs {
    /** Length of the die-cut labels loaded, in millimeters. */
    val labelLengthMm: StateFlow<Int>

    fun setLabelLengthMm(millimeters: Int)

    /** Address of the printer used last, or null before one was picked. */
    val printerAddress: StateFlow<String?>

    fun setPrinterAddress(address: String?)

    /** Advertised name of the printer used last, which says what model it is, or null before one was picked. */
    val printerName: StateFlow<String?>

    fun setPrinterName(name: String?)

    companion object {
        const val DEFAULT_LABEL_LENGTH_MM = 40
    }
}
