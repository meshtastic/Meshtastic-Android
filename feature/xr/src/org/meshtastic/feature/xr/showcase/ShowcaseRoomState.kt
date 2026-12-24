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
package org.meshtastic.feature.xr.showcase

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.IntSize2d
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import androidx.xr.runtime.math.Vector4
import androidx.xr.scenecore.AlphaMode
import androidx.xr.scenecore.CustomMesh
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.KhronosUnlitMaterial
import androidx.xr.scenecore.MeshEntity
import androidx.xr.scenecore.scene
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.meshtastic.core.model.util.onlineTimeThreshold
import org.meshtastic.core.ui.showcase.ShowcaseAnchor
import org.meshtastic.core.ui.showcase.ShowcaseAnchors
import org.meshtastic.core.ui.showcase.ShowcaseLayout
import org.meshtastic.core.ui.showcase.ShowcaseRackGrid
import org.meshtastic.core.ui.showcase.ShowcaseRoomGeometry
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialUnits.NANOS_PER_SECOND
import org.meshtastic.feature.xr.SceneUnderstandingGrant
import org.meshtastic.feature.xr.createMesh
import org.meshtastic.feature.xr.destroy
import org.meshtastic.feature.xr.di.rememberXrAccessors
import org.meshtastic.feature.xr.rememberReduceMotion
import org.meshtastic.feature.xr.scene.releaseEntity
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/** The room as set up: its root, where every anchor ended up, and whether the permission was refused. */
internal class ShowcaseRoom(
    val root: Entity,
    val anchors: ShowcaseAnchors,
    val rowLength: Float,
    val surfacesDenied: Boolean,
) {
    /** Some anchor is on a real surface, so the room must not move. */
    val onRealSurfaces: Boolean
        get() = anchors.missing.size < ShowcaseAnchor.entries.size

    /** The fallback room, and Chirpy's pedestal with it, stands in for every table. */
    val pedestal: Boolean
        get() = ShowcaseRoomGeometry.TABLES.all { it in anchors.missing }
}

/**
 * Finds the room's desk and wall, then builds what they could not hold; null until it has. A new [attempt] asks for the
 * permission again and starts over.
 */
@Composable
internal fun rememberShowcaseRoom(session: Session, grant: SceneUnderstandingGrant, attempt: Int): ShowcaseRoom? {
    var room by remember { mutableStateOf<ShowcaseRoom?>(null) }
    var granted by remember { mutableStateOf(grant.granted) }
    // A grant from the settings page arrives while the app is paused.
    LifecycleResumeEffect(grant) {
        granted = grant.granted
        onPauseOrDispose {}
    }
    LaunchedEffect(session, attempt, granted) {
        val start = Pose(Vector3(0f, -ShowcaseRoomGeometry.SEATED_EYE.y, 0f))
        val root = Entity.create(session, "showcase", start, session.scene.activitySpace)
        var fallback: Fallback? = null
        try {
            // Opening the Showcase asks only the first time; after that only the user's own tap asks, or opens
            // settings.
            val ask = attempt > 0 || !grant.asked
            val plan = ShowcaseSurfaces.plan(readShowcaseSurfaces(session, grant, root, ask))
            val anchors = ShowcaseRoomGeometry.resolve(plan.found)
            fallback = buildFallback(session, root, anchors)
            room = ShowcaseRoom(root, anchors, plan.rowLength, surfacesDenied = !grant.granted)
            awaitCancellation()
        } finally {
            room = null
            fallback?.release()
            releaseEntity(root)
        }
    }
    return room
}

private class Fallback(val entity: MeshEntity, val mesh: CustomMesh, val material: KhronosUnlitMaterial) {
    /** The entity before the mesh and material it borrows. */
    fun release() {
        destroy(listOf(entity), listOf(mesh))
        material.close()
    }
}

private suspend fun buildFallback(session: Session, root: Entity, anchors: ShowcaseAnchors): Fallback? {
    val data = showcaseRoomMesh(anchors) ?: return null
    val material = KhronosUnlitMaterial.create(session, AlphaMode.OPAQUE)
    material.setBaseColorFactor(Vector4(1f, 1f, 1f, 1f))
    val mesh = createMesh(session, data)
    val entity = MeshEntity.create(session, mesh, listOf(material), 0, Pose.Identity, root)
    return Fallback(entity, mesh, material)
}

