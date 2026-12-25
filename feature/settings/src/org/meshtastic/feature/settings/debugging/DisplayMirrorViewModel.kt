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

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.ScreenColors
import org.meshtastic.core.model.heroImageFile
import org.meshtastic.core.repository.AdminController
import org.meshtastic.core.repository.ConnectionStateProvider
import org.meshtastic.core.repository.DeviceHardwareRepository
import org.meshtastic.core.repository.DeviceModelRepository
import org.meshtastic.core.repository.DisplayMirrorManager
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.ui.input.INPUT_ANYKEY
import org.meshtastic.core.ui.viewmodel.stateInWhileSubscribed
import org.meshtastic.proto.DisplayInfo
import org.meshtastic.proto.DisplayPalette
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.DisplayImage

@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
class DisplayMirrorViewModel(
    private val displayMirrorManager: DisplayMirrorManager,
    connectionStateProvider: ConnectionStateProvider,
    nodeRepository: NodeRepository,
    private val adminController: AdminController,
    radioConfigRepository: RadioConfigRepository,
    deviceHardwareRepository: DeviceHardwareRepository,
    deviceModelRepository: DeviceModelRepository,
    private val dispatchers: CoroutineDispatchers,
) : ViewModel() {

    val frame: StateFlow<DisplayImage?> = displayMirrorManager.frame

    val palette: StateFlow<DisplayPalette?> = displayMirrorManager.palette

    /** The connected device's panel colors from its 3D model; null until fetched or when the model declares none. */
    private val modelColors: Flow<ScreenColors?> =
        combine(nodeRepository.ourNodeInfo, nodeRepository.myNodeInfo) { node, myInfo ->
            node?.user?.hw_model?.value?.let { it to myInfo?.pioEnv }
        }
            .distinctUntilChanged()
            .flatMapLatest { key ->
                if (key == null) {
                    flowOf(null)
                } else {
                    deviceHardwareRepository
                        .observeDeviceHardware(key.first, key.second)
                        .map { hardware ->
                            hardware
                                ?.heroImageFile
                                ?.let { deviceModelRepository.getModel(it) }
                                ?.let { glb ->
                                    withContext(dispatchers.default) { ScreenColors.fromGlb(glb) }
                                }
                        }
                        // Frames must not wait for the model download.
                        .onStart { emit(null) }
                }
            }

    /**
     * The current frame as a 1:1 bitmap, rendered off the main thread (an 800x480 frame is tens of milliseconds); the
     * last bitmap stays up while the next renders. A palette only applies when the frame references it, otherwise the
     * frame renders monochrome, in the connected device's model colors when it declares them.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val renderedFrame: StateFlow<ImageBitmap?> =
        combine(frame, palette, modelColors) { image, framePalette, colors -> Triple(image, framePalette, colors) }
            .mapLatest { (image, framePalette, colors) ->
                image?.let {
                    val activePalette = framePalette?.takeIf { p ->
                        it.paletteSignature != 0 && p.signature == it.paletteSignature
                    }
                    withContext(dispatchers.default) { renderFrame(it, activePalette, colors) }
                }
            }
            .stateInWhileSubscribed(initialValue = null)

    val connected: StateFlow<Boolean> =
        connectionStateProvider.connectionState
            .map { it is ConnectionState.Connected }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Panel description from the connect handshake; null on display-less nodes and pre-DisplayInfo firmware. */
    val displayInfo: StateFlow<DisplayInfo?> =
        nodeRepository.ourNodeInfo.map { it?.metadata?.display }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * Only firmware that can stream the display reports one in its metadata, so a missing [displayInfo] means arming
     * the mirror or asking for a frame would go unanswered. Input events predate mirroring and stay allowed.
     */
    val supported: StateFlow<Boolean> =
        displayInfo.map { it != null }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /**
     * Managed mode locks the device out of configuration, and the mirror is not a read-only view: arming it is an admin
     * write and the controls inject input. The Debug Panel route it lives on is deliberately exempt from the gate every
     * other settings route carries, so the restriction has to be enforced here.
     */
    val managed: StateFlow<Boolean> =
        radioConfigRepository.localConfigFlow
            .map { it.security?.is_managed == true }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val mirroring: StateFlow<Boolean>
        field: MutableStateFlow<Boolean> = MutableStateFlow(false)

    init {
        // A fresh mirror UI must never show a previous device's final screen as if live.
        displayMirrorManager.reset()
        // The device forgets the (non-persisted) mirror setting on disconnect/reboot;
        // mirror the reset locally so the toggle never claims a dead stream is live.
        viewModelScope.launch {
            connected.collect {
                if (!it) {
                    mirroring.value = false
                    displayMirrorManager.reset()
                }
            }
        }
        // Managed mode can arrive mid-session with a stream already live; tear it down when it does.
        viewModelScope.launch { managed.collect { if (it && mirroring.value) setMirror(false) } }
    }

    fun setMirror(enabled: Boolean) {
        // Disarming is always allowed - it is how a live stream is torn down when managed mode arrives.
        if (enabled && (managed.value || !supported.value)) return
        adminController.setDisplayMirror(enabled)
        mirroring.value = enabled
    }

    fun requestFrame() {
        if (managed.value || !supported.value) return
        adminController.requestDisplayFrame()
    }

    fun sendKey(eventCode: Int) {
        if (managed.value) return
        adminController.sendInputEvent(eventCode)
    }

    /** Forwards a typed character; the device UI receives it as a key press rather than a navigation event. */
    fun sendChar(codePoint: Int) {
        if (managed.value) return
        adminController.sendInputEvent(INPUT_ANYKEY, kbChar = codePoint)
    }

    /** Forwards a tap/long-press on the mirrored image as a device touch event with panel coordinates. */
    fun sendTouch(eventCode: Int, x: Int, y: Int) {
        if (managed.value) return
        adminController.sendInputEvent(eventCode, touchX = x, touchY = y)
    }

    /** Stops a live stream when the mirror UI goes away; safe to call redundantly. */
    fun stopMirroring() {
        if (mirroring.value) setMirror(false)
    }

    override fun onCleared() = stopMirroring()
}
