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
package org.meshtastic.feature.connections.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.juul.kable.GattStatusException
import org.meshtastic.core.repository.LinkAdmissionState
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.connect
import org.meshtastic.core.resources.connection_failed
import org.meshtastic.core.resources.connection_failure_bluetooth_unavailable
import org.meshtastic.core.resources.connection_failure_out_of_range
import org.meshtastic.core.resources.connection_failure_unknown
import org.meshtastic.core.resources.connection_phase_connecting
import org.meshtastic.core.resources.connection_phase_handshake_nodes_of
import org.meshtastic.core.resources.connection_phase_handshake_nodes_received
import org.meshtastic.core.resources.connection_stopped_retrying_select
import org.meshtastic.core.resources.disconnect
import org.meshtastic.core.resources.getString
import org.meshtastic.core.resources.node_restarting
import org.meshtastic.core.resources.not_connected
import org.meshtastic.core.resources.reconnecting
import org.meshtastic.core.resources.stop_connecting
import org.meshtastic.feature.connections.model.DeviceListEntry
import org.meshtastic.sdk.ConfigPhase
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.HandshakeProgress
import org.meshtastic.sdk.MeshtasticException
import kotlin.test.Test
import kotlin.test.assertEquals

/** The connection card distinguishes an in-progress attempt from a stopped one that needs Connect. */
@OptIn(ExperimentalTestApi::class)
class ConnectingDeviceInfoTest {

    private val outOfRange = MeshtasticException.Transport("link", GattStatusException(message = "link", status = 8))

    @Test
    fun `a stopped disconnected device offers Connect instead of Stop Connecting`() = runComposeUiTest {
        var connects = 0
        setContent {
            MaterialTheme {
                ConnectingDeviceInfo(
                    deviceName = "Field radio",
                    deviceAddress = "D6:46:B0:62:42:12",
                    selectionKey = "D6:46:B0:62:42:12",
                    connectionState = ConnectionState.Disconnected,
                    onClickDisconnect = {},
                    onClickConnect = { connects++ },
                )
            }
        }
        waitForIdle()
        mainClock.advanceTimeBy(500)
        waitForIdle()

        onNodeWithText(getString(Res.string.not_connected)).assertExists()
        onNodeWithText(getString(Res.string.connection_stopped_retrying_select)).assertExists()
        onNodeWithText(getString(Res.string.connect)).performClick()
        waitForIdle()

        assertEquals(1, connects)
        onNodeWithText(getString(Res.string.stop_connecting)).assertDoesNotExist()
        onNodeWithText(getString(Res.string.disconnect)).assertExists()
    }

    @Test
    fun `the node list step counts the nodes as they arrive`() = runComposeUiTest {
        var progress by mutableStateOf(HandshakeProgress(10, 17, 8, nodes = 47, expectedNodes = 120))
        setContent {
            MaterialTheme {
                ConnectingDeviceInfo(
                    deviceName = "Field radio",
                    deviceAddress = "D6:46:B0:62:42:12",
                    selectionKey = "D6:46:B0:62:42:12",
                    connectionState = ConnectionState.Configuring(ConfigPhase.Stage2, 0.5f),
                    handshakeProgress = progress,
                    onClickDisconnect = {},
                )
            }
        }
        onNodeWithText(getString(Res.string.connection_phase_handshake_nodes_of, 47, 120)).assertExists()

        progress = progress.copy(nodes = 48)
        onNodeWithText(getString(Res.string.connection_phase_handshake_nodes_of, 48, 120)).assertExists()

        progress = progress.copy(expectedNodes = null)
        onNodeWithText(getString(Res.string.connection_phase_handshake_nodes_received, 48)).assertExists()
    }

    @Test
    fun `a Bluetooth hold is not a stopped service that needs a manual retry`() = runComposeUiTest {
        val address = "xD6:46:B0:62:42:12"
        var admission by mutableStateOf<LinkAdmissionState>(LinkAdmissionState.Ready(address))
        var bluetoothOff by mutableStateOf(true)
        var connects = 0
        setContent {
            MaterialTheme {
                ConnectingDeviceInfo(
                    deviceName = "Field radio",
                    deviceAddress = address.drop(1),
                    selectionKey = address,
                    connectionState = ConnectionState.Disconnected,
                    isBluetooth = true,
                    linkActivation = admission.activationFor(address, address, bluetoothOff),
                    onClickDisconnect = {},
                    onClickConnect = { connects++ },
                )
            }
        }
        waitForIdle()
        mainClock.advanceTimeBy(500)
        onNodeWithText(getString(Res.string.connection_failure_bluetooth_unavailable)).assertExists()
        onNodeWithText(getString(Res.string.connection_stopped_retrying_select)).assertDoesNotExist()
        onNodeWithText(getString(Res.string.connect)).assertDoesNotExist()

        admission = LinkAdmissionState.Stopped
        bluetoothOff = false
        waitForIdle()
        mainClock.advanceTimeBy(500)
        onNodeWithText(getString(Res.string.connect)).performClick()
        assertEquals(1, connects)
    }

