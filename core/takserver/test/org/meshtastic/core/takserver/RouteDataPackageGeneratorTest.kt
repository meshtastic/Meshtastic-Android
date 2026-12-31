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
package org.meshtastic.core.takserver

import org.meshtastic.tak.CotTypeMapper
import org.meshtastic.tak.TakPacketV2Data
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RouteDataPackageGeneratorTest {

    private fun link(latI: Int, lonI: Int) = TakPacketV2Data.Payload.Route.Link(latI = latI, lonI = lonI)

    private val twoLinks = listOf(link(400_000_000, -750_000_000), link(400_001_000, -749_999_000))

    private fun routePacket(
        uid: String = "route-1",
        callsign: String = "Alpha",
        links: List<TakPacketV2Data.Payload.Route.Link> = twoLinks,
        truncated: Boolean = false,
        cotTypeId: Int = CotTypeMapper.COTTYPE_B_M_R,
    ) = TakPacketV2Data(
        cotTypeId = cotTypeId,
        uid = uid,
        callsign = callsign,
        payload = TakPacketV2Data.Payload.Route(links = links, truncated = truncated),
    )

    private fun packageOf(packet: TakPacketV2Data) = assertNotNull(RouteDataPackageGenerator.buildPackage(packet))

    // Hashes below are `printf '<uid>' | sha256sum`.

    @Test
    fun `a uid holding a path gives names with no path in them`() {
        val pkg = packageOf(routePacket(uid = "../../evil"))

        assertEquals("_.._evil-0fbfd372.zip", pkg.fileName)
        assertEquals("_.._evil-0fbfd372.kml", pkg.kmlEntryName)
        assertContains(pkg.manifest, """zipEntry="_.._evil-0fbfd372.kml"""")
        assertContains(pkg.manifest, """value="Meshtastic Route.0fbfd372a48342dc27d6581c1a3f8766"""")
        assertFalse(pkg.manifest.contains("/evil"))
    }

    @Test
    fun `uids that clean to the same text get different files`() {
        assertEquals("a_b-c14cddc0.zip", packageOf(routePacket(uid = "a/b")).fileName)
        assertEquals("a_b-648fa9b3.zip", packageOf(routePacket(uid = "a_b")).fileName)
        assertEquals("a_b-c14cddc0.kml", packageOf(routePacket(uid = "a/b")).kmlEntryName)
        assertEquals("a_b-648fa9b3.kml", packageOf(routePacket(uid = "a_b")).kmlEntryName)
    }

    @Test
    fun `an empty uid still gets a named file`() {
        assertEquals("route-e3b0c442.zip", packageOf(routePacket(uid = "")).fileName)
    }

    @Test
    fun `a long uid is cut to 64 characters in the file name`() {
        assertEquals("a".repeat(64) + "-28165978.zip", packageOf(routePacket(uid = "a".repeat(100))).fileName)
    }

    @Test
    fun `a route payload under another event type gets no package`() {
        assertNull(RouteDataPackageGenerator.buildPackage(routePacket(cotTypeId = CotTypeMapper.COTTYPE_A_F_G)))
    }

    @Test
    fun `one waypoint off the globe refuses the route`() {
        val onGlobe = link(0, 0)
        fun build(lastLink: TakPacketV2Data.Payload.Route.Link) =
            RouteDataPackageGenerator.buildPackage(routePacket(links = listOf(onGlobe, onGlobe, lastLink)))

        assertNotNull(build(link(900_000_000, 1_800_000_000)))
        assertNotNull(build(link(-900_000_000, -1_800_000_000)))
        assertNull(build(link(900_000_001, 0)))
        assertNull(build(link(-900_000_001, 0)))
        assertNull(build(link(0, 1_800_000_001)))
        assertNull(build(link(0, -1_800_000_001)))
    }

    @Test
    fun `a route needs 2 to 64 waypoints`() {
        fun build(count: Int) =
            RouteDataPackageGenerator.buildPackage(routePacket(links = List(count) { link(it, it) }))

        assertNull(build(1))
        assertNotNull(build(2))
        assertNotNull(build(64))
        assertNull(build(65))
    }

    @Test
    fun `coordinates are fixed-point degrees in lon lat order`() {
        val pkg = packageOf(routePacket(links = listOf(link(400_001_000, -749_999_000), link(1_000, -5))))

        assertContains(pkg.kml, "\n          -74.9999000,40.0001000,0\n          -0.0000005,0.0001000,0\n")
    }

    @Test
    fun `the route name is escaped once`() {
        val pkg = packageOf(routePacket(callsign = "A&B <1>"))

        assertContains(pkg.kml, "<name>A&amp;B &lt;1&gt;</name>")
        assertContains(pkg.manifest, """<Parameter name="name" value="A&amp;B &lt;1&gt;"/>""")
    }

    @Test
    fun `control characters are dropped from the route name`() {
        val pkg = packageOf(routePacket(callsign = "Al" + Char(1) + "pha"))

        assertContains(pkg.kml, "<name>Alpha</name>")
    }

    @Test
    fun `a long route name is cut to 64 characters`() {
        val pkg = packageOf(routePacket(callsign = "x".repeat(100)))

        assertContains(pkg.kml, "<name>${"x".repeat(64)}</name>")
    }

    @Test
    fun `cutting a long route name never leaves half a character`() {
        val twoUnitCharacter = charArrayOf(Char(0xD83D), Char(0xDE00)).concatToString()
        val pkg = packageOf(routePacket(callsign = "x".repeat(63) + twoUnitCharacter))

        assertContains(pkg.kml, "<name>${"x".repeat(63)}</name>")
    }

    @Test
    fun `a route the sender shortened says so in its name`() {
        val pkg = packageOf(routePacket(truncated = true))

        assertContains(pkg.kml, "<name>Alpha (incomplete)</name>")
    }
}
