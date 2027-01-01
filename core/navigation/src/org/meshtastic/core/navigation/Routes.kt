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
package org.meshtastic.core.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

const val DEEP_LINK_BASE_URI = "meshtastic://meshtastic"

interface Route : NavKey

interface Graph : Route

@Serializable
sealed interface ChannelsRoute : Route {
    @Serializable data object Channels : ChannelsRoute, Graph
}

@Serializable
sealed interface ConnectionsRoute : Route {
    /**
     * @param address Optional prefixed device address (e.g. `t192.168.1.1:4403`, `xAA:BB:CC:DD:EE:FF`) to auto-connect
     *   to when this route is deep-linked into, e.g. `/connections?address=t192.168.1.1:4403`.
     * @param pin Optional pairing PIN for a BLE [address], e.g. `/connections?address=xAA:BB:CC:DD:EE:FF&pin=123456`,
     *   so a node shipped with a fixed PIN can be paired from one link or QR code.
     */
    @Serializable data class Connections(val address: String? = null, val pin: String? = null) :
        ConnectionsRoute,
        Graph
}

@Serializable
sealed interface ContactsRoute : Route {
    @Serializable data object Contacts : ContactsRoute, Graph

    @Serializable data class Messages(val contactKey: String, val message: String = "") : ContactsRoute

    @Serializable data class Share(val message: String) : ContactsRoute

    @Serializable data object QuickChat : ContactsRoute
}

@Serializable
sealed interface MapRoute : Route {
    @Serializable data class Map(val waypointId: Int? = null, val sitePlannerNodeNum: Int? = null) : MapRoute

    /**
     * The camera mesh view. [focusNodeNum] points the finder at one node. A traceroute ([tracerouteDestNum] with
     * [tracerouteRequestId], and [tracerouteLogUuid] when it was logged) draws that route in the air, and
     * [trackNodeNum] draws that node's position track.
     */
    @Serializable
    data class MeshHud(
        val focusNodeNum: Int? = null,
        val tracerouteDestNum: Int? = null,
        val tracerouteRequestId: Int? = null,
        val tracerouteLogUuid: String? = null,
        val trackNodeNum: Int? = null,
    ) : MapRoute

    /** The public alerts list, or the alert whose group key is [alertKey]. */
    @Serializable data class Alerts(val alertKey: String? = null) : MapRoute

    /** The senders waiting for a decision, and the accepted and ignored ones. */
    @Serializable data object AlertSenders : MapRoute
}

@Serializable
sealed interface NodesRoute : Route {
    @Serializable data object Nodes : NodesRoute, Graph

    /** [openCompass] opens the compass sheet on arrival, for entry points that offer the compass directly. */
    @Serializable data class NodeDetail(val destNum: Int? = null, val openCompass: Boolean = false) : NodesRoute
}

@Serializable
sealed interface NodeDetailRoute : Route {
    @Serializable data class DeviceMetrics(val destNum: Int) : NodeDetailRoute

    @Serializable data class PositionLog(val destNum: Int) : NodeDetailRoute

    @Serializable data class EnvironmentMetrics(val destNum: Int) : NodeDetailRoute

    @Serializable data class SignalMetrics(val destNum: Int) : NodeDetailRoute

    @Serializable data class PowerMetrics(val destNum: Int) : NodeDetailRoute

    @Serializable data class TracerouteLog(val destNum: Int) : NodeDetailRoute

    @Serializable
    data class TracerouteMap(val destNum: Int, val requestId: Int, val logUuid: String? = null) : NodeDetailRoute

    @Serializable data class HostMetricsLog(val destNum: Int) : NodeDetailRoute

    @Serializable data class PaxMetrics(val destNum: Int) : NodeDetailRoute

    @Serializable data class AirQualityMetrics(val destNum: Int) : NodeDetailRoute

    @Serializable data class NeighborInfoLog(val destNum: Int) : NodeDetailRoute

    @Serializable data class RemoteShell(val destNum: Int) : NodeDetailRoute
}

@Serializable
sealed interface SettingsRoute : Route {
    @Serializable data class Settings(val destNum: Int? = null) :
        SettingsRoute,
        Graph