    @Test
    fun `activation covers legacy Bluetooth and non-Bluetooth selections while the adapter is off`() {
        val ble = "xD6:46:B0:62:42:12"
        val legacyBle = "!D6:46:B0:62:42:12"
        val tcp = "t192.168.1.20"

        assertEquals(
            LinkActivation.BluetoothOff,
            LinkAdmissionState.Ready(legacyBle).activationFor(legacyBle, legacyBle, true),
        )
        assertEquals(
            LinkActivation.BluetoothOff,
            LinkAdmissionState.Stopped.activationFor(legacyBle, legacyBle, true),
        )
        assertEquals(LinkActivation.Ready, LinkAdmissionState.Stopped.activationFor(legacyBle, null, false))
        assertEquals(LinkActivation.Ready, LinkAdmissionState.Stopped.activationFor(tcp, tcp, true))
        assertEquals(LinkActivation.Ready, LinkAdmissionState.Ready(tcp).activationFor(tcp, tcp, true))
        assertEquals(LinkActivation.Pending, LinkAdmissionState.Pending(ble).activationFor(ble, ble, true))
        assertEquals(LinkActivation.Pending, LinkAdmissionState.Ready(tcp).activationFor(ble, tcp, true))
        assertEquals(LinkActivation.Failed, LinkAdmissionState.Failed(ble).activationFor(ble, ble, true))
        assertEquals(LinkActivation.Pending, LinkAdmissionState.Failed(ble).activationFor(tcp, tcp, true))
    }

    @Test
    fun `readiness naming another address reads a Ready selection as pending`() {
        val ble = "xD6:46:B0:62:42:12"

        assertEquals(LinkActivation.Pending, LinkAdmissionState.Ready(ble).activationFor(ble, null, false))
        assertEquals(LinkActivation.Pending, LinkAdmissionState.Ready(ble).activationFor(ble, "t192.168.1.20", false))
        assertEquals(LinkActivation.Ready, LinkAdmissionState.Ready(ble).activationFor(ble, ble, false))
    }

    @Test
    fun `revoked readiness keeps a Ready selection off the Connect action`() = runComposeUiTest {
        val address = "xD6:46:B0:62:42:12"
        setContent {
            MaterialTheme {
                ConnectingDeviceInfo(
                    deviceName = "Field radio",
                    deviceAddress = address.drop(1),
                    selectionKey = address,
                    connectionState = ConnectionState.Disconnected,
                    isBluetooth = true,
                    linkActivation = LinkAdmissionState.Ready(address).activationFor(address, null, false),
                    onClickDisconnect = {},
                    onClickConnect = {},
                )
            }
        }
        waitForIdle()
        mainClock.advanceTimeBy(500)
        onNodeWithText(getString(Res.string.connect)).assertDoesNotExist()
        onNodeWithText(getString(Res.string.stop_connecting)).assertExists()
    }

