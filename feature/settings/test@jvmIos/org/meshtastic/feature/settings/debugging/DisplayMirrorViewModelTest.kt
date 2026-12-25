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
package org.meshtastic.feature.settings.debugging

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.Node
import org.meshtastic.core.repository.DeviceModelRepository
import org.meshtastic.core.repository.DisplayMirrorManager
import org.meshtastic.core.testing.device.FakeDeviceHardwareRepository
import org.meshtastic.core.testing.device.FakeDeviceModelRepository
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.core.ui.input.INPUT_DOWN
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.DisplayFrame
import org.meshtastic.proto.DisplayInfo
import org.meshtastic.proto.DisplayPalette
import org.meshtastic.proto.HardwareModel
import org.meshtastic.proto.User
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.DisplayImage
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DisplayMirrorViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val radioController = FakeRadioController()
    private val nodeRepository = FakeNodeRepository()
    private val radioConfigRepository = FakeRadioConfigRepository()
    private val mirrorManager = SettableMirrorManager()
    private val deviceHardwareRepository = FakeDeviceHardwareRepository()
    private val deviceModelRepository = FakeDeviceModelRepository()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        radioController.setConnectionState(ConnectionState.Connected)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(models: DeviceModelRepository = deviceModelRepository) = DisplayMirrorViewModel(
        displayMirrorManager = mirrorManager,
        connectionStateProvider = radioController,
        nodeRepository = nodeRepository,
        adminController = radioController,
        radioConfigRepository = radioConfigRepository,
        deviceHardwareRepository = deviceHardwareRepository,
        deviceModelRepository = models,
        dispatchers = CoroutineDispatchers(testDispatcher, testDispatcher, testDispatcher),
    )

    private fun glbWithScreen(screen: String): ByteArray {
        val text = """{"asset":{"version":"2.0","extras":{"screen":"$screen"}}}""".encodeToByteArray()
        val body = text + ByteArray((4 - text.size % 4) % 4) { ' '.code.toByte() }
        val header = ByteArray(20)
        fun put(offset: Int, value: Int) = repeat(4) { header[offset + it] = (value ushr (8 * it)).toByte() }
        put(0, 0x46546C67)
        put(4, 2)
        put(8, header.size + body.size)
        put(12, body.size)
        put(16, 0x4E4F534A)
        return header + body
    }

    @Test
    fun `a signature 0 frame is drawn in the connected device model's colors`() = runTest(testDispatcher) {
        deviceHardwareRepository.setHardwareForModel(
            HardwareModel.TBEAM.value,
            DeviceHardware(images = listOf("tbeam.svg", "tbeam-case.svg")),
        )
        deviceModelRepository.models["tbeam-case.svg"] = glbWithScreen("panel=eink on=#000000 off=#cbcccb")
        nodeRepository.setOurNode(
            Node(
                num = 1,
                user = User.Builder().also { it.hw_model = HardwareModel.TBEAM }.build(),
                metadata =
                DeviceMetadata.Builder().also { wb -> wb.display = DisplayInfo.Builder().build() }.build(),
            ),
        )
        val viewModel = viewModel()
        backgroundScope.launch { viewModel.renderedFrame.collect {} }
        mirrorManager.frames.value =
            DisplayImage(8, 8, DisplayFrame.Format.MONO_VLSB, 1, 0, ByteArray(8) { 0x01 }.toByteString())

        val pixels = IntArray(64)
        assertNotNull(viewModel.renderedFrame.value).readPixels(pixels, width = 8, height = 8)

        assertEquals(0xFF000000.toInt(), pixels[0])
        assertEquals(0xFFCBCCCB.toInt(), pixels[8])
    }

    @Test
    fun `a frame is drawn while the model is still downloading`() = runTest(testDispatcher) {
        deviceHardwareRepository.setHardwareForModel(
            HardwareModel.TBEAM.value,
            DeviceHardware(images = listOf("tbeam.svg", "tbeam-case.svg")),
        )
        nodeRepository.setOurNode(
            Node(num = 1, user = User.Builder().also { it.hw_model = HardwareModel.TBEAM }.build()),
        )
        val download = CompletableDeferred<ByteArray?>()
        val viewModel =
            viewModel(
                object : DeviceModelRepository {
                    override suspend fun hasModel(imageFile: String) = true

                    override suspend fun getModel(imageFile: String) = download.await()
                },
            )
        backgroundScope.launch { viewModel.renderedFrame.collect {} }
        mirrorManager.frames.value =
            DisplayImage(8, 8, DisplayFrame.Format.MONO_VLSB, 1, 0, ByteArray(8) { 0x01 }.toByteString())

        val pixels = IntArray(64)
        assertNotNull(viewModel.renderedFrame.value).readPixels(pixels, width = 8, height = 8)
        assertEquals(0xFFFFFFFF.toInt(), pixels[0])

        download.complete(glbWithScreen("panel=eink on=#000000 off=#cbcccb"))
        assertNotNull(viewModel.renderedFrame.value).readPixels(pixels, width = 8, height = 8)
        assertEquals(0xFF000000.toInt(), pixels[0])
    }

    private fun ourNode(display: DisplayInfo?) =
        Node(num = 1, metadata = DeviceMetadata.Builder().also { wb -> wb.display = display }.build())

    @Test
    fun `firmware without display info cannot arm the mirror or request a frame`() {
        nodeRepository.setOurNode(ourNode(display = null))
        val viewModel = viewModel()
        assertFalse(viewModel.supported.value)

        viewModel.setMirror(true)
        viewModel.requestFrame()

        assertTrue(radioController.displayMirrorCalls.isEmpty())
        assertEquals(0, radioController.displayFrameRequests)
        assertFalse(viewModel.mirroring.value)
    }

    @Test
    fun `firmware with display info arms the mirror and requests frames`() {
        nodeRepository.setOurNode(ourNode(display = DisplayInfo.Builder().build()))
        val viewModel = viewModel()
        assertTrue(viewModel.supported.value)

        viewModel.setMirror(true)
        viewModel.requestFrame()

        assertEquals(listOf(true), radioController.displayMirrorCalls)
        assertEquals(1, radioController.displayFrameRequests)
        assertTrue(viewModel.mirroring.value)
    }

    @Test
    fun `keys still reach firmware without display info`() {
        nodeRepository.setOurNode(ourNode(display = null))
        val viewModel = viewModel()

        viewModel.sendKey(INPUT_DOWN)

        assertEquals(listOf(INPUT_DOWN), radioController.inputEvents)
    }

    @Test
    fun `display info arriving after the handshake unlocks the mirror`() {
        nodeRepository.setOurNode(ourNode(display = null))
        val viewModel = viewModel()
        assertFalse(viewModel.supported.value)

        nodeRepository.setOurNode(ourNode(display = DisplayInfo.Builder().build()))

        assertTrue(viewModel.supported.value)
    }
}

private class SettableMirrorManager : DisplayMirrorManager {
    val frames = MutableStateFlow<DisplayImage?>(null)
    override val frame: StateFlow<DisplayImage?> = frames
    override val palette: StateFlow<DisplayPalette?> = MutableStateFlow(null)

    override fun handleImage(image: DisplayImage) {
        frames.value = image
    }

    override fun handlePalette(palette: DisplayPalette) = Unit

    override fun reset() = Unit
}
