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

import android.graphics.Bitmap
import android.opengl.Matrix
import androidx.compose.ui.unit.IntSize
import com.google.ar.core.Frame
import com.google.ar.core.HitResult
import com.google.ar.core.Plane
import com.google.ar.core.TrackingState
import dev.romainguy.kotlin.math.Float4
import io.github.sceneview.ar.placementHit
import io.github.sceneview.node.Node
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.map.terrain.spatial.terrainHit
import kotlin.math.max

/** A link being checked: its rod on the ground, its side view over the middle. */
internal class TableLink(val glb: ByteArray?, val panel: Bitmap, val above: Vec3)

/** A relay being considered: its mast and links, and its card above it. */
internal class TableRelay(val glb: ByteArray, val panel: Bitmap, val above: Vec3)

internal fun linkFor(
    ground: TableGround,
    parts: TableNodes,
    picked: List<Long>,
    labels: LinkPanelText,
    frequencyMHz: Double,
): TableLink? {
    val markers = picked.mapNotNull(parts.markers::get)
    if (picked.size != 2 || markers.size != 2) return null
    val (a, b) = markers
    val profile =
        linkProfile(
            ground.geometry,
            LinkEnd(a.node.coordinate, mastOf(a)),
            LinkEnd(b.node.coordinate, mastOf(b)),
            frequencyMHz,
        )
    val glb = linkMeshData(profile)?.let { terrainGlb(it, whitePng(), "image/png") }
    val panel = LinkPanel.draw(a.node.shortName, b.node.shortName, profile, labels)
    val above = Vec3((a.top.x + b.top.x) / 2, max(a.top.y, b.top.y) + PANEL_LIFT, (a.top.z + b.top.z) / 2)
    return TableLink(glb, panel, above)
}

internal suspend fun relayFor(
    ground: TableGround,
    parts: TableNodes,
    at: LatLon,
    labels: LinkPanelText,
    frequencyMHz: Double,
): TableRelay {
    val context = currentCoroutineContext()
    val plan =
        relayPlan(ground.geometry, parts.markers.values, at, RELAY_MAST_METERS, frequencyMHz) {
            context.ensureActive()
            mastOf(it)
        }
    context.ensureActive()
    val glb = terrainGlb(relayMeshData(plan), whitePng(), "image/png")
    context.ensureActive()
    val panel = RelayPanel.draw(plan, RELAY_MAST_METERS, frequencyMHz, labels)
    return TableRelay(glb, panel, Vec3(plan.top.x, plan.top.y + RELAY_PANEL_LIFT, plan.top.z))
}

/**
 * How wide to stand a card [panelPx] pixels across, nominally [widthUnits] of a table [tableMeters] wide, so its
 * smaller text follows the user's [fontScale] and never reads below 14 dp at a phone's distance.
 */
internal fun cardWidth(widthUnits: Float, panelPx: Int, tableMeters: Float, fontScale: Float): Float {
    val glyph = widthUnits * tableMeters * LinkPanel.SMALL_TEXT_PX / panelPx
    return widthUnits * labelScale(glyph, PHONE_VIEWING_METERS, fontScale)
}

/** Ceilings and walls cannot support the desk table. Use the same filter for initial placement and moves. */
internal fun deskPlacementHit(frame: Frame, x: Float, y: Float): HitResult? {
    if (frame.camera.trackingState != TrackingState.TRACKING) return null
    val hits = frame.hitTest(x, y).filter { (it.trackable as? Plane)?.type == Plane.Type.HORIZONTAL_UPWARD_FACING }
    return placementHit(frame, hits, instantPlacement = false)
}

/**
 * Where a tap's ray meets the ground on the table, as a coordinate: the ray is brought into the table's own frame and
 * intersected with the rendered surface triangles, excluding the skirt and bezel.
 */
internal fun groundAt(
    frame: Frame,
    table: Node,
    geometry: SpatialTerrainGeometry,
    x: Float,
    y: Float,
    viewport: IntSize,
): LatLon? {
    if (viewport == IntSize.Zero || table.isDestroyed || !table.isVisible) return null
    val ray = tapRay(frame, table, x / viewport.width * 2f - 1f, 1f - y / viewport.height * 2f)
    return ray?.let { (near, far) -> terrainHit(geometry, near, far) }
}

