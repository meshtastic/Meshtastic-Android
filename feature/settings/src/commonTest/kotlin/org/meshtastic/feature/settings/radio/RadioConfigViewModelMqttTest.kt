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
package org.meshtastic.feature.settings.radio

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.meshtastic.core.model.MqttProbeStatus
import org.meshtastic.core.repository.AdminController
import org.meshtastic.core.testing.mqtt.FakeMqttManager
import org.meshtastic.proto.LocalModuleConfig
import org.meshtastic.proto.ModuleConfig
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RadioConfigViewModelMqttTest : RadioConfigViewModelTestBase() {
    @Test
    fun `probeMqttConnection updates status for success`() = runTest {
        mqttManager.onProbe = {
            delay(1)
            MqttProbeStatus.Success(serverInfo = "client=test")
        }

        viewModel.probeMqttConnection("mqtt.example.com", true, "user", "pass")

        assertEquals(MqttProbeStatus.Probing, viewModel.mqttProbeStatus.value)

        advanceTimeBy(1)
        runCurrent()

        assertEquals(MqttProbeStatus.Success(serverInfo = "client=test"), viewModel.mqttProbeStatus.value)
        assertContains(mqttManager.probes, FakeMqttManager.Probe("mqtt.example.com", true, "user", "pass"))
    }

    @Test
    fun `probeMqttConnection updates status for timeout`() = runTest {
        mqttManager.probeStatus = MqttProbeStatus.Timeout(5_000)

        viewModel.probeMqttConnection("mqtt.example.com", false, null, null)
        runCurrent()

        assertEquals(MqttProbeStatus.Timeout(5_000), viewModel.mqttProbeStatus.value)
        assertContains(mqttManager.probes, FakeMqttManager.Probe("mqtt.example.com", false, null, null))
    }

    @Test
    fun `probeMqttConnection converts thrown exception to other status`() = runTest {
        mqttManager.onProbe = { throw IllegalStateException("boom") }

        viewModel.probeMqttConnection("mqtt.example.com", true, null, null)
        runCurrent()

        assertEquals(MqttProbeStatus.Other(message = "boom"), viewModel.mqttProbeStatus.value)
        assertContains(mqttManager.probes, FakeMqttManager.Probe("mqtt.example.com", true, null, null))
    }

    @Test
    fun `setMqttProxyActive false stops the proxy without touching device config`() = runTest {
        viewModel.setMqttProxyActive(false)

        assertTrue(mqttManager.stopCount > 0)
        // Phone-local cut must not issue any device config read/write.
        assertEquals(0, adminController.callsTo(AdminController::setModuleConfig).size)
    }

    @Test
    fun `setMqttProxyActive true restarts proxy using current device module config`() = runTest {
        radioConfigRepository.setLocalModuleConfigDirect(
            LocalModuleConfig.Builder()
                .also { wb ->
                    wb.mqtt =
                        org.meshtastic.proto.ModuleConfig.MQTTConfig.Builder()
                            .also { wb ->
                                wb.enabled = true
                                wb.proxy_to_client_enabled = true
                            }
                            .build()
                }
                .build(),
        )
        viewModel = createViewModel()
        runCurrent()

        viewModel.setMqttProxyActive(true)

        assertContains(mqttManager.proxyStarts, FakeMqttManager.ProxyStart(true, true))
        assertEquals(0, adminController.callsTo(AdminController::setModuleConfig).size)
    }

    @Test
    fun `setMqttProxyActive true is a no-op start when device MQTT is disabled`() = runTest {
        radioConfigRepository.setLocalModuleConfigDirect(LocalModuleConfig.Builder().build())
        viewModel = createViewModel()
        runCurrent()

        viewModel.setMqttProxyActive(true)

        // The manager is still asked to start, but with both flags false it does nothing (its own guard).
        assertContains(mqttManager.proxyStarts, FakeMqttManager.ProxyStart(false, false))
    }

    @Test
    fun `clearMqttProbeStatus resets probe state`() = runTest {
        mqttManager.onProbe = {
            delay(1)
            MqttProbeStatus.Success(serverInfo = "client=test")
        }

        viewModel.probeMqttConnection("mqtt.example.com", false, null, null)
        assertEquals(MqttProbeStatus.Probing, viewModel.mqttProbeStatus.value)

        viewModel.clearMqttProbeStatus()
        assertEquals(null, viewModel.mqttProbeStatus.value)

        advanceTimeBy(1)
        runCurrent()

        assertEquals(null, viewModel.mqttProbeStatus.value)
    }
}