    @Serializable data object DeviceConfiguration : SettingsRoute

    @Serializable data object ModuleConfiguration : SettingsRoute

    @Serializable data object Administration : SettingsRoute

    /** Contacts and favorites in the node DB of [destNum], a remotely administered node. */
    @Serializable data class RemoteContacts(val destNum: Int) : SettingsRoute

    /**
     * The guided setup for the connected radio: region, preset and name. [address] is the transport address of the
     * radio it was opened for; the setup writes to that radio only and closes when another one connects.
     */
    @Serializable data class RadioSetup(val address: String? = null) : SettingsRoute

    // region radio Config Routes

    @Serializable data object User : SettingsRoute

    /** The user screen opened straight to its status message field — the local node's edit shortcut. */
    @Serializable data object UserStatusMessage : SettingsRoute

    @Serializable data object ChannelConfig : SettingsRoute

    @Serializable data object Device : SettingsRoute

    @Serializable data object Position : SettingsRoute

    @Serializable data object Power : SettingsRoute

    @Serializable data object Network : SettingsRoute

    @Serializable data object Display : SettingsRoute

    @Serializable data object LoRa : SettingsRoute

    @Serializable data object Bluetooth : SettingsRoute

    @Serializable data object Security : SettingsRoute

    // endregion

    // region module config routes

    @Serializable data object MQTT : SettingsRoute

    @Serializable data object Serial : SettingsRoute

    @Serializable data object ExtNotification : SettingsRoute

    @Serializable data object StoreForward : SettingsRoute

    @Serializable data object RangeTest : SettingsRoute

    @Serializable data object Telemetry : SettingsRoute

    @Serializable data object CannedMessage : SettingsRoute

    @Serializable data object Audio : SettingsRoute

    @Serializable data object RemoteHardware : SettingsRoute

    @Serializable data object NeighborInfo : SettingsRoute

    @Serializable data object AmbientLighting : SettingsRoute

    @Serializable data object DetectionSensor : SettingsRoute

    @Serializable data object Paxcounter : SettingsRoute

    @Serializable data object TAK : SettingsRoute

    @Serializable data object MeshBeacon : SettingsRoute

    // endregion

    // region advanced config routes

    @Serializable data object CleanNodeDb : SettingsRoute

    @Serializable data object TakServer : SettingsRoute

    @Serializable data object DebugPanel : SettingsRoute

    @Serializable data object About : SettingsRoute

    @Serializable data object Acknowledgements : SettingsRoute

    @Serializable data object FilterSettings : SettingsRoute

    @Serializable data object NodeList : SettingsRoute

    @Serializable data object DeviceLinks : SettingsRoute

    @Serializable data object AppFunctionsSettings : SettingsRoute

    // endregion

    // region help & documentation routes

    @Serializable data object HelpDocs : SettingsRoute

    @Serializable data class HelpDocPage(val pageId: String) : SettingsRoute

    // endregion
}

@Serializable
sealed interface FirmwareRoute : Route {
    @Serializable data object FirmwareGraph : FirmwareRoute, Graph

    @Serializable data object FirmwareUpdate : FirmwareRoute

    /** Chirpy Hop on its own, reached from Settings once the version-row easter egg is unlocked. */
    @Serializable data object ChirpyHop : FirmwareRoute
}

@Serializable
sealed interface WifiProvisionRoute : Route {
    @Serializable data object WifiProvisionGraph : WifiProvisionRoute, Graph

    @Serializable data class WifiProvision(val address: String? = null) : WifiProvisionRoute
}

@Serializable
sealed interface DiscoveryRoute : Route {
    @Serializable data object DiscoveryGraph : DiscoveryRoute, Graph

    @Serializable data object DiscoveryScan : DiscoveryRoute

    @Serializable data class DiscoverySummary(val sessionId: Long) : DiscoveryRoute

    @Serializable data object DiscoveryHistory : DiscoveryRoute

    @Serializable data class DiscoveryHistoryDetail(val sessionId: Long) : DiscoveryRoute

    @Serializable data class DiscoveryMap(val sessionId: Long) : DiscoveryRoute
}
