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
package org.meshtastic.feature.map.terrain.tiles3d

/** How a tile's children stand in for it once it is refined (3D Tiles `refine`). */
enum class Refine {
    /** The children are drawn in place of the tile. */
    REPLACE,

    /** The children are drawn beside the tile. */
    ADD,
}

/** An oriented bounding box: a center and three half-axis vectors, in ECEF meters for Google's tiles. */
data class OrientedBox(val center: Ecef, val halfAxes: List<Ecef>) {
    companion object {
        private const val BOX_NUMBERS = 12
        private const val AXIS_COMPONENTS = 3

        /** Reads 3D Tiles' `boundingVolume.box`: center, then the x, y and z half-axes. */
        fun fromTileset(values: List<Double>): OrientedBox {
            require(values.size == BOX_NUMBERS) { "A box needs $BOX_NUMBERS numbers, got ${values.size}" }
            val vectors = values.chunked(AXIS_COMPONENTS) { Ecef(it[0], it[1], it[2]) }
            return OrientedBox(vectors[0], vectors.drop(1))
        }
    }
}

/**
 * One tile of a tileset. [contentUrl] is already resolved against its tileset's URL with `session` carried over; [box]
 * is null when the tile's bounding volume is not a box, which selection treats as overlapping everything.
 */
data class Tile(
    val box: OrientedBox?,
    val geometricError: Double,
    val refine: Refine,
    val contentUrl: String?,
    val children: List<Tile>,
) {
    /** The content is another tileset JSON whose root becomes this tile's only child. */
    val isExternal: Boolean
        get() = contentUrl != null && isTilesetUrl(contentUrl)

    /** The content is drawable (glb); empty and external tiles draw nothing themselves. */
    val renders: Boolean
        get() = contentUrl != null && !isExternal
}

/** A parsed tileset JSON fetched from [url]. */
data class Tileset(val url: String, val geometricError: Double, val root: Tile)

/** Thrown for a tileset this reader cannot place, such as one with a tile `transform`. */
class UnsupportedTilesetException(message: String) : IllegalArgumentException(message)

/**
 * Parses a 3D Tiles 1.0/1.1 tileset fetched from [tilesetUrl], ignoring properties it does not use. A root without
 * `refine` takes [inheritedRefine], the refinement of the tile that referenced it as an external tileset.
 */
fun parseTileset(json: String, tilesetUrl: String, inheritedRefine: Refine = Refine.REPLACE): Tileset {
    val document = parseJson(json) as? Map<*, *> ?: throw IllegalArgumentException("Tileset JSON is not an object")
    val root = document["root"] as? Map<*, *> ?: throw IllegalArgumentException("Tileset has no root tile")
    return Tileset(
        url = tilesetUrl,
        geometricError = (document["geometricError"] as? Double) ?: 0.0,
        root = parseTile(root, tilesetUrl, inheritedRefine),
    )
}

private val IDENTITY = listOf(1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0)

private fun parseTile(json: Map<*, *>, tilesetUrl: String, parentRefine: Refine): Tile {
    val transform = (json["transform"] as? List<*>)?.map { it as? Double }
    // Google's tiles are boxed directly in ECEF; a transform would need composing down the tree and into glb placement.
    if (transform != null && transform != IDENTITY) throw UnsupportedTilesetException("Tile transforms are unsupported")
    val refine =
        (json["refine"] as? String)?.let { if (it.equals("ADD", ignoreCase = true)) Refine.ADD else Refine.REPLACE }
            ?: parentRefine
    val content = json["content"] as? Map<*, *>
    val uri = (content?.get("uri") ?: content?.get("url")) as? String
    val box = ((json["boundingVolume"] as? Map<*, *>)?.get("box") as? List<*>)?.mapNotNull { it as? Double }
    val children = (json["children"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
    return Tile(
        box = box?.let { OrientedBox.fromTileset(it) },
        geometricError = json["geometricError"] as? Double ?: 0.0,
        refine = refine,
        contentUrl = uri?.let { resolveTileUri(tilesetUrl, it) },
        children = children.map { parseTile(it, tilesetUrl, refine) },
    )
}
