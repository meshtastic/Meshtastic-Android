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

import org.meshtastic.core.common.util.CommonUri
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DeepLinkRouterTest {

    private fun route(path: String): List<*>? {
        val uri = CommonUri.parse("$DEEP_LINK_BASE_URI$path")
        return DeepLinkRouter.route(uri)
    }

    // region empty / unrecognized

    @Test
    fun `empty path returns null`() {
        assertNull(route(""))
    }

    @Test
    fun `unrecognized segment returns null`() {
        assertNull(route("/unknown-page"))
    }

    @Test
    fun `every canonical segment is actually routed by DeepLinkRouter`() {
        DeepLinkRouter.topLevelPathSegments.forEach { segment ->
            assertNotNull(
                DeepLinkRouter.route(CommonUri.parse("https://meshtastic.org/$segment")),
                "DeepLinkRouter.topLevelPathSegments lists /$segment but route() has no branch for it - " +
                    "add the branch or remove the segment from the set and the manifest",
            )
        }
    }

    @Test
    fun `channel set and shared contact import links return null for the import fallback`() {
        assertNull(route("/e/#CgMSAQE"))
        assertNull(route("/E/#CgMSAQE"))
        assertNull(route("/v/#CNar9vwDEi0KCSEzZjgyOTVkNhIP"))
        assertNull(CommonUri.parse("https://meshtastic.org/v/#CNar9vwDEi0KCSEzZjgyOTVkNhIP").let(DeepLinkRouter::route))
    }

    // endregion

    // region scheme and host

    @Test
    fun `app link hosts route the same as the custom scheme`() {
        val expected = listOf(NodesRoute.Nodes, NodesRoute.NodeDetail(destNum = 1234))
        assertEquals(expected, route("/nodes/1234"))
        assertEquals(expected, DeepLinkRouter.route(CommonUri.parse("https://meshtastic.org/nodes/1234")))
        assertEquals(expected, DeepLinkRouter.route(CommonUri.parse("http://meshtastic.org/nodes/1234")))
    }

    @Test
    fun `app link query parameters survive the host rewrite`() {
        assertEquals(
            listOf(ContactsRoute.Contacts, ContactsRoute.Share("camp & ridge #4")),
            DeepLinkRouter.route(CommonUri.parse("https://meshtastic.org/share?message=camp%20%26%20ridge%20%234")),
        )
    }

    // endregion

    // region contacts / messages

    @Test
    fun `share with message`() {
        assertEquals(
            listOf(ContactsRoute.Contacts, ContactsRoute.Share("hello world")),
            route("/share?message=hello%20world"),
        )
    }

    @Test
    fun `share without message defaults to empty string`() {
        assertEquals(listOf(ContactsRoute.Contacts, ContactsRoute.Share("")), route("/share"))
    }

    @Test
    fun `quickchat routes to QuickChat`() {
        assertEquals(listOf(ContactsRoute.Contacts, ContactsRoute.QuickChat), route("/quickchat"))
    }

    @Test
    fun `messages with contactKey path segment`() {
        assertEquals(
            listOf(ContactsRoute.Contacts, ContactsRoute.Messages(contactKey = "abc123", message = "")),
            route("/messages/abc123"),
        )
    }

    @Test
    fun `messages with contactKey query param`() {
        assertEquals(
            listOf(ContactsRoute.Contacts, ContactsRoute.Messages(contactKey = "contact1", message = "")),
            route("/messages?contactKey=contact1"),
        )
    }

    @Test
    fun `messages with contactKey and message`() {
        assertEquals(
            listOf(ContactsRoute.Contacts, ContactsRoute.Messages(contactKey = "contact1", message = "hi")),
            route("/messages/contact1?message=hi"),
        )
    }

    @Test
    fun `messages without contactKey returns graph only`() {
        assertEquals(listOf(ContactsRoute.Contacts), route("/messages"))
    }

    // endregion

    // region connections

    @Test
    fun `connections routes to Connections`() {
        assertEquals(listOf(ConnectionsRoute.Connections()), route("/connections"))
    }

    @Test
    fun `connections with address query param routes to Connections with address`() {
        assertEquals(
            listOf(ConnectionsRoute.Connections("t192.168.1.1:4403")),
            route("/connections?address=t192.168.1.1:4403"),
        )
    }

    @Test
    fun `connections with n address routes to Connections with disconnect sentinel`() {
        assertEquals(listOf(ConnectionsRoute.Connections("n")), route("/connections?address=n"))
    }

    @Test
    fun `connections with a BLE address and pin carries both`() {
        assertEquals(
            listOf(ConnectionsRoute.Connections(address = "xAA:BB:CC:DD:EE:FF", pin = "123456")),
            route("/connections?address=xAA:BB:CC:DD:EE:FF&pin=123456"),
        )
    }

    @Test
    fun `connections pin matches in either query order`() {
        assertEquals(
            listOf(ConnectionsRoute.Connections(address = "xAA:BB:CC:DD:EE:FF", pin = "123456")),
            route("/connections?pin=123456&address=xAA:BB:CC:DD:EE:FF"),
        )
    }

    @Test
    fun `connections https link with a pin routes like the custom scheme`() {
        // The manufacturer QR code form: a verified meshtastic.org app link.
        assertEquals(
            listOf(ConnectionsRoute.Connections(address = "xAA:BB:CC:DD:EE:FF", pin = "123456")),
            DeepLinkRouter.route(
                CommonUri.parse("https://meshtastic.org/connections?address=xAA:BB:CC:DD:EE:FF&pin=123456"),
            ),
        )
    }

    @Test
    fun `connections without a pin leaves it null`() {
        assertEquals(
            listOf(ConnectionsRoute.Connections(address = "xAA:BB:CC:DD:EE:FF", pin = null)),
            route("/connections?address=xAA:BB:CC:DD:EE:FF"),
        )
    }

    // endregion

    // region map

    @Test
    fun `map without waypointId`() {
        assertEquals(listOf(MapRoute.Map(waypointId = null)), route("/map"))
    }

    @Test
    fun `map with waypointId path segment`() {
        assertEquals(listOf(MapRoute.Map(waypointId = 42)), route("/map/42"))
    }

    @Test
    fun `map with waypointId query param`() {
        assertEquals(listOf(MapRoute.Map(waypointId = 99)), route("/map?waypointId=99"))
    }

    @Test
    fun `map with invalid waypointId falls back to null`() {
        assertEquals(listOf(MapRoute.Map(waypointId = null)), route("/map/not-a-number"))
    }

    @Test
    fun `map mesh-view opens the mesh view over the map`() {
        assertEquals(listOf(MapRoute.Map(waypointId = null), MapRoute.MeshHud()), route("/map/mesh-view"))
    }

    @Test
    fun `map with numeric waypointId still opens the waypoint when alert paths exist`() {
        assertEquals(listOf(MapRoute.Map(waypointId = 12345)), route("/map/12345"))
    }

    @Test
    fun `map alerts opens the alerts list`() {
        assertEquals(listOf(MapRoute.Map(), MapRoute.Alerts()), route("/map/alerts"))
    }

    @Test
    fun `map alerts with an encoded group key opens that alert`() {
        assertEquals(
            listOf(MapRoute.Map(), MapRoute.Alerts(alertKey = "i:123:1")),
            route("/map/alerts?key=i%3A123%3A1"),
        )
    }

    @Test
    fun `map alerts senders opens the sender list over the alerts`() {
        assertEquals(
            listOf(MapRoute.Map(), MapRoute.Alerts(), MapRoute.AlertSenders),
            route("/map/alerts/senders"),
        )
    }

    // endregion

    // region nodes

    @Test
    fun `nodes root returns Nodes`() {
        assertEquals(listOf(NodesRoute.Nodes), route("/nodes"))
    }

    @Test
    fun `nodes with destNum returns NodeDetail`() {
        assertEquals(listOf(NodesRoute.Nodes, NodesRoute.NodeDetail(destNum = 1234)), route("/nodes/1234"))
    }

    @Test
    fun `nodes with destNum and device-metrics sub-route`() {
        assertEquals(
            listOf(
                NodesRoute.Nodes,
                NodesRoute.NodeDetail(destNum = 1234),
                NodeDetailRoute.DeviceMetrics(destNum = 1234),
            ),
            route("/nodes/1234/device-metrics"),
        )
    }

    @Test
    fun `nodes with destNum and map sub-route`() {
        assertEquals(
            listOf(
                NodesRoute.Nodes,
                NodesRoute.NodeDetail(destNum = 5678),
                NodeDetailRoute.PositionLog(destNum = 5678),
            ),
            route("/nodes/5678/map"),
        )
    }

    @Test
    fun `nodes with destNum and position sub-route`() {
        assertEquals(
            listOf(NodesRoute.Nodes, NodesRoute.NodeDetail(destNum = 100), NodeDetailRoute.PositionLog(destNum = 100)),
            route("/nodes/100/position"),
        )
    }

    @Test
    fun `nodes mesh-view finds the node over its detail`() {
        assertEquals(
            listOf(NodesRoute.Nodes, NodesRoute.NodeDetail(destNum = 100), MapRoute.MeshHud(focusNodeNum = 100)),
            route("/nodes/100/mesh-view"),
        )
    }

    @Test
    fun `nodes position mesh-view shows the track over its position log`() {
        assertEquals(
            listOf(
                NodesRoute.Nodes,
                NodesRoute.NodeDetail(destNum = 100),
                NodeDetailRoute.PositionLog(destNum = 100),
                MapRoute.MeshHud(focusNodeNum = 100, trackNodeNum = 100),
            ),
            route("/nodes/100/position/mesh-view"),
        )
    }

    @Test
    fun `nodes position mesh-view with a bad destNum opens the node list`() {
        assertEquals(listOf(NodesRoute.Nodes), route("/nodes/abc/position/mesh-view"))
    }

    @Test
    fun `nodes with destNum and environment sub-route`() {
        assertEquals(
            listOf(
                NodesRoute.Nodes,
                NodesRoute.NodeDetail(destNum = 100),
                NodeDetailRoute.EnvironmentMetrics(destNum = 100),
            ),
            route("/nodes/100/environment"),
        )
    }

    @Test
    fun `nodes with destNum and signal sub-route`() {
        assertEquals(
            listOf(
                NodesRoute.Nodes,
                NodesRoute.NodeDetail(destNum = 100),
                NodeDetailRoute.SignalMetrics(destNum = 100),
            ),
            route("/nodes/100/signal"),
        )
    }

    @Test
    fun `nodes with destNum and power sub-route`() {
        assertEquals(
            listOf(NodesRoute.Nodes, NodesRoute.NodeDetail(destNum = 100), NodeDetailRoute.PowerMetrics(destNum = 100)),
            route("/nodes/100/power"),
        )
    }

    @Test
    fun `nodes with destNum and traceroute sub-route`() {
        assertEquals(
            listOf(
                NodesRoute.Nodes,
                NodesRoute.NodeDetail(destNum = 100),
                NodeDetailRoute.TracerouteLog(destNum = 100),
            ),
            route("/nodes/100/traceroute"),
        )
    }

    @Test
    fun `nodes with destNum and host-metrics sub-route`() {
        assertEquals(
            listOf(
                NodesRoute.Nodes,
                NodesRoute.NodeDetail(destNum = 100),
                NodeDetailRoute.HostMetricsLog(destNum = 100),
            ),
            route("/nodes/100/host-metrics"),
        )
    }

    @Test
    fun `nodes with destNum and pax sub-route`() {
        assertEquals(
            listOf(NodesRoute.Nodes, NodesRoute.NodeDetail(destNum = 100), NodeDetailRoute.PaxMetrics(destNum = 100)),
            route("/nodes/100/pax"),
        )
    }

    @Test
    fun `nodes with destNum and neighbors sub-route`() {
        assertEquals(
            listOf(
                NodesRoute.Nodes,
                NodesRoute.NodeDetail(destNum = 100),
                NodeDetailRoute.NeighborInfoLog(destNum = 100),
            ),
            route("/nodes/100/neighbors"),
        )
    }

    @Test
    fun `nodes with destNum and unknown sub-route falls back to NodeDetail`() {
        assertEquals(listOf(NodesRoute.Nodes, NodesRoute.NodeDetail(destNum = 1234)), route("/nodes/1234/unknown-sub"))
    }

    @Test
    fun `nodes with non-numeric destNum returns Nodes only`() {
        assertEquals(listOf(NodesRoute.Nodes), route("/nodes/not-a-number"))
    }

    @Test
    fun `nodes with destNum query param`() {
        assertEquals(listOf(NodesRoute.Nodes, NodesRoute.NodeDetail(destNum = 9999)), route("/nodes?destNum=9999"))
    }

    // endregion

    // region unsigned and hex node numbers

    @Test
    fun `settings with unsigned destNum routes like its signed form`() {
        val expected = listOf(SettingsRoute.Settings(destNum = -1375580201), SettingsRoute.LoRa)
        assertEquals(expected, route("/settings/-1375580201/lora"))
        assertEquals(expected, route("/settings/2919387095/lora"))
    }

    @Test
    fun `nodes with unsigned destNum and sub-route routes like its signed form`() {
        val expected =
            listOf(
                NodesRoute.Nodes,
                NodesRoute.NodeDetail(destNum = -1027009674),
                NodeDetailRoute.SignalMetrics(destNum = -1027009674),
            )
        assertEquals(expected, route("/nodes/-1027009674/signal"))
        assertEquals(expected, route("/nodes/3267957622/signal"))
    }

    @Test
    fun `nodes with bang hex destNum resolves to the signed node number`() {
        assertEquals(
            listOf(NodesRoute.Nodes, NodesRoute.NodeDetail(destNum = -1027009674)),
            route("/nodes/!c2c91376"),
        )
    }

    @Test
    fun `nodes with unsigned destNum query param resolves to the signed node number`() {
        assertEquals(
            listOf(NodesRoute.Nodes, NodesRoute.NodeDetail(destNum = -1027009674)),
            route("/nodes?destNum=3267957622"),
        )
    }

    @Test
    fun `nodes with bang hex destNum query param resolves to the signed node number`() {
        assertEquals(
            listOf(NodesRoute.Nodes, NodesRoute.NodeDetail(destNum = -1027009674)),
            route("/nodes?destNum=!c2c91376"),
        )
    }

    @Test
    fun `nodes with bare hex destNum is not accepted`() {
        assertEquals(listOf(NodesRoute.Nodes), route("/nodes/c2c91376"))
    }

    @Test
    fun `nodes with destNum above uint32 max returns Nodes only`() {
        assertEquals(listOf(NodesRoute.Nodes), route("/nodes/4294967296"))
    }

    @Test
    fun `settings with bang hex destNum resolves to the signed node number`() {
        assertEquals(
            listOf(SettingsRoute.Settings(destNum = -1375580201), SettingsRoute.LoRa),
            route("/settings/!ae024fd7/lora"),
        )
    }

    @Test
    fun `nodes with percent-encoded bang hex destNum resolves to the signed node number`() {
        assertEquals(
            listOf(NodesRoute.Nodes, NodesRoute.NodeDetail(destNum = -1027009674)),
            route("/nodes/%21c2c91376"),
        )
    }

    @Test
    fun `nodes with uppercase bang hex destNum resolves like lowercase`() {
        assertEquals(
            listOf(NodesRoute.Nodes, NodesRoute.NodeDetail(destNum = -1027009674)),
            route("/nodes/!C2C91376"),
        )
    }

    @Test
    fun `nodes with bang and nine hex digits returns Nodes only`() {
        assertEquals(listOf(NodesRoute.Nodes), route("/nodes/!1c2c91376"))
    }

    @Test
    fun `settings with unsigned destNum and no page opens remote settings`() {
        assertEquals(
            listOf(SettingsRoute.Settings(destNum = -1375580201)),
            route("/settings/2919387095"),
        )
    }

    @Test
    fun `map with waypointId above Int max resolves to the signed id`() {
        assertEquals(listOf(MapRoute.Map(waypointId = -1027009674)), route("/map/3267957622"))
        assertEquals(listOf(MapRoute.Map(waypointId = -1027009674)), route("/map?waypointId=3267957622"))
    }

    // endregion

    // region settings

    @Test
    fun `settings root returns Settings`() {
        assertEquals(listOf(SettingsRoute.Settings(destNum = null)), route("/settings"))
    }

    @Test
    fun `settings with destNum`() {
        assertEquals(listOf(SettingsRoute.Settings(destNum = 1234)), route("/settings/1234"))
    }

    @Test
    fun `settings with destNum and sub-route`() {
        assertEquals(listOf(SettingsRoute.Settings(destNum = 1234), SettingsRoute.About), route("/settings/1234/about"))
    }

    @Test
    fun `settings about resolves to the About screen`() {
        assertEquals(listOf(SettingsRoute.Settings(destNum = null), SettingsRoute.About), route("/settings/about"))
    }

    @Test
    fun `settings acknowledgements resolves to the Acknowledgements screen`() {
        assertEquals(
            listOf(SettingsRoute.Settings(destNum = null), SettingsRoute.Acknowledgements),
            route("/settings/acknowledgements"),
        )
    }

    @Test
    fun `settings attributions is an alias for Acknowledgements`() {
        assertEquals(
            listOf(SettingsRoute.Settings(destNum = null), SettingsRoute.Acknowledgements),
            route("/settings/attributions"),
        )
    }

    @Test
    fun `settings with sub-route without destNum`() {
        assertEquals(listOf(SettingsRoute.Settings(destNum = null), SettingsRoute.LoRa), route("/settings/lora"))
    }

    @Test
    fun `settings with unknown sub-route returns Settings only`() {
        assertEquals(listOf(SettingsRoute.Settings(destNum = null)), route("/settings/nonexistent-page"))
    }

    @Test
    fun `settings all known sub-routes resolve correctly`() {
        val expectedSubRoutes =
            mapOf(
                "device-config" to SettingsRoute.DeviceConfiguration,
                "module-config" to SettingsRoute.ModuleConfiguration,
                "admin" to SettingsRoute.Administration,
                "user" to SettingsRoute.User,
                "channel" to SettingsRoute.ChannelConfig,
                "device" to SettingsRoute.Device,
                "position" to SettingsRoute.Position,
                "power" to SettingsRoute.Power,
                "network" to SettingsRoute.Network,
                "display" to SettingsRoute.Display,
                "lora" to SettingsRoute.LoRa,
                "bluetooth" to SettingsRoute.Bluetooth,
                "security" to SettingsRoute.Security,
                "mqtt" to SettingsRoute.MQTT,
                "serial" to SettingsRoute.Serial,
                "ext-notification" to SettingsRoute.ExtNotification,
                "store-forward" to SettingsRoute.StoreForward,
                "range-test" to SettingsRoute.RangeTest,
                "telemetry" to SettingsRoute.Telemetry,
                "canned-message" to SettingsRoute.CannedMessage,
                "audio" to SettingsRoute.Audio,
                "remote-hardware" to SettingsRoute.RemoteHardware,
                "neighbor-info" to SettingsRoute.NeighborInfo,
                "ambient-lighting" to SettingsRoute.AmbientLighting,
                "detection-sensor" to SettingsRoute.DetectionSensor,
                "paxcounter" to SettingsRoute.Paxcounter,
                "status-message" to SettingsRoute.User,
                "tak" to SettingsRoute.TAK,
                "clean-node-db" to SettingsRoute.CleanNodeDb,
                "debug-panel" to SettingsRoute.DebugPanel,
                "about" to SettingsRoute.About,
                "acknowledgements" to SettingsRoute.Acknowledgements,
                "attributions" to SettingsRoute.Acknowledgements,
                "filter-settings" to SettingsRoute.FilterSettings,
            )

        expectedSubRoutes.forEach { (slug, expectedRoute) ->
            assertEquals(
                listOf(SettingsRoute.Settings(destNum = null), expectedRoute),
                route("/settings/$slug"),
                "Settings sub-route '$slug' did not resolve to $expectedRoute",
            )
        }
    }

    // endregion

    // region channels

    @Test
    fun `channels routes to Channels`() {
        assertEquals(listOf(ChannelsRoute.Channels), route("/channels"))
    }

    // endregion

    // region firmware

    @Test
    fun `firmware root returns FirmwareGraph`() {
        assertEquals(listOf(FirmwareRoute.FirmwareGraph), route("/firmware"))
    }

    @Test
    fun `firmware update returns FirmwareGraph and FirmwareUpdate`() {
        assertEquals(listOf(FirmwareRoute.FirmwareGraph, FirmwareRoute.FirmwareUpdate), route("/firmware/update"))
    }

    // endregion

    // region wifi-provision

    @Test
    fun `wifi-provision without address`() {
        assertEquals(listOf(WifiProvisionRoute.WifiProvision(address = null)), route("/wifi-provision"))
    }

    @Test
    fun `wifi-provision with address query param`() {
        assertEquals(
            listOf(WifiProvisionRoute.WifiProvision(address = "AA:BB:CC:DD:EE:FF")),
            route("/wifi-provision?address=AA:BB:CC:DD:EE:FF"),
        )
    }

    // endregion

    // region discovery deep links

    @Test
    fun `discovery settings sub-route navigates to discovery graph`() {
        val result = route("/settings/local-mesh-discovery")
        assertEquals(listOf(SettingsRoute.Settings(null), DiscoveryRoute.DiscoveryGraph), result)
    }

    @Test
    fun `discovery session deep link resolves session ID`() {
        val result = route("/settings/local-mesh-discovery/session/42")
        assertEquals(
            listOf(SettingsRoute.Settings(null), DiscoveryRoute.DiscoveryGraph, DiscoveryRoute.DiscoverySummary(42L)),
            result,
        )
    }

    @Test
    fun `discovery alias localmeshdiscovery resolves session ID`() {
        val result = route("/settings/localmeshdiscovery/session/99")
        assertEquals(
            listOf(SettingsRoute.Settings(null), DiscoveryRoute.DiscoveryGraph, DiscoveryRoute.DiscoverySummary(99L)),
            result,
        )
    }

    @Test
    fun `discovery session with invalid ID falls back to graph`() {
        val result = route("/settings/local-mesh-discovery/session/notanumber")
        assertEquals(listOf(SettingsRoute.Settings(null), DiscoveryRoute.DiscoveryGraph), result)
    }

    // endregion

    // region case insensitivity

    @Test
    fun `route segments are case insensitive`() {
        assertEquals(listOf(NodesRoute.Nodes), route("/Nodes"))
        assertEquals(listOf(ConnectionsRoute.Connections()), route("/CONNECTIONS"))
    }

    // endregion
}
