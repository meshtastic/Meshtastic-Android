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

/*
 * Copyright (c) $YEAR Meshtastic LLC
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

package org.meshtastic.screenshots.core

import androidx.compose.material3.Surface
import org.meshtastic.core.model.Node
import org.meshtastic.core.ui.component.ChannelInfoPreview
import org.meshtastic.core.ui.component.ChannelItemPreview
import org.meshtastic.core.ui.component.ChannelSelectionPreview
import org.meshtastic.core.ui.component.DistanceInfoPreview
import org.meshtastic.core.ui.component.HopsInfoPreview
import org.meshtastic.core.ui.component.LastHeardInfoPreview
import org.meshtastic.core.ui.component.ListItemDisabledPreview
import org.meshtastic.core.ui.component.ListItemPreview
import org.meshtastic.core.ui.component.MaterialBatteryInfo
import org.meshtastic.core.ui.component.MaterialBluetoothSignalInfo
import org.meshtastic.core.ui.component.SignalInfo
import org.meshtastic.core.ui.component.SwitchListItemPreview
import org.meshtastic.core.ui.component.TitledCardPreview
import org.meshtastic.core.ui.component.preview.NodePreviewParameterProvider
import org.meshtastic.core.ui.theme.AppThemePreviewWrapper
import org.meshtastic.screenshots.LightDark
import org.meshtastic.screenshots.capture
import kotlin.test.Test

class ComponentScreenshotTests {
    @Test
    fun screenshotChannelItem() =
        capture("ComponentScreenshotTests/ScreenshotChannelItem", LightDark) { ChannelItemPreview() }

    @Test
    fun screenshotChannelSelection() =
        capture("ComponentScreenshotTests/ScreenshotChannelSelection", LightDark) { ChannelSelectionPreview() }

    @Test
    fun screenshotListItem() = capture("ComponentScreenshotTests/ScreenshotListItem", LightDark) { ListItemPreview() }

    @Test
    fun screenshotListItemDisabled() =
        capture("ComponentScreenshotTests/ScreenshotListItemDisabled", LightDark) { ListItemDisabledPreview() }

    @Test
    fun screenshotSwitchListItem() =
        capture("ComponentScreenshotTests/ScreenshotSwitchListItem", LightDark) { SwitchListItemPreview() }

    @Test
    fun screenshotHopsInfo() = capture("ComponentScreenshotTests/ScreenshotHopsInfo", LightDark) { HopsInfoPreview() }

    @Test
    fun screenshotSignalInfoSimple() =
        capture("ComponentScreenshotTests/ScreenshotSignalInfoSimple", LightDark, wrapper = AppThemePreviewWrapper()) {
            SignalInfo(node = Node(num = 1, lastHeard = 0, channel = 0, snr = 12.5F, rssi = -42, hopsAway = 0))
        }

    @Test
    fun screenshotSignalInfo() = NodePreviewParameterProvider().values.forEachIndexed { index, node ->
        capture(
            "ComponentScreenshotTests/ScreenshotSignalInfo$index",
            LightDark,
            wrapper = AppThemePreviewWrapper(),
        ) {
            SignalInfo(node = node)
        }
    }

    @Test
    fun screenshotDistanceInfo() =
        capture("ComponentScreenshotTests/ScreenshotDistanceInfo", LightDark) { DistanceInfoPreview() }

    @Test
    fun screenshotLastHeardInfo() =
        capture("ComponentScreenshotTests/ScreenshotLastHeardInfo", LightDark) { LastHeardInfoPreview() }

    @Test
    fun screenshotMaterialBatteryInfo() = capture(
        "ComponentScreenshotTests/ScreenshotMaterialBatteryInfo",
        LightDark,
        wrapper = AppThemePreviewWrapper(),
    ) {
        MaterialBatteryInfo(level = 85, voltage = 3.7F)
    }

    @Test
    fun screenshotTitledCard() =
        capture("ComponentScreenshotTests/ScreenshotTitledCard", LightDark) { TitledCardPreview() }

    @Test
    fun screenshotChannelInfo() =
        capture("ComponentScreenshotTests/ScreenshotChannelInfo", LightDark) { ChannelInfoPreview() }

    @Test
    fun screenshotMaterialBluetoothSignalInfo() = capture(
        "ComponentScreenshotTests/ScreenshotMaterialBluetoothSignalInfo",
        LightDark,
        wrapper = AppThemePreviewWrapper(),
    ) {
        Surface { MaterialBluetoothSignalInfo(rssi = -65) }
    }
}
