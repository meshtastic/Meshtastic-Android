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
package org.meshtastic.feature.xr

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.unit.IntSize
import com.google.ar.core.Anchor
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import io.github.sceneview.ar.ReticlePhase
import io.github.sceneview.loaders.ModelLoader
import io.github.sceneview.model.ModelInstance
import io.github.sceneview.model.model
import io.github.sceneview.node.Node
import java.nio.ByteBuffer

/** The placed table and what the camera reports, read by the gestures and the frame loop. */
internal class ArTableState(yaw: MutableFloatState, meters: MutableFloatState) {
    var anchor by mutableStateOf<Anchor?>(null)
    var viewport by mutableStateOf(IntSize.Zero)
    var reticlePhase by mutableStateOf(ReticlePhase.SEARCHING)
    var cameraReady by mutableStateOf(false)
    var isTracking by mutableStateOf(false)
    var surfaceFound by mutableStateOf(false)
    var yawDegrees by yaw
    var tableMeters by meters

    /** The last frame, read by taps: not state, so a frame does not recompose the scene. */
    var latestFrame: Frame? = null

    /** The node the table's models hang from, for a long press to find the ground in. */
    var table: Node? = null

    val placed: Boolean
        get() = anchor != null

    /** Takes in a session update; [autoPlace] puts the table down mid-screen as soon as the camera tracks. */
    fun onFrame(session: Session, frame: Frame, flight: CometFlight, autoPlace: Boolean) {
        latestFrame = frame
        cameraReady = true
        isTracking = frame.camera.trackingState == TrackingState.TRACKING
        if (!surfaceFound) {
            surfaceFound =
                session.getAllTrackables(Plane::class.java).any {
                    it.trackingState == TrackingState.TRACKING &&
                        it.type == Plane.Type.HORIZONTAL_UPWARD_FACING &&
                        it.subsumedBy == null
                }
        }
        if (placed) flight.step(frame.timestamp)
        if (!placed && isTracking && autoPlace && viewport != IntSize.Zero) {
            deskPlacementHit(frame, viewport.width / 2f, viewport.height * AUTO_PLACE_HEIGHT)?.let {
                anchor = it.createAnchor()
            }
        }
    }

    private companion object {
        const val AUTO_PLACE_HEIGHT = 0.6f
    }
}

/**
 * Filament model instances made from glTF, with one owner: made on the main thread with the scene's other native
 * models, and those they replace destroyed only once the scene has moved off them.
 */
internal class ArModels(private val loader: ModelLoader) {
    private var shown by mutableStateOf<Pair<Any, List<ModelInstance>>?>(null)
    private val retired = ArrayList<ModelInstance>()

    /** The newest instances made, kept until those for a new key replace them so the scene never draws a gap. */
    val current: List<ModelInstance>
        get() = shown?.second.orEmpty()

    /** The key [current] was made for; null before the first. */
    val currentKey: Any?
        get() = shown?.first

    fun show(key: Any, glbs: List<ByteArray>) {
        shown?.let { retired += it.second }
        shown = key to glbs.map { loader.createModelInstance(ByteBuffer.wrap(it)) }
    }

    fun destroyRetired() {
        retired.forEach { loader.destroyModel(it.model) }
        retired.clear()
    }

    fun destroyAll() {
        destroyRetired()
        shown?.second?.forEach { loader.destroyModel(it.model) }
        shown = null
    }
}

/** The instances of [glbs] for [key], remade when [key] changes; see [ArModels]. */
@Composable
internal fun rememberModels(loader: ModelLoader, key: Any, glbs: () -> List<ByteArray>): List<ModelInstance> =
    rememberArModels(loader, key, glbs).current

/** The [ArModels] holding the instances of [glbs] for [key], remade when [key] changes. */
@Composable
internal fun rememberArModels(loader: ModelLoader, key: Any, glbs: () -> List<ByteArray>): ArModels {
    val models = remember(loader) { ArModels(loader) }
    val make by rememberUpdatedState(glbs)
    LaunchedEffect(models, key) {
        models.show(key, make())
        // Two frames: the scene recomposes off the old instances before they are destroyed.
        withFrameNanos {}
        withFrameNanos {}
        models.destroyRetired()
    }
    DisposableEffect(models) { onDispose { models.destroyAll() } }
    return models
}

/** Every model the table draws, each set made and destroyed with what it is drawn from. */
internal class TableModels(
    val ground: List<ModelInstance>,
    val layer: List<ModelInstance>,
    val comets: List<ModelInstance>,
    val cometsFor: Any?,
    val link: List<ModelInstance>,
    val relay: List<ModelInstance>,
)

@Composable
internal fun rememberTableModels(
    loader: ModelLoader,
    ground: TableGround,
    parts: TableNodes,
    flight: CometFlight,
    link: TableLink?,
    relay: TableRelay?,
): TableModels {
    // One instance per comet: an instance is one set of entities, so two comets cannot share it.
    val comets = rememberArModels(loader, flight) { flight.comets.map { parts.comets.models.getValue(it.colorKey) } }
    return TableModels(
        ground = rememberModels(loader, ground) { ground.models },
        layer = rememberModels(loader, parts) { listOfNotNull(parts.marker, parts.waypointModel, parts.fenceModel) },
        comets = comets.current,
        cometsFor = comets.currentKey,
        link = rememberModels(loader, link ?: Unit) { listOfNotNull(link?.glb) },
        relay = rememberModels(loader, relay ?: Unit) { listOfNotNull(relay?.glb) },
    )
}
