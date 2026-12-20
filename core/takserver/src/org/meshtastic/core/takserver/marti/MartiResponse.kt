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
package org.meshtastic.core.takserver.marti

import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray

/** Representation metadata survives HEAD, while 204 has neither a representation nor a content length. */
internal class MartiResponse(val status: HttpStatusCode, representation: String? = null, head: Boolean = false) {
    val body: String? = if (head) null else representation
    val contentType: String? = representation?.let { "application/json; charset=utf-8" }
    val contentLength: Int? = representation?.encodeToByteArray()?.size
    val allow: String? = if (status == HttpStatusCode.MethodNotAllowed) "GET, HEAD" else null
}

/** The version belongs to the mission envelope only. Contact discovery must not advertise server capabilities. */
@Serializable
private data class DiscoveryEnvelope(
    val type: String,
    val data: JsonArray,
    val version: String? = null,
    val nodeId: String? = null,
)

internal object MartiCollections {
    val clients = emptyCollection("com.bbn.marti.remote.ClientEndpoint")
    val groups = emptyCollection("com.bbn.marti.remote.groups.Group")
    val missions = emptyMissionCollection("Mission")
    val invitations = emptyMissionCollection("MissionInvitation")

    private fun emptyCollection(type: String): String =
        Json.encodeToString(DiscoveryEnvelope(type, JsonArray(emptyList())))

    private fun emptyMissionCollection(type: String): String =
        Json.encodeToString(DiscoveryEnvelope(type, JsonArray(emptyList()), version = "3", nodeId = "meshtastic"))
}
