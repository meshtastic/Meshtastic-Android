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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.xr.compose.platform.LocalSession
import androidx.xr.runtime.math.Pose
import androidx.xr.scenecore.GltfModel
import androidx.xr.scenecore.GltfModelEntity
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.feature.map.terrain.spatial.SpatialUnits.XYZ
import org.meshtastic.feature.xr.di.rememberXrDispatchers
import org.meshtastic.feature.xr.scene.loadGltfOrNull
import org.meshtastic.feature.xr.scene.releaseEntity
import java.io.ByteArrayOutputStream

/** One see-through image laid over the ground at [lift] model units, its alpha scaled by [opacity]. */
internal class DrapeSheet(val width: Int, val height: Int, val argb: IntArray, val lift: Float, val opacity: Float)

/** Lays [sheets] over [ground] on [stage]'s wheel for as long as this stays in composition with the same inputs. */
@Composable
internal fun DrapeSheets(stage: TableStage?, ground: Ground?, sheets: List<DrapeSheet>?) {
    val session = LocalSession.current ?: return
    val compute = rememberXrDispatchers().default
    LaunchedEffect(session, stage, ground, sheets) {
        val table = stage ?: return@LaunchedEffect
        val land = ground ?: return@LaunchedEffect
        if (sheets.isNullOrEmpty()) return@LaunchedEffect
        val models = ArrayList<GltfModel>()
        try {
            for ((index, sheet) in sheets.withIndex()) {
                val glb = withContext(compute) { sheetGlb(land.geometry, sheet) }
                loadGltfOrNull(session, glb, "table-drape-$index")?.let(models::add)
            }
            val entities = models.map { GltfModelEntity.create(session, it, Pose.Identity, table.wheel) }
            try {
                awaitCancellation()
            } finally {
                entities.forEach(::releaseEntity)
            }
        } finally {
            models.forEach { it.close() }
        }
    }
}

private fun sheetGlb(geometry: SpatialTerrainGeometry, sheet: DrapeSheet): ByteArray {
    val surface = geometry.overlaySurface(sheet.lift)
    val count = surface.positions.size / XYZ
    // The geometry puts north at v = 1; glTF's v = 0 is the image's first row, which is north.
    val uvs = FloatArray(count * UV) { if (it % UV == 0) surface.uvs[it] else 1f - surface.uvs[it] }
    val mesh =
        TerrainMeshData(surface.positions, surface.normals, FloatArray(count * RGBA) { 1f }, surface.indices, uvs)
    return blended(terrainGlb(mesh, png(sheet), "image/png", cutout = true))
}

private fun png(sheet: DrapeSheet): ByteArray {
    val pixels =
        IntArray(sheet.argb.size) {
            val pixel = sheet.argb[it]
            val alpha = ((pixel ushr ALPHA_SHIFT) * sheet.opacity).toInt().coerceIn(0, BYTE_MAX)
            (alpha shl ALPHA_SHIFT) or (pixel and COLOR_MASK)
        }
    val bitmap = Bitmap.createBitmap(pixels, sheet.width, sheet.height, Bitmap.Config.ARGB_8888)
    return ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, out)
        bitmap.recycle()
        out.toByteArray()
    }
}

/** A cutout glb made see-through: the same bytes with the mask swapped for blending, padded to keep every length. */
internal fun blended(glb: ByteArray): ByteArray {
    val text = String(glb, Charsets.ISO_8859_1)
    val replacement = BLEND.padEnd(MASK.length, ' ')
    return text.replaceFirst(MASK, replacement).toByteArray(Charsets.ISO_8859_1)
}

private const val UV = 2
private const val RGBA = 4
private const val MASK = "\"alphaMode\":\"MASK\",\"alphaCutoff\":0.5,"
private const val BLEND = "\"alphaMode\":\"BLEND\","
private const val ALPHA_SHIFT = 24
private const val BYTE_MAX = 255
private const val COLOR_MASK = 0xFFFFFF
private const val PNG_QUALITY = 100
