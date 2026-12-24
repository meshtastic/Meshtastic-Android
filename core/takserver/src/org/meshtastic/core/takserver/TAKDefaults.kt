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

import org.meshtastic.proto.MemberRole
import org.meshtastic.proto.Team
import org.meshtastic.proto.User
import kotlin.time.Duration.Companion.milliseconds

// Port 8089 is the standard TAK TLS port. Matches the iOS implementation.
internal const val DEFAULT_TAK_PORT = 8089

// Default contact endpoint for mesh peers (the real endpoint is never carried over
// LoRa). MUST be the TAK "reply via this server" form `*:-1:stcp`: it makes ATAK route
// directed GeoChat / TAK-Talk (`<marti>`) back down the Meshtastic server stream. A
// concrete host (e.g. `0.0.0.0:4242:tcp`) makes ATAK attempt a dead direct connection,
// so directed messages never reach the mesh while broadcast PLI still works.
internal const val DEFAULT_TAK_ENDPOINT = "*:-1:stcp"

// Per-install TAK PKI (see TakCertificateGenerator in jvmAndroidMain). RSA-2048 keeps
// the PKCS#12 containers importable by every ATAK / iTAK release that accepted the
// previous bundled material; the random password protects the exported containers and
// is written to the .pref alongside them.
internal const val TAK_CERT_KEY_BITS = 2048
internal const val TAK_CERT_VALIDITY_DAYS = 10L * 365L
internal const val TAK_CERT_PASSWORD_LENGTH = 32
internal const val DEFAULT_TAK_TEAM_NAME = "Cyan"
internal const val DEFAULT_TAK_ROLE_NAME = "Team Member"
internal const val DEFAULT_TAK_BATTERY = 100
internal const val DEFAULT_TAK_STALE_MINUTES = 10
internal const val TAK_HEX_RADIX = 16
internal const val TAK_XML_READ_BUFFER_SIZE = 4_096

// ATAK's native commo library declares the connection dead after 25 seconds of
// silence (RX_TIMEOUT_SECONDS in streamingsocketmanagement.cpp) and starts
// sending t-x-c-t pings at 15 seconds (RX_STALE_SECONDS). Send keepalives
// well under the 15-second threshold so ATAK never enters its stale phase.
internal const val TAK_KEEPALIVE_INTERVAL_MS = 10_000L

// Events queued for one client before it counts as stalled and is dropped. Room for several full node lists.
internal const val TAK_MAX_QUEUED_EVENTS = 5_000
internal val TAK_ACCEPT_LOOP_DELAY = 100.milliseconds
internal const val TAK_COORDINATE_SCALE = 1e7
internal const val TAK_UNKNOWN_POINT_VALUE = 9_999_999.0
internal const val TAK_DIRECT_MESSAGE_PARTS_MIN = 3

/**
 * Hard cap on the size of a TAK v2 wire payload we will hand to the mesh layer.
 *
 * `PacketHandlerImpl.sendData` checks `Data.ADAPTER.isWithinSizeLimit(data, Constants.DATA_PAYLOAD_LEN.value)` where
 * `DATA_PAYLOAD_LEN = 233`. That 233 applies to the ENTIRE encoded `Data` proto (portnum tag + payload length-delim +
 * reply_id + emoji), not just the `payload` bytes. The wrapper for a port-78 (`ATAK_PLUGIN_V2`) message costs roughly:
 * * portnum varint + tag: 2 bytes
 * * payload length prefix + tag: 2–3 bytes (depending on size)
 * * reply_id / emoji: 0 bytes when unset
 *
 * That leaves ~228 bytes for the `payload` field alone. We use 225 to keep a small margin for future proto evolution.
 * Anything larger than this is dropped in [TAKMeshIntegration.sendCoTToMesh] rather than being handed to the mesh
 * layer, because the mesh layer would throw and the outer `SharedFlow` collector would eat the crash on every
 * subsequent emission.
 */
internal const val MAX_TAK_WIRE_PAYLOAD_BYTES = 225

/** Default CoT type for PLI (Position Location Information) — friendly ground unit. */
internal const val DEFAULT_PLI_COT_TYPE = "a-f-G-U-C"

// ── Mesh-to-CoT (synthesized node contacts) ─────────────────────────────────
// These values mirror Meshtastic-Apple's TAKMeshtasticBridge.createCoTFromNode so a
// mesh node presents identically in ATAK whether the operator runs Android or iOS.
// Changing any of them makes the same physical node appear as a different contact
// depending on which phone is bridging.

/**
 * UID prefix for synthesized node CoT, e.g. `MESHTASTIC-A1B2C3D4`.
 *
 * The hex suffix is **upper-case, zero-padded to [MESH_NODE_UID_HEX_WIDTH]**, matching Apple's `String(format:
 * "MESHTASTIC-%08X", node.num)`. ATAK keys a contact by UID and compares case-sensitively, so lower-casing this makes
 * an Android-bridged node a *different* contact from the same iOS-bridged node — the mesh appears duplicated whenever
 * both phones bridge into one TAK network.
 */
internal const val MESH_NODE_UID_PREFIX = "MESHTASTIC-"

/** Hex digits in a node number, zero-padded — `%08X` on the Apple side. */
internal const val MESH_NODE_UID_HEX_WIDTH = 8

/** Team colour for synthesized node CoT. Remote nodes never report a TAK team, so Apple's fixed Green is used. */
internal const val MESH_NODE_TAK_TEAM = "Green"

/**
 * Stale TTL for synthesized node CoT. Longer than [DEFAULT_TAK_STALE_MINUTES] because a mesh node's position updates
 * far less often than a live TAK client's. [MESH_TO_COT_REFRESH_INTERVAL_MS] must stay comfortably below this or
 * stationary nodes expire out of ATAK between refreshes.
 */
internal const val MESH_NODE_STALE_MINUTES = 15

/**
 * How often every eligible node is re-broadcast even when nothing about it changed. Keeps stationary nodes alive in
 * ATAK, whose markers would otherwise expire at [MESH_NODE_STALE_MINUTES].
 */
internal const val MESH_TO_COT_REFRESH_INTERVAL_MS = 5L * 60L * 1_000L

/** Spacing between consecutive node broadcasts so a full replay doesn't flood the TAK client. Matches Apple's 10ms. */
internal val MESH_TO_COT_BROADCAST_SPACING = 10.milliseconds

/**
 * Max characters of raw CoT XML we'll write to logcat when dropping an oversized packet. ATAK can emit events several
 * KB long; logging the whole thing floods logcat and buries the signal. 1024 chars is enough to see the event type,
 * point, and the first few detail elements.
 */
internal const val TAK_LOG_XML_MAX_CHARS = 1_024

internal fun Team?.toTakTeamName(): String = when (this) {
    null,
    Team.Unspecifed_Color,
    -> DEFAULT_TAK_TEAM_NAME

    else -> name.replace('_', ' ')
}

internal fun MemberRole?.toTakRoleName(): String = when (this) {
    null,
    MemberRole.Unspecifed,
    -> DEFAULT_TAK_ROLE_NAME

    MemberRole.TeamMember -> DEFAULT_TAK_ROLE_NAME

    MemberRole.TeamLead -> "Team Lead"

    MemberRole.ForwardObserver -> "Forward Observer"

    else -> name
}

internal fun User.toTakCallsign(): String = when {
    short_name.isNotBlank() -> short_name
    long_name.isNotBlank() -> long_name
    else -> id
}