    // Guards the transient settle pause around a regular connect (unchanged behavior).
    @Test
    fun `a just-seen Disconnected stays in progress until it settles`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                ConnectingDeviceInfo(
                    deviceName = "Field radio",
                    deviceAddress = "D6:46:B0:62:42:12",
                    selectionKey = "D6:46:B0:62:42:12",
                    connectionState = ConnectionState.Disconnected,
                    onClickDisconnect = {},
                )
            }
        }
        waitForIdle()

        onNodeWithText(getString(Res.string.connect)).assertDoesNotExist()
        onNodeWithText(getString(Res.string.connection_stopped_retrying_select)).assertDoesNotExist()
        onNodeWithText(getString(Res.string.stop_connecting)).assertExists()

        mainClock.advanceTimeBy(500)
        waitForIdle()

        onNodeWithText(getString(Res.string.connect)).assertExists()
        onNodeWithText(getString(Res.string.stop_connecting)).assertDoesNotExist()
    }

    // Guards regular connect progress: only a sustained stop offers Connect (unchanged behavior).
    @Test
    fun `a Disconnected that becomes Connecting before settling never offers Connect`() = runComposeUiTest {
        var state by mutableStateOf<ConnectionState>(ConnectionState.Disconnected)
        setContent {
            MaterialTheme {
                ConnectingDeviceInfo(
                    deviceName = "Field radio",
                    deviceAddress = "D6:46:B0:62:42:12",
                    selectionKey = "D6:46:B0:62:42:12",
                    connectionState = state,
                    onClickDisconnect = {},
                )
            }
        }
        waitForIdle()
        onNodeWithText(getString(Res.string.connect)).assertDoesNotExist()

        state = ConnectionState.Connecting(attempt = 1)
        waitForIdle()
        mainClock.advanceTimeBy(1_000)
        waitForIdle()

        onNodeWithText(getString(Res.string.connect)).assertDoesNotExist()
        onNodeWithText(getString(Res.string.stop_connecting)).assertExists()
        onNodeWithText(getString(Res.string.connection_phase_connecting)).assertExists()
    }

    @Test
    fun `switching devices while stopped starts a fresh settle`() = runComposeUiTest {
        var address by mutableStateOf("D6:46:B0:62:42:12")
        setContent {
            MaterialTheme {
                ConnectingDeviceInfo(
                    deviceName = "Field radio",
                    deviceAddress = address,
                    selectionKey = address,
                    connectionState = ConnectionState.Disconnected,
                    onClickDisconnect = {},
                )
            }
        }
        waitForIdle()
        mainClock.advanceTimeBy(500)
        waitForIdle()
        onNodeWithText(getString(Res.string.connect)).assertExists()

        address = "E7:57:C1:73:53:23"
        waitForIdle()

        onNodeWithText(getString(Res.string.connect)).assertDoesNotExist()
        mainClock.advanceTimeBy(500)
        waitForIdle()
        onNodeWithText(getString(Res.string.connect)).assertExists()
    }

    @Test
    fun `switching between Mock and Replay with the same blank address starts a fresh settle`() = runComposeUiTest {
        var selected by mutableStateOf<DeviceListEntry>(DeviceListEntry.Mock(name = "Virtual radio"))
        val replay = DeviceListEntry.Replay(name = "Virtual radio")
        setContent {
            MaterialTheme {
                ConnectingDeviceInfo(
                    deviceName = selected.name,
                    deviceAddress = selected.displayAddress,
                    selectionKey = selected.fullAddress,
                    connectionState = ConnectionState.Disconnected,
                    onClickDisconnect = {},
                )
            }
        }
        waitForIdle()
        mainClock.advanceTimeBy(500)
        waitForIdle()
        onNodeWithText(getString(Res.string.connect)).assertExists()

        // Same name and a blank display address on both; only the selection identity changes.
        selected = replay
        waitForIdle()

        onNodeWithText(getString(Res.string.connect)).assertDoesNotExist()
        mainClock.advanceTimeBy(100)
        waitForIdle()
        onNodeWithText(getString(Res.string.connect)).assertDoesNotExist()
        mainClock.advanceTimeBy(400)
        waitForIdle()
        onNodeWithText(getString(Res.string.connect)).assertExists()
    }

    @Test
    fun `switching devices shows the new phase without waiting for the settle`() = runComposeUiTest {
        var selectionKey by mutableStateOf("m")
        var state by mutableStateOf<ConnectionState>(ConnectionState.Reconnecting(outOfRange, attempt = 1))
        setContent {
            MaterialTheme {
                ConnectingDeviceInfo(
                    deviceName = "Virtual radio",
                    deviceAddress = "",
                    selectionKey = selectionKey,
                    connectionState = state,
                    onClickDisconnect = {},
                )
            }
        }
        waitForIdle()
        mainClock.advanceTimeBy(500)
        waitForIdle()
        onNodeWithText(getString(Res.string.reconnecting)).assertExists()

        selectionKey = "r"
        state = ConnectionState.Connecting(attempt = 1)
        waitForIdle()

        onNodeWithText(getString(Res.string.connection_phase_connecting)).assertExists()
        onNodeWithText(getString(Res.string.reconnecting)).assertDoesNotExist()
    }

    // Guards restart in-progress presentation during an expected radio restart (unchanged behavior).
    @Test
    fun `a disconnected device during an expected restart stays in progress`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                ConnectingDeviceInfo(
                    deviceName = "Field radio",
                    deviceAddress = "D6:46:B0:62:42:12",
                    selectionKey = "D6:46:B0:62:42:12",
                    connectionState = ConnectionState.Disconnected,
                    restartExpected = true,
                    onClickDisconnect = {},
                )
            }
        }
        waitForIdle()
        mainClock.advanceTimeBy(500)
        waitForIdle()

        onNodeWithText(getString(Res.string.node_restarting)).assertExists()
        onNodeWithText(getString(Res.string.connect)).assertDoesNotExist()
        onNodeWithText(getString(Res.string.stop_connecting)).assertExists()
    }

    // Guards the regular failed-connect recovery card, which still offers Connect (unchanged behavior).
    @Test
    fun `a failed link still offers Connect and names its cause`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                ConnectingDeviceInfo(
                    deviceName = "Field radio",
                    deviceAddress = "D6:46:B0:62:42:12",
                    selectionKey = "D6:46:B0:62:42:12",
                    connectionState = ConnectionState.Failed(outOfRange),
                    isBluetooth = true,
                    onClickDisconnect = {},
                )
            }
        }
        waitForIdle()

        onNodeWithText(getString(Res.string.connection_failed)).assertExists()
        onNodeWithText(getString(Res.string.connection_failure_out_of_range)).assertExists()
        onNodeWithText(getString(Res.string.connection_stopped_retrying_select)).assertExists()
        onNodeWithText(getString(Res.string.connect)).assertExists()
        onNodeWithText(getString(Res.string.disconnect)).assertExists()
    }

    // Guards reconnect in-progress presentation with Stop Connecting (unchanged behavior).
    @Test
    fun `a reconnecting link stays in progress with Stop Connecting`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                ConnectingDeviceInfo(
                    deviceName = "Field radio",
                    deviceAddress = "D6:46:B0:62:42:12",
                    selectionKey = "D6:46:B0:62:42:12",
                    connectionState = ConnectionState.Reconnecting(outOfRange, attempt = 1),
                    onClickDisconnect = {},
                )
            }
        }
        waitForIdle()

        onNodeWithText(getString(Res.string.reconnecting)).assertExists()
        onNodeWithText(getString(Res.string.connect)).assertDoesNotExist()
        onNodeWithText(getString(Res.string.stop_connecting)).assertExists()
    }

    @Test
    fun `pending link activation keeps Connect non-actionable while startup prepares the radio`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                ConnectingDeviceInfo(
                    deviceName = "Field radio",
                    deviceAddress = "D6:46:B0:62:42:12",
                    selectionKey = "D6:46:B0:62:42:12",
                    connectionState = ConnectionState.Disconnected,
                    linkActivation = LinkActivation.Pending,
                    onClickDisconnect = {},
                )
            }
        }
        waitForIdle()
        mainClock.advanceTimeBy(500)
        waitForIdle()

        onNodeWithText(getString(Res.string.connect)).assertDoesNotExist()
        onNodeWithText(getString(Res.string.connection_stopped_retrying_select)).assertDoesNotExist()
        onNodeWithText(getString(Res.string.connection_phase_connecting)).assertExists()
        onNodeWithText(getString(Res.string.stop_connecting)).assertExists()
    }

    @Test
    fun `failed link activation surfaces the failure without offering Connect`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                ConnectingDeviceInfo(
                    deviceName = "Field radio",
                    deviceAddress = "D6:46:B0:62:42:12",
                    selectionKey = "D6:46:B0:62:42:12",
                    connectionState = ConnectionState.Disconnected,
                    linkActivation = LinkActivation.Failed,
                    onClickDisconnect = {},
                )
            }
        }
        waitForIdle()
        mainClock.advanceTimeBy(500)
        waitForIdle()

        onNodeWithText(getString(Res.string.connection_failed)).assertExists()
        onNodeWithText(getString(Res.string.connection_failure_unknown)).assertExists()
        onNodeWithText(getString(Res.string.connect)).assertDoesNotExist()
        onNodeWithText(getString(Res.string.disconnect)).assertExists()
        onNodeWithText(getString(Res.string.stop_connecting)).assertDoesNotExist()
    }
}
