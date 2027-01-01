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
import org.meshtastic.core.repository.LinkAdmissionState
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.connect
import org.meshtastic.core.resources.connection_failure_bluetooth_unavailable
import org.meshtastic.core.resources.connection_stopped_retrying_select
import org.meshtastic.core.resources.connection_waiting_to_resume
import org.meshtastic.core.resources.disconnect
import org.meshtastic.core.resources.getString
import org.meshtastic.core.resources.node_restarting
import org.meshtastic.core.resources.not_connected
import org.meshtastic.core.resources.stop_connecting
import org.meshtastic.sdk.ConnectionState
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The card keeps a connect the service holds in its in-progress shape, and a stopped admission still offers Connect.
 */
@OptIn(ExperimentalTestApi::class)
class ConnectingDeviceInfoPendingTest {

    @Test
    fun `a held connect shows the waiting shape with Stop and never Connect`() = runComposeUiTest {
        var cancellations = 0
        var connects = 0
        setContent {
            MaterialTheme {
                ConnectingDeviceInfo(
                    deviceName = "Field radio",
                    deviceAddress = "D6:46:B0:62:42:12",
                    selectionKey = "D6:46:B0:62:42:12",
                    connectionState = ConnectionState.Disconnected,
                    connectPending = true,
                    onClickDisconnect = { cancellations++ },
                    onClickConnect = { connects++ },
                )
            }
        }
        waitForIdle()
        mainClock.advanceTimeBy(500)
        waitForIdle()

        onNodeWithText(getString(Res.string.connection_waiting_to_resume)).assertExists()
        onNodeWithText(getString(Res.string.connect)).assertDoesNotExist()
        onNodeWithText(getString(Res.string.connection_stopped_retrying_select)).assertDoesNotExist()
        onNodeWithText(getString(Res.string.stop_connecting)).performClick()

        assertEquals(1, cancellations, "Stop Connecting cancels the held connect exactly once")
        assertEquals(0, connects)
    }

    @Test
    fun `a stop ends the wait and offers Connect once settled`() = runComposeUiTest {
        var pending by mutableStateOf(true)
        setContent {
            MaterialTheme {
                ConnectingDeviceInfo(
                    deviceName = "Field radio",
                    deviceAddress = "D6:46:B0:62:42:12",
                    selectionKey = "D6:46:B0:62:42:12",
                    connectionState = ConnectionState.Disconnected,
                    connectPending = pending,
                    onClickDisconnect = {},
                )
            }
        }
        waitForIdle()

        onNodeWithText(getString(Res.string.connection_waiting_to_resume)).assertExists()
        onNodeWithText(getString(Res.string.connect)).assertDoesNotExist()

        pending = false
        waitForIdle()
        mainClock.advanceTimeBy(500)
        waitForIdle()

        onNodeWithText(getString(Res.string.connection_waiting_to_resume)).assertDoesNotExist()
        onNodeWithText(getString(Res.string.not_connected)).assertExists()
        onNodeWithText(getString(Res.string.connect)).assertExists()
        onNodeWithText(getString(Res.string.stop_connecting)).assertDoesNotExist()
    }

    @Test
    fun `a held connect with the adapter off keeps its cancellation action on the adapter off card`() =
        runComposeUiTest {
            val address = "xD6:46:B0:62:42:12"
            var disconnects = 0
            setContent {
                MaterialTheme {
                    ConnectingDeviceInfo(
                        deviceName = "Field radio",
                        deviceAddress = address.drop(1),
                        selectionKey = address,
                        connectionState = ConnectionState.Disconnected,
                        isBluetooth = true,
                        linkActivation =
                        LinkAdmissionState.Ready(address).activationFor(address, address, bluetoothDisabled = true),
                        connectPending = true,
                        onClickDisconnect = { disconnects++ },
                        onClickConnect = {},
                    )
                }
            }
            waitForIdle()
            mainClock.advanceTimeBy(500)
            waitForIdle()

            onNodeWithText(getString(Res.string.connection_failure_bluetooth_unavailable)).assertExists()
            onNodeWithText(getString(Res.string.connection_waiting_to_resume)).assertDoesNotExist()
            onNodeWithText(getString(Res.string.connection_stopped_retrying_select)).assertDoesNotExist()
            onNodeWithText(getString(Res.string.connect)).assertDoesNotExist()
            onNodeWithText(getString(Res.string.disconnect)).performClick()
            assertEquals(1, disconnects)
        }

