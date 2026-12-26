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
package org.meshtastic.core.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.DateFormatter
import org.meshtastic.core.model.ChannelOption
import org.meshtastic.core.model.util.TimeConstants
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.a11y_node_battery
import org.meshtastic.core.resources.a11y_node_distance_away
import org.meshtastic.core.resources.a11y_node_favorite
import org.meshtastic.core.resources.a11y_node_hops_count
import org.meshtastic.core.resources.a11y_node_last_heard
import org.meshtastic.core.resources.a11y_node_offline
import org.meshtastic.core.resources.a11y_node_online
import org.meshtastic.core.resources.a11y_node_role
import org.meshtastic.core.resources.a11y_node_signal
import org.meshtastic.core.resources.node_incomplete
import org.meshtastic.core.resources.now
import org.meshtastic.core.resources.unknown
import org.meshtastic.core.ui.util.formatAgo

private const val MAX_BATTERY_PERCENT = 100

/** Pre-resolved localized strings for TalkBack node descriptions. */
@Immutable
internal data class NodeDescriptionStrings(
    val online: String,
    val offline: String,
    val favorite: String,
    val lastHeard: String,
    val role: String,
    val hopsAway: String,
    val battery: String,
    val distanceAway: String,
    val signal: String,
    val unknown: String,
    val now: String,
    val incomplete: String,
)

/** Resolves [NodeDescriptionStrings] from Compose string resources, with the hop count's plural for [hopsAway]. */
@Composable
internal fun rememberNodeDescriptionStrings(hopsAway: Int): NodeDescriptionStrings = NodeDescriptionStrings(
    online = stringResource(Res.string.a11y_node_online),
    offline = stringResource(Res.string.a11y_node_offline),
    favorite = stringResource(Res.string.a11y_node_favorite),
    lastHeard = stringResource(Res.string.a11y_node_last_heard, "%s"),
    role = stringResource(Res.string.a11y_node_role, "%s"),
    hopsAway = pluralStringResource(Res.plurals.a11y_node_hops_count, hopsAway, hopsAway),
    battery = stringResource(Res.string.a11y_node_battery, 0),
    distanceAway = stringResource(Res.string.a11y_node_distance_away, "%s"),
    signal = stringResource(Res.string.a11y_node_signal, "%s"),
    unknown = stringResource(Res.string.unknown),
    now = stringResource(Res.string.now),
    incomplete = stringResource(Res.string.node_incomplete),
)

/** Builds a TalkBack-friendly description aggregating node state. Shared between [NodeItem] and [NodeItemCompact]. */
@Suppress("LongParameterList")
internal fun buildNodeDescription(
    name: String,
    isOnline: Boolean,
    isFavorite: Boolean,
    lastHeard: Int,
    role: String,
    hopsAway: Int,
    batteryLevel: Int?,
    distance: String?,
    snr: Float?,
    viaMqtt: Boolean,
    strings: NodeDescriptionStrings,
    lastHeardIsRelative: Boolean = true,
    snrLimit: Float = ChannelOption.DEFAULT.snrLimit,
    isUnknownUser: Boolean = false,
    badges: List<String> = emptyList(),
): String = buildString {
    append(name)
    if (isUnknownUser) {
        append(", ")
        append(strings.incomplete)
    }
    append(", ")
    append(if (isOnline) strings.online else strings.offline)
    if (isFavorite) {
        append(", ")
        append(strings.favorite)
    }
    badges.forEach { badge ->
        append(", ")
        append(badge)
    }
    if (lastHeard > 0) {
        val timeText =
            if (lastHeardIsRelative) {
                formatAgo(lastHeard, strings.unknown, strings.now)
            } else {
                DateFormatter.formatDateTime(lastHeard.toLong() * TimeConstants.MS_PER_SEC)
            }
        append(", ")
        append(strings.lastHeard.replace("%s", timeText))
    }
    append(", ")
    append(strings.role.replace("%s", role))
    if (hopsAway > 0) {
        append(", ")
        append(strings.hopsAway)
    }
    batteryLevel?.let {
        if (it in 1..MAX_BATTERY_PERCENT) {
            append(", ")
            append(strings.battery.replace("0", it.toString()))
        }
    }
    distance?.let {
        append(", ")
        append(strings.distanceAway.replace("%s", it))
    }
    // Rated from SNR alone: RSSI cannot indicate demodulability without the noise floor, and the old `rssi < 0` gate
    // suppressed the announcement for a genuine 0 dBm reading.
    if (hopsAway == 0 && !viaMqtt && snr != null) {
        val quality = determineSignalQuality(snr, snrLimit)
        append(", ")
        append(strings.signal.replace("%s", quality.name.lowercase()))
    }
}