/** The rack's layout and a count that moves on each time it is updated, so readers recompose. */
internal data class ShowcaseRack(val layout: ShowcaseLayout, val revision: Int)

/** Places [nodes] on the rack now and again, so a node going quiet or coming back shows after the hysteresis. */
@Composable
internal fun rememberShowcaseRack(room: ShowcaseRoom, nodes: List<SpatialNodeSnapshot>): ShowcaseRack {
    val pose = room.anchors.poses.getValue(ShowcaseAnchor.WALL_RACK)
    val layout = remember(pose) { ShowcaseLayout(ShowcaseRackGrid.forRoom(pose)) }
    var revision by remember { mutableIntStateOf(0) }
    LaunchedEffect(layout, nodes) {
        val ordered = ShowcaseNodeOrder.order(nodes)
        while (true) {
            layout.update(ShowcaseNodeOrder.rackNodes(ordered, onlineTimeThreshold()), Clock.System.now())
            revision++
            delay(RACK_TICK)
        }
    }
    return ShowcaseRack(layout, revision)
}

/** The wall rack's face for the page showing; tapping a cell opens its node's card on the control panel. */
@Composable
internal fun ShowcaseRackPanel(
    session: Session,
    room: ShowcaseRoom,
    rack: ShowcaseRack,
    choices: ShowcaseChoices,
    nodes: List<SpatialNodeSnapshot>,
) {
    val layout = rack.layout
    val page = choices.page.coerceIn(0, layout.rackPageCount - 1)
    val byNum = remember(nodes) { nodes.associateBy { it.id.toInt() } }
    val cells =
        remember(rack, page, byNum) {
            layout
                .rackPage(page)
                .mapNotNull { (cell, num) ->
                    byNum[num]?.let { node ->
                        val rgb = ShowcaseRackColors.cell(node.color, layout.isOnline(num))
                        cell to RackCell(num, node.shortName, Color(rgb[0], rgb[1], rgb[2]))
                    }
                }
                .toMap()
        }
    val pose = room.anchors.poses.getValue(ShowcaseAnchor.WALL_RACK)
    val glow = rememberRackGlow(nodes)
    val reduceMotion = rememberReduceMotion()
    ShowcasePanel(session, room.root, "showcase rack", pose, RACK_SIZE) {
        ShowcaseRackFace(layout.grid, cells, page, layout.rackPageCount, glow, reduceMotion) { num ->
            choices.model = null
            choices.node = byNum[num]?.id
        }
    }
}

/** Each rack node's traffic glow, from the table's traffic feed; empty while there is none. */
@Composable
private fun rememberRackGlow(nodes: List<SpatialNodeSnapshot>): Map<Int, Float> {
    val feed by rememberXrAccessors().tableTrafficSource.feed.collectAsStateWithLifecycle()
    var glow by remember { mutableStateOf(emptyMap<Int, Float>()) }
    val radio by rememberUpdatedState(nodes.firstOrNull { it.isConnectedRadio }?.id?.toInt())
    LaunchedEffect(feed) {
        val packets = feed?.packets() ?: return@LaunchedEffect
        val pulse = ShowcaseRackPulse()
        val heard = Channel<Int>(Channel.UNLIMITED)
        launch { packets.collect { heard.trySend(it.event.from) } }
        while (true) {
            if (!pulse.active) pulse.heard(heard.receive(), radio, withFrameNanos { it } / NANOS_PER_SECOND)
            val now = withFrameNanos { it } / NANOS_PER_SECOND
            while (true) pulse.heard(heard.tryReceive().getOrNull() ?: break, radio, now)
            glow = pulse.boosts(now)
        }
    }
    return glow
}

private val RACK_TICK = 30.seconds
private val RACK_SIZE = ShowcasePanelSize(IntSize2d(1400, 450), widthMeters = ShowcaseRoomGeometry.RACK_WIDTH)
