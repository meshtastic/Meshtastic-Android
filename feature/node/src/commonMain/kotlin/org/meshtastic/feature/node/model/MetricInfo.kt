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
package org.meshtastic.feature.node.model

import androidx.compose.ui.graphics.vector.ImageVector
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.ui.component.IndexScale

/** A single labelled reading rendered as one info card; the icon comes from either a vector or a drawable resource. */
internal sealed interface MetricInfo {
    val label: StringResource
    val value: String
    val rotateIcon: Float

    /** 1-based channel number appended to the resolved [label], for one-card-per-channel readings. */
    val channelNumber: Int?

    /** Free text shown in place of the resolved [label], e.g. a user-chosen power channel name. */
    val customLabel: String?
        get() = null

    /** A banded index reading, drawn on its scale's bar with a tap to open the scale's legend. */
    val index: IndexReading?
        get() = null
}

/** [value] on [scale], for a card that shows an index rather than a measurement. */
internal data class IndexReading(val value: Int, val scale: IndexScale)

internal data class VectorMetricInfo(
    override val label: StringResource,
    override val value: String,
    val icon: ImageVector,
    override val rotateIcon: Float = 0f,
    override val channelNumber: Int? = null,
    override val customLabel: String? = null,
    override val index: IndexReading? = null,
) : MetricInfo

internal data class DrawableMetricInfo(
    override val label: StringResource,
    override val value: String,
    val icon: DrawableResource,
    override val rotateIcon: Float = 0f,
    override val channelNumber: Int? = null,
) : MetricInfo
