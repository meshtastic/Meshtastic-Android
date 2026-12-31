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

import okio.ByteString.Companion.encodeUtf8
import org.meshtastic.tak.TakPacketV2Data

/**
 * Builds an ATAK-importable data package from a route received over the mesh.
 *
 * ATAK ignores route CoT events (b-m-r) on a TCP streaming connection, so a route reaches it only as a file the user
 * imports: a MissionPackageManifest v2 zip holding the route as a KML LineString.
 *
 * The package is built from the decoded packet, never from CoT XML. Its coordinates are the packet's integers, its
 * names are constants, hashes or the cleaned uid, and the only sender text in it is the route name.
 *
 * ATAK copies the KML into one shared overlays folder under its entry name, so that name is unique to the route.
 */
internal object RouteDataPackageGenerator {

    /** The only path ATAK reads a manifest from. */
    const val MANIFEST_ENTRY_NAME = "MANIFEST/manifest.xml"

    /** The SDK's limit for a route sent over several frames. */
    const val MAX_WAYPOINTS = 64

    private const val MIN_WAYPOINTS = 2
    private const val ROUTE_COT_TYPE = "b-m-r"
    private const val DEFAULT_ROUTE_NAME = "Mesh Route"
    private const val INCOMPLETE_SUFFIX = " (incomplete)"
    private const val MAX_NAME_LENGTH = 64
    private const val MAX_FILE_STEM_LENGTH = 64
    private const val FILE_HASH_LENGTH = 8
    private const val MANIFEST_HASH_LENGTH = 32
    private const val E7 = 10_000_000L
    private const val E7_DIGITS = 7
    private const val MAX_LATITUDE_E7 = 90 * E7
    private const val MAX_LONGITUDE_E7 = 180 * E7
    private const val NONCHARACTER_FFFE = 0xFFFE
    private val UNSAFE_FILE_NAME_CHARS = Regex("[^a-zA-Z0-9._-]")

    data class RoutePackage(val fileName: String, val kmlEntryName: String, val kml: String, val manifest: String)

    /**
     * Returns null unless [packet] is a route with 2 to [MAX_WAYPOINTS] waypoints that are all on the globe. One bad
     * waypoint refuses the whole route: leaving it out would join its neighbors with a leg nobody planned.
     */
    fun buildPackage(packet: TakPacketV2Data): RoutePackage? {
        val route = packet.payload as? TakPacketV2Data.Payload.Route
        val links = route?.links.orEmpty()
        val usable =
            packet.cotTypeString() == ROUTE_COT_TYPE &&
                links.size in MIN_WAYPOINTS..MAX_WAYPOINTS &&
                links.all { it.isOnGlobe() }
        return if (route != null && usable) assemble(packet, route) else null
    }

    private fun assemble(packet: TakPacketV2Data, route: TakPacketV2Data.Payload.Route): RoutePackage {
        val name = routeName(packet.callsign, route.truncated).xmlEscaped()
        val uidHash = packet.uid.encodeUtf8().sha256().hex()
        val fileStem =
            packet.uid.replace(UNSAFE_FILE_NAME_CHARS, "_").trim('.').take(MAX_FILE_STEM_LENGTH).ifEmpty { "route" } +
                "-" +
                uidHash.take(FILE_HASH_LENGTH)
        val kmlEntryName = "$fileStem.kml"

        val kml = buildString {
            appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            appendLine("""<kml xmlns="http://www.opengis.net/kml/2.2">""")
            appendLine("  <Document>")
            appendLine("    <name>$name</name>")
            appendLine("    <Placemark>")
            appendLine("      <name>$name</name>")
            appendLine("      <Style>")
            appendLine("        <LineStyle><color>ff0000ff</color><width>3</width></LineStyle>")
            appendLine("      </Style>")
            appendLine("      <LineString>")
            appendLine("        <coordinates>")
            for (link in route.links) {
                // KML order is lon,lat,hae, the reverse of CoT's lat,lon,hae.
                appendLine("          ${degrees(link.lonI)},${degrees(link.latI)},0")
            }
            appendLine("        </coordinates>")
            appendLine("      </LineString>")
            appendLine("    </Placemark>")
            appendLine("  </Document>")
            append("</kml>")
        }

        val manifest = buildString {
            appendLine("""<MissionPackageManifest version="2">""")
            appendLine("  <Configuration>")
            val manifestUid = uidHash.take(MANIFEST_HASH_LENGTH)
            appendLine("""    <Parameter name="uid" value="Meshtastic Route.$manifestUid"/>""")
            appendLine("""    <Parameter name="name" value="$name"/>""")
            appendLine("""    <Parameter name="onReceiveDelete" value="true"/>""")
            appendLine("  </Configuration>")
            appendLine("  <Contents>")
            appendLine("""    <Content ignore="false" zipEntry="$kmlEntryName"/>""")
            appendLine("  </Contents>")
            append("</MissionPackageManifest>")
        }

        return RoutePackage("$fileStem.zip", kmlEntryName, kml, manifest)
    }

    /** Returns the package's file name and zip bytes, or null when [buildPackage] refuses the packet. */
    fun generateDataPackage(packet: TakPacketV2Data): Pair<String, ByteArray>? {
        val pkg = buildPackage(packet) ?: return null
        val zipBytes =
            ZipArchiver.createZip(
                mapOf(
                    pkg.kmlEntryName to pkg.kml.encodeToByteArray(),
                    MANIFEST_ENTRY_NAME to pkg.manifest.encodeToByteArray(),
                ),
            )
        return pkg.fileName to zipBytes
    }

    private fun TakPacketV2Data.Payload.Route.Link.isOnGlobe(): Boolean =
        latI in -MAX_LATITUDE_E7..MAX_LATITUDE_E7 && lonI in -MAX_LONGITUDE_E7..MAX_LONGITUDE_E7

    private fun routeName(callsign: String, truncated: Boolean): String {
        val clean =
            callsign
                .filterNot { it.isISOControl() || it.code >= NONCHARACTER_FFFE }
                .trim()
                .take(MAX_NAME_LENGTH)
                .dropLastWhile { it.isHighSurrogate() }
                .ifEmpty { DEFAULT_ROUTE_NAME }
        return if (truncated) clean + INCOMPLETE_SUFFIX else clean
    }

    /** Fixed-point degrees: no locale, and no exponent form for values near zero. */
    private fun degrees(e7: Int): String {
        val magnitude = if (e7 < 0) -e7.toLong() else e7.toLong()
        val sign = if (e7 < 0) "-" else ""
        return "$sign${magnitude / E7}.${(magnitude % E7).toString().padStart(E7_DIGITS, '0')}"
    }
}
