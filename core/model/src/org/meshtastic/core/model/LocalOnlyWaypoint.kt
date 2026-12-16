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
package org.meshtastic.core.model

import org.meshtastic.core.model.util.DEGRADED_PRECISION_BITS
import org.meshtastic.proto.Waypoint

/**
 * This waypoint with `local_only` and `inside_position_precision` cleared.
 *
 * Only the node that authored a waypoint may set either field, so a waypoint from any other sender goes through this
 * before it is stored: a remote waypoint must never change what this node shares about itself.
 */
fun Waypoint.withoutLocalOnlyFields(): Waypoint = if (!local_only && inside_position_precision == null) {
    this
} else {
    newBuilder()
        .also { wb ->
            wb.local_only = false
            wb.inside_position_precision = null
        }
        .build()
}

/** This waypoint without a zone precision it cannot apply: one on a shared waypoint, or with no region to be inside. */
fun Waypoint.withApplicablePrivacyZone(): Waypoint {
    val hasRegion = geofence_radius > 0 || bounding_box != null
    if (inside_position_precision == null || (local_only && hasRegion)) return this
    return newBuilder().also { wb -> wb.inside_position_precision = null }.build()
}

/** Zone precisions offered when authoring, least shared first: `0` shares nothing, then the degraded depths. */
val PRIVACY_ZONE_PRECISION_BITS: List<Int> = listOf(0) + DEGRADED_PRECISION_BITS
