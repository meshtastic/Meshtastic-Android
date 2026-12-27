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
package org.meshtastic.feature.node.component

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.ScreenColors
import org.meshtastic.core.repository.AdminController
import org.meshtastic.core.repository.ConnectionStateProvider
import org.meshtastic.core.repository.DeviceModelRepository
import org.meshtastic.core.repository.DisplayMirrorManager
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.resources.Res
import org.meshtastic.core.ui.devicemodel.BananaForScale
import org.meshtastic.core.ui.devicemodel.GlbBounds
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.DisplayImage
import kotlin.time.Duration.Companion.seconds

sealed interface DeviceModelState {
    data object Loading : DeviceModelState

    data object Failed : DeviceModelState

    /**
     * [copyright] is the model's own notice, shown wherever the model is; [screen] is its display glass, if marked;
     * [screenColors] is the panel's ink, if the model declares it.
     */
    data class Ready(
        val imageFile: String,
        val glb: ByteArray,
        val bounds: GlbBounds,
        val copyright: String?,
        val screen: GlbBounds? = null,
        val screenColors: ScreenColors? = null,
    ) : DeviceModelState {
        override fun equals(other: Any?): Boolean =
            this === other || (other is Ready && imageFile == other.imageFile && bounds == other.bounds)

        override fun hashCode(): Int = 31 * imageFile.hashCode() + bounds.hashCode()
    }
}

