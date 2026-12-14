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
import kotlinx.coroutines.test.runCurrent
import org.meshtastic.core.model.Node
import org.meshtastic.core.repository.AdminController
import org.meshtastic.feature.settings.radio.component.loRaBandwidthSelection
import org.meshtastic.proto.Config
import org.meshtastic.proto.User
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RadioConfigViewModelDestinationTest : RadioConfigViewModelTestBase() {
    @Test
    fun `destNum from SavedStateHandle resolves destNode`() = runTest {
        val node = Node(num = 456, user = User.Builder().also { wb -> wb.id = "!456" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel(destNum = 456)
        assertEquals(456, viewModel.destNode.value?.num)
    }

    @Test
    fun `local destination exposes its PlatformIO target`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        nodeRepository.setNodes(listOf(localNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100, pioEnv = "tlora-v2-1-1_8"))

        val localVm = createViewModel(destNum = 100)
        runCurrent()

        assertTrue(localVm.radioConfigState.value.isLocal)
        assertEquals("tlora-v2-1-1_8", localVm.radioConfigState.value.pioEnv)
    }

    @Test
    fun `local destination updates its PlatformIO target when identity is unchanged`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        nodeRepository.setNodes(listOf(localNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100, pioEnv = "tlora-t3s3-v1"))
        val localVm = createViewModel(destNum = 100)
        runCurrent()

        val beforeReflash =
            loRaBandwidthSelection(
                storedValue = 800,
                region = Config.LoRaConfig.RegionCode.LORA_24,
                hwModel = null,
                pioEnv = localVm.radioConfigState.value.pioEnv,
            )
        assertFalse(beforeReflash.options.orEmpty().any { it.wireValue == 1600 })

        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100, pioEnv = "my-esp32s3-diy-oled"))
        runCurrent()

        val afterReflash =
            loRaBandwidthSelection(
                storedValue = 800,
                region = Config.LoRaConfig.RegionCode.LORA_24,
                hwModel = null,
                pioEnv = localVm.radioConfigState.value.pioEnv,
            )
        assertTrue(localVm.radioConfigState.value.isLocal)
        assertEquals("my-esp32s3-diy-oled", localVm.radioConfigState.value.pioEnv)
        assertTrue(afterReflash.options.orEmpty().any { it.wireValue == 1600 })
    }

    @Test
    fun `remote destination never inherits gateway PlatformIO target`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode = Node(num = 456, user = User.Builder().also { wb -> wb.id = "!456" }.build())
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100, pioEnv = "tlora-v2-1-1_8"))

        val remoteVm = createViewModel(destNum = 456)
        runCurrent()

        assertFalse(remoteVm.radioConfigState.value.isLocal)
        assertNull(remoteVm.radioConfigState.value.pioEnv)
    }

    @Test
    fun `localIsLicensed tracks the destination node's is_licensed flag`() = runTest {
        val node =
            Node(
                num = 123,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!123"
                        wb.is_licensed = true
                    }
                    .build(),
            )
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()
        runCurrent()

        assertTrue(viewModel.radioConfigState.value.localIsLicensed)
    }

    // Regression: a session opened on the connected node by number kept addressing the old number after a renumber.
    @Test
    fun `a session opened on the connected node by number follows it through a renumber`() = runTest {
        nodeRepository.setNodes(listOf(nodeNumbered(100)))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100, deviceId = "0a1b2c"))
        viewModel = createViewModel(destNum = 100)
        runCurrent()

        nodeRepository.setNodes(listOf(nodeNumbered(200)))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 200, deviceId = "0a1b2c"))
        runCurrent()
        val user = User.Builder().also { wb -> wb.long_name = "Base" }.build()
        viewModel.saveUserConfig(user)
        runCurrent()

        assertContains(adminController.callsTo(AdminController::setOwner), listOf(200, user))
    }

    // Regression: another radio's node can still be reached as a remote, so its number must not be dropped.
    @Test
    fun `a session on a node number keeps it when a different radio connects`() = runTest {
        nodeRepository.setNodes(listOf(nodeNumbered(100)))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100, deviceId = "0a1b2c"))
        viewModel = createViewModel(destNum = 100)
        runCurrent()

        // The new radio's node comes first, where a session with no number would find it.
        nodeRepository.setNodes(listOf(nodeNumbered(200), nodeNumbered(100)))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 200, deviceId = "ffee00"))
        runCurrent()
        val user = User.Builder().also { wb -> wb.long_name = "Base" }.build()
        viewModel.saveUserConfig(user)
        runCurrent()

        assertContains(adminController.callsTo(AdminController::setOwner), listOf(100, user))
    }
}
