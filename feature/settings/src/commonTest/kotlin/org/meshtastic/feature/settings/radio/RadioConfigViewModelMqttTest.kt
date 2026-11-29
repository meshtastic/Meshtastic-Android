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

import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.verify
import dev.mokkery.verify.VerifyMode.Companion.exactly
import dev.mokkery.verifySuspend
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.meshtastic.core.model.MqttProbeStatus
import org.meshtastic.proto.LocalModuleConfig
import org.meshtastic.proto.ModuleConfig
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class RadioConfigViewModelMqttTest : RadioConfigViewModelTestBase() {
    @Test
    fun `probeMqttConnection updates status for success`() = runTest {
        everySuspend { mqttManager.probe("mqtt.example.com", true, "user", "pass") }
            .calls {
                delay(1)
                MqttProbeStatus.Success(serverInfo = "client=test")
            }

        viewModel.probeMqttConnection("mqtt.example.com", true, "user", "pass")

        assertEquals(MqttProbeStatus.Probing, viewModel.mqttProbeStatus.value)

        advanceTimeBy(1)
        runCurrent()

        assertEquals(MqttProbeStatus.Success(serverInfo = "client=test"), viewModel.mqttProbeStatus.value)
        verifySuspend { mqttManager.probe("mqtt.example.com", true, "user", "pass") }
    }

    @Test
    fun `probeMqttConnection updates status for timeout`() = runTest {
        everySuspend { mqttManager.probe("mqtt.example.com", false, null, null) } returns MqttProbeStatus.Timeout(5_000)

        viewModel.probeMqttConnection("mqtt.example.com", false, null, null)
        runCurrent()

        assertEquals(MqttProbeStatus.Timeout(5_000), viewModel.mqttProbeStatus.value)
        verifySuspend { mqttManager.probe("mqtt.example.com", false, null, null) }
    }

    @Test
    fun `probeMqttConnection converts thrown exception to other status`() = runTest {
        everySuspend { mqttManager.probe("mqtt.example.com", true, null, null) }
            .calls { throw IllegalStateException("boom") }

        viewModel.probeMqttConnection("mqtt.example.com", true, null, null)
        runCurrent()

        assertEquals(MqttProbeStatus.Other(message = "boom"), viewModel.mqttProbeStatus.value)
        verifySuspend { mqttManager.probe("mqtt.example.com", true, null, null) }
    }

    @Test
    fun `setMqttProxyActive false stops the proxy without touching device config`() = runTest {
        every { mqttManager.stop() } returns Unit

        viewModel.setMqttProxyActive(false)

        verify { mqttManager.stop() }
        // Phone-local cut must not issue any device config read/write.
        verifySuspend(exactly(0)) { adminController.setModuleConfig(any(), any()) }
    }

    @Test
    fun `setMqttProxyActive true restarts proxy using current device module config`() = runTest {
        every { radioConfigRepository.moduleConfigFlow } returns
            MutableStateFlow(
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
        every { mqttManager.startProxy(any(), any()) } returns Unit
        viewModel = createViewModel()
        runCurrent()

        viewModel.setMqttProxyActive(true)

        verify { mqttManager.startProxy(true, true) }
        verifySuspend(exactly(0)) { adminController.setModuleConfig(any(), any()) }
    }

    @Test
    fun `setMqttProxyActive true is a no-op start when device MQTT is disabled`() = runTest {
        every { radioConfigRepository.moduleConfigFlow } returns MutableStateFlow(LocalModuleConfig.Builder().build())
        every { mqttManager.startProxy(any(), any()) } returns Unit
        viewModel = createViewModel()
        runCurrent()

        viewModel.setMqttProxyActive(true)

        // The manager is still asked to start, but with both flags false it does nothing (its own guard).
        verify { mqttManager.startProxy(false, false) }
    }

    @Test
    fun `clearMqttProbeStatus resets probe state`() = runTest {
        everySuspend { mqttManager.probe("mqtt.example.com", false, null, null) }
            .calls {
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
