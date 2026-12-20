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
import io.ktor.http.decodeURLPart

/**
 * Read-only discovery for the local TAK server. Every route, including profiles, requires the transport to authenticate
 * the installation's issued client certificate via mTLS before dispatch. No enrollment or login here. The transport
 * owns HTTP framing and size limits. Pass the original method and origin-form request target.
 */
internal object MartiApi {
    private val methodToken = Regex("[!#$%&'*+.^_`|~A-Za-z0-9-]+")
    private val invalidTarget = Regex("""[^A-Za-z0-9._~!$&'()*+,;=:@/?%-]|%(?![0-9A-Fa-f]{2})""")
    private val slashes = Regex("/+")
    private val toolProfile = Regex("/Marti/api/device/profile/tool/[^/]+")

    fun handle(method: String, target: String): MartiResponse {
        if (!methodToken.matches(method) || !target.startsWith('/') || invalidTarget.containsMatchIn(target)) {
            return MartiResponse(HttpStatusCode.BadRequest)
        }

        // Query filters cannot change an empty collection. Never echo or log clientUid or other query values.
        val path = target.substringBefore('?').replace(slashes, "/").trimEnd('/')
        val query = target.substringAfter('?', "")
        return if (invalidEncoding(query) || path.split('/').any { invalidEncoding(it, pathSegment = true) }) {
            MartiResponse(HttpStatusCode.BadRequest)
        } else {
            route(method, path)
        }
    }

    private fun invalidEncoding(value: String, pathSegment: Boolean = false): Boolean = try {
        // Decoders may replace malformed UTF-8 or reject it outright. Slashes are legal in query values.
        val decoded = value.decodeURLPart()
        decoded.any { it == '\uFFFD' || it.isISOControl() } ||
            (pathSegment && (decoded == "." || decoded == ".." || '/' in decoded || '\\' in decoded))
    } catch (_: IllegalArgumentException) {
        true
    } catch (_: CharacterCodingException) {
        true
    }

    private fun route(method: String, path: String): MartiResponse {
        val collection =
            when (path) {
                "/Marti/api/clientEndPoints" -> MartiCollections.clients

                "/Marti/api/groups/all" -> MartiCollections.groups

                "/Marti/api/missions" -> MartiCollections.missions

                "/Marti/api/missions/all/invitations",
                "/Marti/api/missions/invitations",
                -> MartiCollections.invitations

                else -> null
            }
        val profile = path == "/Marti/api/device/profile/connection" || toolProfile.matches(path)
        return when {
            collection == null && !profile -> MartiResponse(HttpStatusCode.NotFound)
            method != "GET" && method != "HEAD" -> MartiResponse(HttpStatusCode.MethodNotAllowed)
            profile -> MartiResponse(HttpStatusCode.NoContent)
            else -> MartiResponse(HttpStatusCode.OK, collection, head = method == "HEAD")
        }
    }
}
