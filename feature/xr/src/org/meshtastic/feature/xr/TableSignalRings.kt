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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import androidx.xr.runtime.math.Vector4
import androidx.xr.scenecore.AlphaMode
import androidx.xr.scenecore.CustomMesh
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.KhronosUnlitMaterial
import androidx.xr.scenecore.MeshEntity
import kotlinx.coroutines.awaitCancellation
import org.meshtastic.feature.map.terrain.spatial.SpatialCircle
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialRingBurst
import org.meshtastic.feature.map.terrain.spatial.SpatialSignalRings
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.feature.map.terrain.spatial.SpatialTraffic
import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.xr.scene.unlitMaterialOrNull
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The light of node [nodeNum] among [nodes] when it stands on the table as an online tower; null for any other node,
 * which has no antenna to ripple from.
 */
internal fun towerLight(
    nodes: List<SpatialNodeSnapshot>,
    nodeNum: Int,
    geometry: SpatialTerrainGeometry,
    circle: SpatialCircle,
): TowerLight? {
    val tower = nodes.firstOrNull { it.id.toInt() == nodeNum && it.isInfrastructure && it.isOnline }
    val marker = tower?.let { nodeMarkers(geometry, listOf(it), circle).firstOrNull() }
    return marker?.let { TowerLight(it.top, it.color.lighter(RING_LIGHTEN)) }
}

/** This color with [delta] added to each part, so a dark node color still reads against the terrain. */
internal fun Rgb.lighter(delta: Float): Rgb = Rgb(min(r + delta, 1f), min(g + delta, 1f), min(b + delta, 1f))

/**
 * A flat ring of outer radius 1 lying in the ground plane, faced both up and down, white so its material colors it. Its
 * inner edge is [SpatialSignalRings.INNER_SHARE] of the outer one, so a ring keeps its proportions as it widens.
 */
internal fun signalRingMeshData(segments: Int = RING_SEGMENTS): TerrainMeshData {
    val acc = MeshAccumulator()
    fun at(index: Int, radius: Float): FloatArray {
        val angle = 2 * PI * index / segments
        return floatArrayOf(radius * cos(angle).toFloat(), 0f, radius * sin(angle).toFloat())
    }
    for (i in 0 until segments) {
        val outer = at(i, 1f)
        val inner = at(i, SpatialSignalRings.INNER_SHARE)
        val nextOuter = at(i + 1, 1f)
        val nextInner = at(i + 1, SpatialSignalRings.INNER_SHARE)
        acc.quad(listOf(nextOuter, outer, inner, nextInner), 0f, 1f, 0f, RING_WHITE)
        acc.quad(listOf(outer, nextOuter, nextInner, inner), 0f, -1f, 0f, RING_WHITE)
    }
    return acc.build()
}

/** A tower's light, where its rings start, and the color they are drawn in. */
internal class TowerLight(val at: Vec3, val tint: Rgb)

/**
 * The rings rippling out from towers that were just heard: a pool on the wheel big enough for every tower that may
 * ripple at once. Each ring has a material of its own, which is how it takes its tower's color and fades.
 */
internal class SignalRings
private constructor(
    private val table: TableStage,
    private val mesh: CustomMesh,
    private val rings: List<Ring>,
) {
    private class Ring(val entity: Entity, val material: KhronosUnlitMaterial)

    private val tints = HashMap<Long, Rgb>()
    private var showing = 0

    /** Draws [bursts], each in the color [tint] gave its tower when the burst began. */
    fun show(bursts: List<SpatialRingBurst>, tint: (Int) -> Rgb?) {
        // A quiet table touches nothing: only the rings that showed last frame can still be on.
        if (bursts.isEmpty() && showing == 0) return
        tints.keys.retainAll(bursts.mapTo(HashSet()) { it.id })
        val states = bursts.flatMap { burst -> burst.rings.map { burst to it } }.take(rings.size)
        states.forEachIndexed { index, (burst, state) ->
            val color = tints.getOrPut(burst.id) { tint(burst.nodeNum) ?: RING_WHITE }
            val ring = rings[index]
            ring.material.setBaseColorFactor(Vector4(color.r, color.g, color.b, state.opacity))
            ring.entity.setPose(Pose(Vector3(burst.origin.x, burst.origin.y, burst.origin.z)))
            ring.entity.setScale(state.radius)
            ring.entity.setEnabled(true)
        }
        for (index in states.size until showing) rings[index].entity.setEnabled(false)
        showing = states.size
    }

    /** The entities go before the mesh and the materials they draw with. */
    fun close() {
        rings.forEach { table.letGo(it.entity) }
        destroy(emptyList(), listOf(mesh))
        rings.forEach { it.material.close() }
    }

    companion object {
        /** A pool on [table], or null when a material was refused or the table went while they were made. */
        suspend fun create(session: Session, table: TableStage): SignalRings? {
            // Every material before any entity: a cancel while one is made leaves no entity that nothing lets go.
            val materials = ArrayList<KhronosUnlitMaterial>()
            var ready = false
            try {
                while (materials.size < POOL_SIZE) {
                    materials += unlitMaterialOrNull(session, AlphaMode.BLEND) ?: break
                }
                ready = materials.size == POOL_SIZE && !table.isGone
            } finally {
                if (!ready) materials.forEach { it.close() }
            }
            if (!ready) return null
            val mesh = createMesh(session, signalRingMeshData())
            val rings = materials.map { material ->
                val entity = MeshEntity.create(session, mesh, listOf(material), 0, Pose.Identity, table.wheel)
                entity.setEnabled(false)
                table.hang(entity)
                Ring(entity, material)
            }
            return SignalRings(table, mesh, rings)
        }
    }
}

/** The table's ring pool once it is made, null before then and after the table goes. */
internal class SignalRingPool {
    var rings: SignalRings? = null
}

/** One ring pool for as long as [stage] lasts: a ground rebuilt by a zoom keeps it. */
@Composable
internal fun rememberSignalRingPool(session: Session, stage: TableStage?): SignalRingPool {
    val pool = remember { SignalRingPool() }
    LaunchedEffect(session, stage) {
        val table = stage ?: return@LaunchedEffect
        val made = SignalRings.create(session, table) ?: return@LaunchedEffect
        pool.rings = made
        try {
            awaitCancellation()
        } finally {
            pool.rings = null
            made.close()
        }
    }
    return pool
}

/** Enough rings for every tower that can ripple at once. */
private const val POOL_SIZE = SpatialTraffic.MAX_BURSTS * SpatialSignalRings.COUNT
private const val RING_SEGMENTS = 48
private const val RING_LIGHTEN = 0.35f
private val RING_WHITE = Rgb(1f, 1f, 1f)