    @Test
    fun `with the adapter off the adapter off card names its state even while a restart is expected`() =
        runComposeUiTest {
            val address = "xD6:46:B0:62:42:12"
            setContent {
                MaterialTheme {
                    ConnectingDeviceInfo(
                        deviceName = "Field radio",
                        deviceAddress = address.drop(1),
                        selectionKey = address,
                        connectionState = ConnectionState.Disconnected,
                        restartExpected = true,
                        isBluetooth = true,
                        linkActivation =
                        LinkAdmissionState.Ready(address).activationFor(address, address, bluetoothDisabled = true),
                        connectPending = true,
                        onClickDisconnect = {},
                    )
                }
            }
            waitForIdle()
            mainClock.advanceTimeBy(500)
            waitForIdle()

            onNodeWithText(getString(Res.string.connection_failure_bluetooth_unavailable)).assertExists()
            onNodeWithText(getString(Res.string.node_restarting)).assertDoesNotExist()
            onNodeWithText(getString(Res.string.connection_waiting_to_resume)).assertDoesNotExist()
            onNodeWithText(getString(Res.string.connect)).assertDoesNotExist()
            onNodeWithText(getString(Res.string.disconnect)).assertExists()
        }

    @Test
    fun `a stopped selection offers Connect once the adapter returns`() = runComposeUiTest {
        val address = "xD6:46:B0:62:42:12"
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
                    linkActivation = LinkAdmissionState.Stopped.activationFor(address, address, bluetoothOff),
                    onClickDisconnect = {},
                    onClickConnect = { connects++ },
                )
            }
        }
        waitForIdle()
        mainClock.advanceTimeBy(500)
        waitForIdle()

        onNodeWithText(getString(Res.string.connection_failure_bluetooth_unavailable)).assertExists()
        onNodeWithText(getString(Res.string.connect)).assertDoesNotExist()

        bluetoothOff = false
        waitForIdle()
        mainClock.advanceTimeBy(500)
        waitForIdle()

        onNodeWithText(getString(Res.string.connection_failure_bluetooth_unavailable)).assertDoesNotExist()
        onNodeWithText(getString(Res.string.connect)).performClick()
        assertEquals(1, connects)
        onNodeWithText(getString(Res.string.stop_connecting)).assertDoesNotExist()
    }

    @Test
    fun `a stopped admission cannot hide Connect behind a held connect`() = runComposeUiTest {
        val address = "xD6:46:B0:62:42:12"
        val admission = LinkAdmissionState.Stopped
        var connects = 0
        setContent {
            MaterialTheme {
                ConnectingDeviceInfo(
                    deviceName = "Field radio",
                    deviceAddress = address.drop(1),
                    selectionKey = address,
                    connectionState = ConnectionState.Disconnected,
                    isBluetooth = true,
                    linkActivation = admission.activationFor(address, null, bluetoothDisabled = false),
                    connectPending = true,
                    linkAdmission = admission,
                    onClickDisconnect = {},
                    onClickConnect = { connects++ },
                )
            }
        }
        waitForIdle()
        mainClock.advanceTimeBy(500)
        waitForIdle()

        onNodeWithText(getString(Res.string.connection_waiting_to_resume)).assertDoesNotExist()
        onNodeWithText(getString(Res.string.connection_stopped_retrying_select)).assertExists()
        onNodeWithText(getString(Res.string.connect)).performClick()
        assertEquals(1, connects)
        onNodeWithText(getString(Res.string.stop_connecting)).assertDoesNotExist()
        onNodeWithText(getString(Res.string.disconnect)).assertExists()
    }

    @Test
    fun `a hold under ready admission keeps the waiting shape`() = runComposeUiTest {
        val address = "xD6:46:B0:62:42:12"
        val admission = LinkAdmissionState.Ready(address)
        setContent {
            MaterialTheme {
                ConnectingDeviceInfo(
                    deviceName = "Field radio",
                    deviceAddress = address.drop(1),
                    selectionKey = address,
                    connectionState = ConnectionState.Disconnected,
                    isBluetooth = true,
                    linkActivation = admission.activationFor(address, address, bluetoothDisabled = false),
                    connectPending = true,
                    linkAdmission = admission,
                    onClickDisconnect = {},
                    onClickConnect = {},
                )
            }
        }
        waitForIdle()
        mainClock.advanceTimeBy(500)
        waitForIdle()

        onNodeWithText(getString(Res.string.connection_waiting_to_resume)).assertExists()
        onNodeWithText(getString(Res.string.connect)).assertDoesNotExist()
        onNodeWithText(getString(Res.string.connection_stopped_retrying_select)).assertDoesNotExist()
        onNodeWithText(getString(Res.string.stop_connecting)).assertExists()
    }
}
