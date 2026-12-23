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

internal object MartiApi {
    private val methodToken = Regex("[!#$%&'*+.^_`|~A-Za-z0-9-]+")
    private val invalidTarget = Regex("""[^A-Za-z0-9._~!$&'()*+,;=:@/?%-]|%(?![0-9A-Fa-f]{2})""")

    fun handle(method: String, target: String): MartiResponse {
        if (!methodToken.matches(method) || !target.startsWith('/') || invalidTarget.containsMatchIn(target)) {
            return MartiResponse(HttpStatusCode.BadRequest)
        }
        // Filters cannot change an empty collection. Match the raw path exactly.
        val collection =
            when (target.substringBefore('?')) {
                "/Marti/api/clientEndPoints" -> MartiCollections.clients
                "/Marti/api/missions" -> MartiCollections.missions
                else -> null
            }
        return when {
            collection == null -> MartiResponse(HttpStatusCode.NotFound)
            method != "GET" && method != "HEAD" -> MartiResponse(HttpStatusCode.MethodNotAllowed)
            else -> MartiResponse(HttpStatusCode.OK, collection, head = method == "HEAD")
        }
    }
}
