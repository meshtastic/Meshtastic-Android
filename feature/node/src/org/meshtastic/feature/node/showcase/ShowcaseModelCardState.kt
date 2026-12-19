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
package org.meshtastic.feature.node.showcase

import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.DeviceLink
import org.meshtastic.core.model.visibleFor

/** What the card for a model on a Showcase table says: an example of a device, not a node on the mesh. */
data class ShowcaseModelCardState(
    val title: String,
    val makerName: String,
    /** The other devices drawn with the same model, e.g. a board also sold in a kit. */
    val otherDeviceNames: List<String>,
    /** The chip family, when every device drawn with the model shares one. */
    val architecture: String?,
    /** Where to buy one, the maker's own links first. */
    val links: List<DeviceLink>,
) {
    companion object {
        /** A card floats beside the model, so it offers a short list. */
        const val MAX_LINKS = 6

        /**
         * The card for a model titled [title] by [makerName], drawn for [deviceNames] (the titled device first) that
         * build as [platformioTargets]. [hardware] and [links] are the app's whole lists; [regionCode] is the user's.
         */
        fun of(
            title: String,
            makerName: String,
            deviceNames: List<String>,
            platformioTargets: List<String>,
            hardware: List<DeviceHardware>,
            links: List<DeviceLink>,
            regionCode: String,
        ): ShowcaseModelCardState = ShowcaseModelCardState(
            title = title,
            makerName = makerName,
            otherDeviceNames = deviceNames.drop(1),
            architecture =
            hardware
                .filter { it.platformioTarget in platformioTargets }
                .takeIf { known ->
                    platformioTargets.all { target -> known.any { it.platformioTarget == target } }
                }
                ?.map { it.architecture }
                ?.distinct()
                ?.singleOrNull()
                ?.takeIf { it.isNotBlank() },
            links = links.visibleFor(platformioTargets, regionCode, MAX_LINKS),
        )
    }
}
