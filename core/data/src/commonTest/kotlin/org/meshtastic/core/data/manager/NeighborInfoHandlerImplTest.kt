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
package org.meshtastic.core.data.manager

import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.matcher.capture.capture
import dev.mokkery.mock
import kotlinx.coroutines.flow.MutableStateFlow
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.model.Node
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.core.testing.FakeNodeRepository
import org.meshtastic.core.testing.FakeServiceRepository
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.Neighbor
import org.meshtastic.proto.NeighborInfo
import org.meshtastic.proto.User
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NeighborInfoHandlerImplTest {

    private val serviceRepository = FakeServiceRepository()
    private val nodeRepository = FakeNodeRepository()

    private lateinit var handler: NeighborInfoHandlerImpl

    private val myNodeNum = 12345

    @BeforeTest
    fun setUp() {
        handler = NeighborInfoHandlerImpl(serviceRepository, nodeRepository)
    }

    @Test
    fun `handleNeighborInfo sets response on serviceRepository`() {
        val ni =
            NeighborInfo.Builder()
                .also { wb ->
                    wb.node_id = myNodeNum
                    wb.neighbors =
                        listOf(
                            Neighbor.Builder()
                                .also { wb ->
                                    wb.node_id = 100
                                    wb.snr = 5.5f
                                }
                                .build(),
                            Neighbor.Builder()
                                .also { wb ->
                                    wb.node_id = 200
                                    wb.snr = -2.0f
                                }
                                .build(),
                        )
                }
                .build()
        val packet = createPacketWithNeighborInfo(from = myNodeNum, ni = ni)

        nodeRepository.setNodes(
            listOf(
                Node(num = 100, user = user("Alice", "AL")),
                Node(num = 200, user = user("Bob", "BO")),
                Node(num = myNodeNum, user = user("Me", "ME")),
            ),
        )

        handler.handleNeighborInfo(packet)

        assertNotNull(serviceRepository.neighborInfoResponse.value)
    }

    @Test
    fun `handleNeighborInfo names a neighbor by its local display name`() {
        // Kept on mocks: asserts call count (exactly one setNeighborInfoResponse), which the fake's StateFlow cannot.
        val mockServiceRepository = mock<ServiceRepository>(MockMode.autofill)
        val mockNodeRepository = mock<NodeRepository>(MockMode.autofill)
        every { mockNodeRepository.nodeDBbyNum } returns
            MutableStateFlow(mapOf(100 to Node(num = 100, displayName = "Nickname")))
        every { mockNodeRepository.getUser(any<Int>()) } returns user("Alice", "AL")
        val responses = mutableListOf<String?>()
        every { mockServiceRepository.setNeighborInfoResponse(capture(responses)) } returns Unit
        val mockedHandler = NeighborInfoHandlerImpl(mockServiceRepository, mockNodeRepository)
        val ni =
            NeighborInfo.Builder()
                .also { wb ->
                    wb.node_id = myNodeNum
                    wb.neighbors = listOf(Neighbor.Builder().also { nb -> nb.node_id = 100 }.build())
                }
                .build()

        mockedHandler.handleNeighborInfo(createPacketWithNeighborInfo(from = myNodeNum, ni = ni))

        assertTrue(responses.single().orEmpty().contains("Nickname (AL)"))
        assertFalse(responses.single().orEmpty().contains("Alice (AL)"))
    }

    @Test
    fun `handleNeighborInfo ignores packet with null decoded`() {
        val packet = MeshPacket.Builder().also { wb -> wb.from = myNodeNum }.build()
        handler.handleNeighborInfo(packet)
        assertNull(serviceRepository.neighborInfoResponse.value)
    }

    @Test
    fun `recordStartTime and handleNeighborInfo includes duration`() {
        val requestId = 42
        val ni =
            NeighborInfo.Builder()
                .also { wb ->
                    wb.node_id = myNodeNum
                    wb.neighbors =
                        listOf(
                            Neighbor.Builder()
                                .also { wb ->
                                    wb.node_id = 100
                                    wb.snr = 1.0f
                                }
                                .build(),
                        )
                }
                .build()
        val packet = createPacketWithNeighborInfo(from = myNodeNum, ni = ni, requestId = requestId)

        nodeRepository.setNodes(
            listOf(Node(num = 100, user = user("Alice", "AL")), Node(num = myNodeNum, user = user("Me", "ME"))),
        )

        handler.recordStartTime(requestId)
        handler.handleNeighborInfo(packet)

        assertNotNull(serviceRepository.neighborInfoResponse.value)
    }

    private fun user(longName: String, shortName: String) = User.Builder()
        .also { wb ->
            wb.long_name = longName
            wb.short_name = shortName
        }
        .build()

    private fun createPacketWithNeighborInfo(from: Int, ni: NeighborInfo, requestId: Int = 0): MeshPacket {
        val encoded = NeighborInfo.ADAPTER.encode(ni).toByteString()
        return MeshPacket.Builder()
            .also { wb ->
                wb.from = from
                wb.decoded =
                    Data.Builder()
                        .also { wb ->
                            wb.payload = encoded
                            wb.request_id = requestId
                        }
                        .build()
            }
            .build()
    }
}
