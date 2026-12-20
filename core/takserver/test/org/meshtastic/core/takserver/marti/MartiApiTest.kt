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

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MartiApiTest {
    private val clients = "/Marti/api/clientEndPoints"
    private val groups = "/Marti/api/groups/all"
    private val missions = "/Marti/api/missions"
    private val invitations = listOf("$missions/all/invitations", "$missions/invitations")
    private val profiles = listOf("/Marti/api/device/profile/connection", "/Marti/api/device/profile/tool/Map%20Tools")
    private val routes = listOf(clients, groups, missions) + invitations + profiles

    @Test
    fun contactsDoNotAdvertiseUnsupportedServerCapabilities() {
        val expected = """{"type":"com.bbn.marti.remote.ClientEndpoint","data":[]}"""
        assertCollection(clients, expected)
        assertCollection("$clients?secAgo=3600&showCurrentlyConnectedClients=true&group=demo", expected)
        assertCollection("/Marti//api/clientEndPoints/", expected)
    }

    @Test
    fun groupsSupportAtakCacheQuery() {
        val expected = """{"type":"com.bbn.marti.remote.groups.Group","data":[]}"""
        assertCollection(groups, expected)
        assertCollection("$groups?useCache=true", expected)
    }

    @Test
    fun missionsUseVersionedEnvelopeEvenWhenEmpty() {
        val expected = """{"version":"3","type":"Mission","data":[],"nodeId":"meshtastic"}"""
        assertCollection(missions, expected)
        assertCollection("$missions?passwordProtected=false&tool=public", expected)
    }

    @Test
    fun invitationAliasesReturnInvitationsWithoutEchoingClientIdentity() {
        val expected = """{"version":"3","type":"MissionInvitation","data":[],"nodeId":"meshtastic"}"""
        invitations.forEach {
            assertCollection(it, expected)
            assertCollection("$it?clientUid=example%2Fclient", expected)
        }
    }

    @Test
    fun profileChecksHaveNoRepresentation() {
        profiles.forEach {
            assertEmpty(204, MartiApi.handle("GET", it))
            assertEmpty(204, MartiApi.handle("GET", "$it?syncSecago=60"))
        }
    }

    @Test
    fun headRetainsGetMetadataWithoutSendingBody() {
        routes.forEach {
            val get = MartiApi.handle("GET", it)
            val head = MartiApi.handle("HEAD", it)
            assertEquals(get.status, head.status)
            assertEquals(get.contentType, head.contentType)
            assertEquals(get.contentLength, head.contentLength)
            assertNull(head.body)
            assertNull(head.allow)
        }
    }

    @Test
    fun knownResourcesAreReadOnlyAndMethodNamesAreCaseSensitive() {
        for (method in listOf("POST", "PUT", "PATCH", "DELETE", "OPTIONS", "get", "X-CUSTOM")) {
            routes.forEach { assertEmpty(405, MartiApi.handle(method, it)) }
        }
    }

    @Test
    fun unsupportedResourcesStayUnavailable() {
        val paths =
            listOf(
                "/",
                "/Marti/api/clientEndpoints",
                "/Marti/api/version/config",
                "$missions/example",
                "$missions/example/invitations",
                "$missions/example/subscription",
                "/Marti/api/device/profile/tool/",
                "/Marti/api/device/profile/tool/example/extra",
                "/Marti/api/device/profile/connection/extra",
                "/Marti/api/tls/profile/enrollment",
                "/unknown?path=$missions",
            )
        for (path in paths) {
            assertEmpty(404, MartiApi.handle("GET", path))
            assertEmpty(404, MartiApi.handle("POST", path))
        }
    }

    @Test
    fun invalidMethodTokensAreBadRequests() {
        listOf("", "GET ", "GET\r\n", "GET/", "GÉT").forEach { assertEmpty(400, MartiApi.handle(it, clients)) }
    }

    @Test
    fun rejectMalformedTargetsAndAmbiguousToolSegments() {
        val tool = "/Marti/api/device/profile/tool"
        val targets =
            listOf(
                "",
                "Marti/api/missions",
                "https://localhost$missions",
                "$missions#fragment",
                "$missions?value=has space",
                "$clients\r\nHeader:value",
                "$groups?key=%",
                "$groups?key=%0Z",
                "$tool/..",
                "$tool/%2e%2E",
                "$tool/%2Fother",
                "$tool/%5c",
                "$tool/%00",
                "$tool/%0a",
                "$tool/%FF",
            )
        targets.forEach { assertEmpty(400, MartiApi.handle("GET", it)) }
    }

    @Test
    fun malformedPercentEscapesReturnBadRequestInsteadOfThrowing() {
        assertBadEncoding("%", "%0", "%GG", "%1Z", "%C3%", "%E2%82%")
    }

    @Test
    fun overlongUtf8SequencesAreRejected() {
        assertBadEncoding("%C0%80", "%C0%AF", "%E0%80%AF", "%F0%80%80%AF")
    }

    @Test
    fun invalidUtf8SequencesAreRejected() {
        // Stray continuation, truncated sequences, bad continuation, surrogate and out-of-range code point.
        assertBadEncoding("%80", "%C2", "%E2%82", "%F0%9F%92", "%E2%28%A1", "%ED%A0%80", "%F4%90%80%80", "%FF")
    }

    @Test
    fun validMultibyteUtf8StillWorks() {
        val encoded = "%C3%A9%E2%82%AC%F0%9F%8C%8D"
        assertEmpty(204, MartiApi.handle("GET", "/Marti/api/device/profile/tool/$encoded"))
        assertEquals(200, MartiApi.handle("GET", "$missions?tool=$encoded").status.value)
    }

    private fun assertBadEncoding(vararg values: String) {
        for (value in values) {
            assertEmpty(400, MartiApi.handle("GET", "/Marti/api/device/profile/tool/$value"))
            assertEmpty(400, MartiApi.handle("GET", "$missions?tool=$value"))
        }
    }

    private fun assertCollection(target: String, expected: String) {
        val response = MartiApi.handle("GET", target)
        assertEquals(200, response.status.value, target)
        assertEquals("application/json; charset=utf-8", response.contentType)
        assertNull(response.allow)
        val body = assertNotNull(response.body)
        assertEquals(body.encodeToByteArray().size, response.contentLength)
        assertEquals(Json.parseToJsonElement(expected), Json.parseToJsonElement(body), target)
    }

    private fun assertEmpty(status: Int, response: MartiResponse) {
        assertEquals(status, response.status.value)
        assertEquals(if (status == 405) "GET, HEAD" else null, response.allow)
        assertNull(response.body)
        assertNull(response.contentType)
        assertNull(response.contentLength)
    }
}
