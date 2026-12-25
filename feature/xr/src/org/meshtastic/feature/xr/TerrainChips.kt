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
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import org.meshtastic.feature.map.terrain.spatial.Vec3
import java.io.ByteArrayOutputStream

/** On a tied tap, prefer an unpicked label so colocated nodes can form a link. */
internal fun nearestChip(distances: List<Pair<Long, Float>>, picked: List<Long>, reachSquared: Float): Long? = distances
    .filter { it.second < reachSquared }
    .minWithOrNull(compareBy<Pair<Long, Float>> { it.second }.thenBy { it.first in picked })
    ?.first

/** A node chip: the node's short name and color, and where the middle of the chip stands above its pin. */
internal class TerrainChip(val id: Long, val name: String, val color: Rgb, val at: Vec3)

/**
 * The 2D map's node chip for each marker that has a short name, the connected radio, favorites and towers first, at
 * most [MAX_CHIPS], and then the named nodes in [keep] that are past that cut. Each stands upright just above its pin.
 * The cut is the same whatever order [markers] come in, so a tap finds the chips that were drawn. A chip is an entity
 * of its own, so it can be turned to face the front whichever way the wheel is.
 */
internal fun terrainChips(markers: List<NodeMarker>, keep: Set<Long> = emptySet()): List<TerrainChip> {
    val named = markers.filter { it.node.shortName.isNotBlank() }
    val rank =
        compareBy<NodeMarker> {
            when {
                it.node.isConnectedRadio -> 0
                it.node.isFavorite -> 1
                it.node.isInfrastructure -> 2
                it.node.isOnline -> ONLINE_RANK
                else -> OFFLINE_RANK
            }
        }
    val cut = named.sortedWith(rank.thenBy { it.node.id }).take(MAX_CHIPS)
    return (cut + named.filter { it.node.id in keep && it !in cut }).map {
        TerrainChip(
            it.node.id,
            it.node.shortName,
            it.color,
            Vec3(it.top.x, it.top.y + CHIP_LIFT + CHIP_HALF_HEIGHT, it.top.z),
        )
    }
}

/** The named nodes among [picked] that have no chip by the usual cut: the ones [terrainChips] must be told to keep. */
internal fun picksOutsideCut(picked: List<Long>, markers: List<NodeMarker>): Set<Long> {
    val chipped = terrainChips(markers).map { it.id }.toSet()
    val named = markers.filter { it.node.shortName.isNotBlank() }.map { it.node.id }.toSet()
    return picked.filter { it in named && it !in chipped }.toSet()
}

/** The picks that still have a node on the table: one whose node left is dropped. */
internal fun livePicks(picked: List<Long>, markerIds: Set<Long>): List<Long> = picked.filter { it in markerIds }

/** The middle of a chip grown [grow] times from [at]: raised by the growth, so its bottom stays clear of the pin. */
internal fun grownChip(at: Vec3, grow: Float): Vec3 = Vec3(at.x, at.y + CHIP_HALF_HEIGHT * (grow - 1f), at.z)

/** One upright quad about its own middle, facing +z, with the whole of an image on it: every chip is this shape. */
internal fun chipMeshData(): TerrainMeshData {
    val w = CHIP_HALF_WIDTH
    val h = CHIP_HALF_HEIGHT
    return TerrainMeshData(
        positions = floatArrayOf(-w, -h, 0f, w, -h, 0f, w, h, 0f, -w, h, 0f),
        normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
        colors = FloatArray(CHIP_COLOR_FLOATS) { 1f },
        indices = intArrayOf(0, 1, 2, 0, 2, LAST_CORNER),
        // An image's first row is the top.
        uvs = floatArrayOf(0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f),
    )
}

/** A chip's image: its name on a plate. */
internal object ChipImage {
    const val WIDTH = 320
    const val HEIGHT = 112

    /**
     * The name in the middle as PNG, drawn as the 2D map draws a node chip: a rounded plate in the node's color, as
     * wide as its name, with the name in black or white, whichever reads on that color. Clear around it.
     */
    fun draw(name: String, color: Rgb): ByteArray {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val plate = Paint(Paint.ANTI_ALIAS_FLAG)
        val text =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = HEIGHT * TEXT_SHARE
                typeface = Typeface.DEFAULT_BOLD
                textAlign = Paint.Align.CENTER
            }
        val middle = WIDTH / 2f
        val half = (text.measureText(name) / 2 + PADDING).coerceIn(MIN_HALF_WIDTH, WIDTH / 2f)
        plate.color =
            Color.rgb((color.r * CHANNEL_MAX).toInt(), (color.g * CHANNEL_MAX).toInt(), (color.b * CHANNEL_MAX).toInt())
        canvas.drawRoundRect(middle - half, 0f, middle + half, HEIGHT.toFloat(), CORNER, CORNER, plate)
        text.color = if (isLight(color)) Color.BLACK else Color.WHITE
        val baseline = HEIGHT / 2f - (text.descent() + text.ascent()) / 2f
        canvas.drawText(name, middle, baseline, text)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    /** The rule the app's node colors use to pick black text over white. */
    fun isLight(color: Rgb): Boolean = LUMA_RED * color.r + LUMA_GREEN * color.g + LUMA_BLUE * color.b > LIGHT_LUMA

    // The 2D chip is 28 dp high, with 8 dp corners and padding, and at least 64 dp wide: four pixels to the dp here.
    private const val CORNER = 32f
    private const val PADDING = 32f
    private const val MIN_HALF_WIDTH = 128f
    private const val CHANNEL_MAX = 255
    private const val PNG_QUALITY = 100
    private const val LUMA_RED = 0.299f
    private const val LUMA_GREEN = 0.587f
    private const val LUMA_BLUE = 0.114f
    private const val LIGHT_LUMA = 0.5f

    /** The name's text size, as a share of the chip's height. */
    const val TEXT_SHARE = 0.55f
}

internal const val CHIP_HALF_WIDTH = 0.017f
internal const val CHIP_HALF_HEIGHT = CHIP_HALF_WIDTH * ChipImage.HEIGHT / ChipImage.WIDTH

/** The most chips on the table: each is an entity and an image of its own. */
private const val MAX_CHIPS = 18

private const val ONLINE_RANK = 3
private const val OFFLINE_RANK = 4

/** RGBA for each of the quad's four corners. */
private const val CHIP_COLOR_FLOATS = 16
private const val LAST_CORNER = 3

/** Above the ball at the top of the pin, the connected radio's larger one included. */
internal const val CHIP_LIFT = 0.011f