/** The tap at normalized ([ndcX], [ndcY]) as a ray from the near plane to the far, in [table]'s frame. */
private fun tapRay(frame: Frame, table: Node, ndcX: Float, ndcY: Float): Pair<Vec3, Vec3>? {
    val inverse = FloatArray(MATRIX_SIZE)
    if (!Matrix.invertM(inverse, 0, viewProjection(frame), 0)) return null
    val near = unproject(inverse, table, ndcX, ndcY, -1f)
    val far = unproject(inverse, table, ndcX, ndcY, 1f)
    return if (near != null && far != null) near to far else null
}

private fun unproject(inverse: FloatArray, table: Node, ndcX: Float, ndcY: Float, z: Float): Vec3? {
    val out = FloatArray(VECTOR_SIZE)
    Matrix.multiplyMV(out, 0, inverse, 0, floatArrayOf(ndcX, ndcY, z, 1f), 0)
    val w = out[VECTOR_SIZE - 1]
    if (w == 0f) return null
    val local = table.worldToLocal * Float4(out[0] / w, out[1] / w, out[2] / w, 1f)
    return Vec3(local.x, local.y, local.z)
}

private fun viewProjection(frame: Frame): FloatArray {
    val view = FloatArray(MATRIX_SIZE)
    val projection = FloatArray(MATRIX_SIZE)
    val viewProjection = FloatArray(MATRIX_SIZE)
    frame.camera.getViewMatrix(view, 0)
    frame.camera.getProjectionMatrix(projection, 0, NEAR_METERS, FAR_METERS)
    Matrix.multiplyMM(viewProjection, 0, projection, 0, view, 0)
    return viewProjection
}

/** Towers and routers stand higher than a radio in a pocket; the snapshot carries no antenna height of its own. */
private fun mastOf(marker: NodeMarker): Double = if (marker.node.isInfrastructure) TOWER_MAST_METERS else MAST_METERS

/** The connected radio and the node farthest from it: the link the debug switch below starts with. */
internal fun defaultLink(parts: TableNodes): List<Long> {
    val own = parts.markers.values.firstOrNull { it.node.isConnectedRadio } ?: return emptyList()
    val far =
        parts.markers.values
            .filter { it !== own }
            .maxByOrNull { (it.foot.x - own.foot.x).let { d -> d * d } + (it.foot.z - own.foot.z).let { d -> d * d } }
    return far?.let { listOf(own.node.id, it.node.id) }.orEmpty()
}

/**
 * The chip under a tap, by where each chip is on screen this frame: a billboard is a few millimeters of quad, too thin
 * a target for a ray, so the nearest within a finger's reach wins.
 */
internal fun chipAt(
    frame: Frame,
    chips: Map<Long, Node>,
    x: Float,
    y: Float,
    viewport: IntSize,
    picked: List<Long>,
): Long? {
    if (viewport == IntSize.Zero) return null
    val viewProjection = viewProjection(frame)
    val clip = FloatArray(VECTOR_SIZE)
    val distances = mutableListOf<Pair<Long, Float>>()
    for ((id, node) in chips.filterValues { !it.isDestroyed && it.isVisible }) {
        val p = node.worldPosition
        Matrix.multiplyMV(clip, 0, viewProjection, 0, floatArrayOf(p.x, p.y, p.z, 1f), 0)
        val w = clip[VECTOR_SIZE - 1]
        if (w <= 0f || clip[2] !in -w..w) continue
        val sx = (clip[0] / w + 1f) / 2f * viewport.width
        val sy = (1f - clip[1] / w) / 2f * viewport.height
        distances += id to (sx - x) * (sx - x) + (sy - y) * (sy - y)
    }
    return nearestChip(distances, picked, TAP_REACH_PX * TAP_REACH_PX)
}

private const val MAST_METERS = 2.0
private const val TOWER_MAST_METERS = 10.0
private const val PANEL_LIFT = 0.16f
private const val RELAY_MAST_METERS = 10.0
private const val RELAY_PANEL_LIFT = 0.14f
private const val TAP_REACH_PX = 120f
private const val MATRIX_SIZE = 16
private const val VECTOR_SIZE = 4
private const val NEAR_METERS = 0.05f
private const val FAR_METERS = 100f

/** How far a phone is taken to be from the table's cards while the user walks round it. */
private const val PHONE_VIEWING_METERS = 0.6f