/** Fetches a device's GLB and the bounds the viewer frames it with; one model at a time, the last request wins. */
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
class DeviceModelViewModel(
    private val repository: DeviceModelRepository,
    private val displayMirrorManager: DisplayMirrorManager,
    private val adminController: AdminController,
    connectionStateProvider: ConnectionStateProvider,
    nodeRepository: NodeRepository,
    radioConfigRepository: RadioConfigRepository,
    private val dispatchers: CoroutineDispatchers,
) : ViewModel() {
    private val _state = MutableStateFlow<DeviceModelState>(DeviceModelState.Loading)
    val state: StateFlow<DeviceModelState> = _state.asStateFlow()

    /** The connected device's live screen while [setMirror] has it armed. */
    val screenFrame: StateFlow<DisplayImage?> = displayMirrorManager.frame

    /**
     * Only firmware that can stream the display reports one in its metadata, so without it arming the mirror would go
     * unanswered and the model's screen would stay blank.
     */
    val supported: StateFlow<Boolean> =
        nodeRepository.ourNodeInfo
            .map { it?.metadata?.display != null }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    // Arming is an admin write, which managed mode forbids.
    private val managed: StateFlow<Boolean> =
        radioConfigRepository.localConfigFlow
            .map { it.security?.is_managed == true }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /**
     * Whether input on the live screen can reach the device: it goes to the connected device, which ignores local admin
     * in managed mode, and there is a live screen to act on only where the mirror is [supported].
     */
    val inputEnabled: StateFlow<Boolean> =
        combine(connectionStateProvider.connectionState, managed, supported) { connection, isManaged, hasDisplay ->
            connection is ConnectionState.Connected && !isManaged && hasDisplay
        }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _withBanana = MutableStateFlow<DeviceModelState.Ready?>(null)

    /** The model with the banana standing beside it while [setBanana] has it on; null while off or still building. */
    val withBanana: StateFlow<DeviceModelState.Ready?> = _withBanana.asStateFlow()

    private val _banana = MutableStateFlow<ByteArray?>(null)

    /** The banana's own model, loaded the first time it is shown, for AR to place on its own. */
    val banana: StateFlow<ByteArray?> = _banana.asStateFlow()

    private var bananaWanted = false
    private var staging: Job? = null

    private var mirroring = false
    private var wanted = false
    private var pendingDisarm: Job? = null
    private var loading: Job? = null
    private var loadedImageFile: String? = null

    init {
        // The dialog can open before the handshake has delivered the display; arm once it does.
        viewModelScope.launch { supported.collect { if (it) arm() } }
        // Firmware ends the stream with the connection, so the frame is stale once it drops and each new connection
        // has to be armed again.
        viewModelScope.launch {
            connectionStateProvider.connectionState
                .map { it is ConnectionState.Connected }
                .distinctUntilChanged()
                .collect { connected ->
                    if (mirroring && !connected) displayMirrorManager.reset()
                    mirroring = false
                    if (connected) arm()
                }
        }
    }

    fun load(imageFile: String) = loadModel(imageFile) { repository.getModel(imageFile) }

    /** Swaps in Chirpy, the mascot, bundled with the app: the viewer's easter egg. */
    fun showChirpy() = loadModel(CHIRPY_KEY) { readBundled(CHIRPY_MODEL) }

    /** Stands the bundled banana beside whichever model is shown, now and for the ones after it, or takes it away. */
    fun setBanana(shown: Boolean) {
        if (bananaWanted == shown) return
        bananaWanted = shown
        stageBanana()
    }

    private fun stageBanana() {
        val ready = _state.value as? DeviceModelState.Ready
        if (!bananaWanted || ready == null) {
            staging?.cancel()
            _withBanana.value = null
            return
        }
        if (_withBanana.value?.imageFile == ready.imageFile) return
        staging?.cancel()
        staging = viewModelScope.launch {
            val banana = _banana.value ?: readBundled(BananaForScale.MODEL)?.also { _banana.value = it }
            // Merging copies both files whole: off the main thread.
            val staged = banana?.let {
                withContext(dispatchers.default) {
                    BananaForScale.stage(ready.glb, ready.bounds, ready.copyright, it)
                }
            }
            _withBanana.value = staged?.let {
                DeviceModelState.Ready(
                    ready.imageFile,
                    it.glb,
                    BananaForScale.framing(it.bounds),
                    it.copyright,
                    ready.screen,
                    ready.screenColors,
                )
            }
        }
    }

    private fun loadModel(key: String, fetch: suspend () -> ByteArray?) {
        if (loadedImageFile == key) return
        loadedImageFile = key
        loading?.cancel()
        _state.value = DeviceModelState.Loading
        stageBanana()
        loading = viewModelScope.launch {
            val glb = fetch()
            // Parsing walks the whole file, screen detection every triangle of it: off the main thread.
            val parsed = glb?.let { bytes ->
                withContext(dispatchers.default) {
                    GlbBounds.parse(bytes)?.let { bounds ->
                        DeviceModelState.Ready(
                            key,
                            bytes,
                            bounds,
                            GlbBounds.copyright(bytes),
                            GlbBounds.screen(bytes),
                            ScreenColors.fromGlb(bytes),
                        )
                    }
                }
            }
            _state.value =
                if (parsed != null) {
                    parsed
                } else {
                    // Lets the next open retry rather than replay the failure.
                    loadedImageFile = null
                    DeviceModelState.Failed
                }
            stageBanana()
        }
    }

    /** The renderer rejected a model the parser accepted: show the illustration instead. */
    fun markFailed() {
        // Forgets the model too, so asking for it again loads it rather than replaying the failure.
        loading?.cancel()
        loadedImageFile = null
        _state.value = DeviceModelState.Failed
        stageBanana()
    }

    fun setMirror(enabled: Boolean) {
        wanted = enabled
        if (enabled) {
            pendingDisarm?.cancel()
            pendingDisarm = null
            arm()
        } else if (mirroring && pendingDisarm == null) {
            // A rotation tears the dialog down and builds it again at once; keep the stream over that gap rather than
            // disarming, re-arming and showing a blank screen until the device repaints.
            pendingDisarm = viewModelScope.launch {
                delay(MIRROR_DISARM_GRACE)
                disarm()
            }
        }
    }

    /** Forwards a press on the live screen or one of its buttons, as a firmware input event, while the mirror is on. */
    fun sendInput(eventCode: Int, touchX: Int = 0, touchY: Int = 0) {
        if (!wanted || !inputEnabled.value) return
        adminController.sendInputEvent(eventCode, touchX = touchX, touchY = touchY)
    }

    private fun arm() {
        if (!wanted || mirroring || managed.value || !supported.value) return
        displayMirrorManager.reset()
        adminController.setDisplayMirror(true)
        mirroring = true
    }

    private fun disarm() {
        pendingDisarm = null
        if (!mirroring) return
        adminController.setDisplayMirror(false)
        mirroring = false
    }

    override fun onCleared() {
        pendingDisarm?.cancel()
        disarm()
    }

    companion object {
        internal const val CHIRPY_MODEL = "files/models/chirpy.glb"
        private const val CHIRPY_KEY = "chirpy"
    }
}

private val MIRROR_DISARM_GRACE = 3.seconds

private suspend fun readBundled(path: String): ByteArray? = try {
    Res.readBytes(path)
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}
