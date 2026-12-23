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
package org.meshtastic.core.cinema.catalog

import co.touchlab.kermit.Logger
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** The newest manifest schema this app reads. */
const val CINEMA_SCHEMA_VERSION = 1

/** The 3d-assets room catalog; each room release replaces it, so new builds reach apps already installed. */
const val CINEMA_MANIFEST_URL = "https://github.com/meshtastic/3d-assets/releases/download/xr-rooms/cinema-rooms.json"

/**
 * The cinema room catalog that meshtastic/3d-assets publishes with its room release assets.
 *
 * ```json
 * {
 *   "schemaVersion": 1,
 *   "minSchemaVersion": 1,
 *   "generated": "2026-12-19T08:00:00Z",
 *   "rooms": [
 *     {
 *       "id": "sar_tent",
 *       "nameKey": "sar_tent",
 *       "minSchemaVersion": 1,
 *       "files": {
 *         "geometry": { "url": "https://…/sar_tent.glb", "size": 17234567, "sha256": "<64 hex>" },
 *         "lighting": { "url": "https://…/sar_tent_ibl.zip", "size": 204800, "sha256": "<64 hex>" },
 *         "anchors": { "url": "https://…/sar_tent_anchors.json", "size": 2048, "sha256": "<64 hex>" },
 *         "props": { "url": "https://…/sar_tent_props.glb", "size": 12856, "sha256": "<64 hex>" }
 *       }
 *     }
 *   ]
 * }
 * ```
 * - `schemaVersion` is the schema the file was written to and `minSchemaVersion` (default 1) the oldest reader that can
 *   use it: a manifest whose `minSchemaVersion` is above [CINEMA_SCHEMA_VERSION] is not read.
 * - `generated` is when the catalog was built, ISO-8601 UTC.
 * - A room's `id` is lower-case letters, digits, `_` and `-`, and names its local files (see [CinemaRoomFileKind]).
 *   `nameKey` is the key the app maps to the room's localized name. A room's `minSchemaVersion` (default 1) above
 *   [CINEMA_SCHEMA_VERSION] lists that room as unsupported.
 * - `geometry` and `lighting` are required; `anchors`, `props` and the globe's `earthGround`, `earthLights` and
 *   `earthClouds` are optional. Each file needs an `https` URL, a positive size and a SHA-256; a room with a bad or
 *   missing file is dropped alone, as is a repeated id.
 * - Unknown fields, and file roles this app does not know, are ignored.
 */
data class CinemaManifest(
    val schemaVersion: Int,
    val minSchemaVersion: Int,
    val generated: String?,
    val rooms: List<CinemaRoomEntry>,
)

/** One room of a [CinemaManifest]. */
@Serializable
data class CinemaRoomEntry(
    val id: String,
    val nameKey: String,
    val minSchemaVersion: Int = 1,
    val files: CinemaRoomFiles,
) {
    /** Whether this app can show the room. */
    val isSupported: Boolean
        get() = minSchemaVersion <= CINEMA_SCHEMA_VERSION

    /** The room's files this app downloads, by kind. */
    val byKind: Map<CinemaRoomFileKind, CinemaFile>
        get() = buildMap {
            put(CinemaRoomFileKind.GEOMETRY, files.geometry)
            put(CinemaRoomFileKind.LIGHTING, files.lighting)
            files.anchors?.let { put(CinemaRoomFileKind.ANCHORS, it) }
            files.props?.let { put(CinemaRoomFileKind.PROPS, it) }
            files.earthGround?.let { put(CinemaRoomFileKind.EARTH_GROUND, it) }
            files.earthLights?.let { put(CinemaRoomFileKind.EARTH_LIGHTS, it) }
            files.earthClouds?.let { put(CinemaRoomFileKind.EARTH_CLOUDS, it) }
        }
}

/** A room's files by role. */
@Serializable
data class CinemaRoomFiles(
    val geometry: CinemaFile,
    val lighting: CinemaFile,
    val anchors: CinemaFile? = null,
    val props: CinemaFile? = null,
    val earthGround: CinemaFile? = null,
    val earthLights: CinemaFile? = null,
    val earthClouds: CinemaFile? = null,
)

/** One published file: where it is, and the size and SHA-256 the download must match. */
@Serializable data class CinemaFile(val url: String, val size: Long, val sha256: String)

/** A file a room keeps on disk, by the local name its [suffix] gives it after the room id. */
enum class CinemaRoomFileKind(val suffix: String) {
    LIGHTING("_ibl.zip"),
    ANCHORS("_anchors.json"),
    EARTH_GROUND("_earth_ground.png"),
    EARTH_LIGHTS("_earth_lights.png"),
    EARTH_CLOUDS("_earth_clouds.png"),

    /** Before [GEOMETRY], whose suffix it ends with. */
    PROPS("_props.glb"),

    /** Last, because a room is listed by its glb. */
    GEOMETRY(".glb"),
    ;

    /** The local file name for room [id]. */
    fun fileName(id: String): String = "$id$suffix"
}

@Serializable
private data class ManifestEnvelope(
    val schemaVersion: Int,
    val minSchemaVersion: Int = 1,
    val generated: String? = null,
    val rooms: List<JsonElement> = emptyList(),
)

private val manifestJson = Json { ignoreUnknownKeys = true }

private val roomId = Regex("[a-z0-9_-]+")
private val sha256Hex = Regex("[0-9a-fA-F]{64}")

/** Reads a manifest, or null when it is not one or needs a newer app. */
fun parseCinemaManifest(text: String): CinemaManifest? {
    val envelope =
        try {
            manifestJson.decodeFromString<ManifestEnvelope>(text)
        } catch (e: IllegalArgumentException) {
            Logger.w(e) { "Cinema manifest is unreadable" }
            null
        }
    return envelope
        ?.takeIf { it.minSchemaVersion <= CINEMA_SCHEMA_VERSION }
        ?.let { manifest ->
            CinemaManifest(
                schemaVersion = manifest.schemaVersion,
                minSchemaVersion = manifest.minSchemaVersion,
                generated = manifest.generated,
                rooms = manifest.rooms.mapNotNull(::decodeRoom).distinctBy { it.id },
            )
        }
}

private fun decodeRoom(element: JsonElement): CinemaRoomEntry? {
    val room =
        try {
            manifestJson.decodeFromJsonElement(CinemaRoomEntry.serializer(), element)
        } catch (e: IllegalArgumentException) {
            Logger.w(e) { "Cinema manifest: dropping a room that does not decode" }
            null
        }
    return room?.takeIf { it.id.matches(roomId) && it.byKind.values.all(CinemaFile::isValid) }
}

private fun CinemaFile.isValid(): Boolean = url.startsWith("https://") && size > 0 && sha256.matches(sha256Hex)
