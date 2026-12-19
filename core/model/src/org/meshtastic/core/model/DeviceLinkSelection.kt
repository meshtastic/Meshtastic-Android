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

/** The label a link is shown and sorted by. */
val DeviceLink.label: String
    get() = description ?: shortCode

/**
 * Whether this link is offered for a device with [platformioTarget] to a user in [regionCode]: a shop that lists its
 * shipping regions shows only in them, the maker's own link and a worldwide shop show everywhere.
 */
fun DeviceLink.isVisibleFor(platformioTarget: String, regionCode: String): Boolean {
    if (platformioTarget !in targets.orEmpty()) return false
    val shipsTo = regions
    return isVendor || shipsTo.isNullOrEmpty() || regionCode in shipsTo
}

/**
 * The links to offer for a model whose devices build as [platformioTargets], to a user in [regionCode]: the makers' own
 * links first, then the shops, each by [label], and no more than [limit].
 */
fun List<DeviceLink>.visibleFor(
    platformioTargets: Collection<String>,
    regionCode: String,
    limit: Int = Int.MAX_VALUE,
): List<DeviceLink> = filter { link ->
    platformioTargets.any { link.isVisibleFor(it, regionCode) }
}
    .sortedWith(compareByDescending<DeviceLink> { it.isVendor }.thenBy { it.label })
    .take(limit)
