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
package org.meshtastic.feature.node.domain.usecase

import app.cash.turbine.test
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.model.Node
import org.meshtastic.core.testing.device.FakeDeviceHardwareRepository
import org.meshtastic.core.testing.device.FakeDeviceLinkRepository
import org.meshtastic.core.testing.device.FakeDeviceModelRepository
import org.meshtastic.core.testing.device.FakeFirmwareReleaseRepository
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.packet.FakeMeshLogRepository
import org.meshtastic.core.testing.platform.FakeLocaleUnitsProvider
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.feature.node.detail.FakeNodeRequestActions
import org.meshtastic.feature.node.model.SecondaryChannel
import org.meshtastic.feature.node.model.enabledSecondaryChannels
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config.LoRaConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SecondaryChannelsUseCaseTest {

    private val nodeRepository =
        FakeNodeRepository().apply {
            setOurNode(Node(num = OUR_NODE))
            setNodes(listOf(Node(num = OUR_NODE), Node(num = NODE_X)))
        }
    private val radioConfigRepository = FakeRadioConfigRepository()

    private val useCase =
        CommonGetNodeDetailsUseCase(
            nodeRepository = nodeRepository,
            meshLogRepository = FakeMeshLogRepository(),
            radioConfigRepository = radioConfigRepository,
            deviceHardwareRepository = FakeDeviceHardwareRepository(),
            deviceLinkRepository = FakeDeviceLinkRepository(),
            deviceModelRepository = FakeDeviceModelRepository(),
            firmwareReleaseRepository = FakeFirmwareReleaseRepository(),
            nodeRequestActions = FakeNodeRequestActions(),
            localeUnitsProvider = FakeLocaleUnitsProvider(),
            eventFirmwareRepository = FixedEventFirmwareRepository(),
        )

    private fun channelSettings(name: String = "", psk: ByteArray = ByteArray(0)): ChannelSettings =
        ChannelSettings.Builder()
            .also { wb ->
                wb.name = name
                wb.psk = psk.toByteString()
            }
            .build()

    @Test
    fun `only primary channel yields empty secondary channel list`() {
        val channelSet =
            ChannelSet.Builder()
                .also { wb -> wb.settings = listOf(channelSettings(name = "Primary", psk = byteArrayOf(1))) }
                .build()

        assertTrue(channelSet.enabledSecondaryChannels().isEmpty())
    }

    @Test
    fun `enabled secondary channels exclude primary and placeholder gaps and resolve blank names`() = runTest {
        val lora =
            LoRaConfig.Builder()
                .also { wb ->
                    wb.use_preset = true
                    wb.modem_preset = LoRaConfig.ModemPreset.MEDIUM_FAST
                }
                .build()
        val channelSet =
            ChannelSet.Builder()
                .also { wb ->
                    wb.lora_config = lora
                    wb.settings =
                        listOf(
                            channelSettings(name = "Primary", psk = byteArrayOf(1)),
                            channelSettings(name = "Ops", psk = byteArrayOf(2)),
                            channelSettings(), // padded placeholder gap at index 2
                            channelSettings(name = "", psk = byteArrayOf(3)), // unnamed enabled secondary at index 3
                        )
                }
                .build()
        radioConfigRepository.setChannelSet(channelSet)

        val expected =
            listOf(
                SecondaryChannel(index = 1, name = "Ops"),
                SecondaryChannel(index = 3, name = "MediumFast"),
            )
        val state = useCase(NODE_X).first { it.secondaryChannels.isNotEmpty() }

        assertEquals(expected, state.secondaryChannels)
        assertEquals(expected, state.metricsState.secondaryChannels)
    }

    @Test
    fun `disabling a secondary channel updates secondaryChannels live`() = runTest {
        val initial =
            ChannelSet.Builder()
                .also { wb ->
                    wb.settings =
                        listOf(
                            channelSettings(name = "Primary", psk = byteArrayOf(1)),
                            channelSettings(name = "Ops", psk = byteArrayOf(2)),
                            channelSettings(name = "Backup", psk = byteArrayOf(3)),
                        )
                }
                .build()
        radioConfigRepository.setChannelSet(initial)

        useCase(NODE_X).test {
            var current = awaitItem()
            while (current.secondaryChannels.size != 2) {
                current = awaitItem()
            }
            assertEquals(
                listOf(SecondaryChannel(index = 1, name = "Ops"), SecondaryChannel(index = 2, name = "Backup")),
                current.secondaryChannels,
            )

            // Disable slot 1 by replacing it with a blank placeholder.
            radioConfigRepository.setChannelSet(
                initial
                    .newBuilder()
                    .also { wb ->
                        wb.settings =
                            listOf(
                                channelSettings(name = "Primary", psk = byteArrayOf(1)),
                                channelSettings(),
                                channelSettings(name = "Backup", psk = byteArrayOf(3)),
                            )
                    }
                    .build(),
            )

            var updated = awaitItem()
            while (updated.secondaryChannels.size != 1) {
                updated = awaitItem()
            }
            val expected = listOf(SecondaryChannel(index = 2, name = "Backup"))
            assertEquals(expected, updated.secondaryChannels)
            assertEquals(expected, updated.metricsState.secondaryChannels)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private companion object {
        const val OUR_NODE = 1
        const val NODE_X = 2
    }
}
