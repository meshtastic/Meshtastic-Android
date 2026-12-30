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

package org.meshtastic.screenshots.feature

import org.meshtastic.feature.node.component.AirQualityInfoCardsPreview
import org.meshtastic.feature.node.component.AirQualityInfoCardsStatusPreview
import org.meshtastic.feature.node.component.DeviceActionsLocalPreview
import org.meshtastic.feature.node.component.DeviceActionsRemotePreview
import org.meshtastic.feature.node.component.EnvironmentMetricsLightningPreview
import org.meshtastic.feature.node.component.EnvironmentMetricsPreview
import org.meshtastic.feature.node.component.HopHistogramContentPreview
import org.meshtastic.feature.node.component.HopHistogramEmptyPreview
import org.meshtastic.feature.node.component.NodeDetailsSectionKeyCollisionPreview
import org.meshtastic.feature.node.component.NodeDetailsSectionKeyMismatchPreview
import org.meshtastic.feature.node.component.NodeDetailsSectionPreview
import org.meshtastic.feature.node.component.NodeDetailsSectionSignedPreview
import org.meshtastic.feature.node.component.NodeDetailsSectionWithMakerDeviceHeroPreview
import org.meshtastic.feature.node.component.NodeFilterSearchBarEmptyPreview
import org.meshtastic.feature.node.component.NodeFilterSearchBarWithQueryPreview
import org.meshtastic.feature.node.component.NodeItemCompactActivePreview
import org.meshtastic.feature.node.component.NodeItemCompactAllFieldsPreview
import org.meshtastic.feature.node.component.NodeItemCompactMinimalPreview
import org.meshtastic.feature.node.component.NodeItemCompactOnlineRemotePreview
import org.meshtastic.feature.node.component.NodeItemCompactUnheardPreview
import org.meshtastic.feature.node.component.NodeItemCompactUnknownPreview
import org.meshtastic.feature.node.component.NodeItemCompleteActivePreview
import org.meshtastic.feature.node.component.NodeItemCompleteOnlineRemotePreview
import org.meshtastic.feature.node.component.NodeItemCompletePreview
import org.meshtastic.feature.node.component.NodeItemSignedPreview
import org.meshtastic.feature.node.component.NodeItemUnheardPreview
import org.meshtastic.feature.node.component.NodeItemUnknownPreview
import org.meshtastic.feature.node.component.PositionInlineContentPreview
import org.meshtastic.feature.node.component.PowerMetricsNoCurrentPreview
import org.meshtastic.feature.node.component.PowerMetricsPartialPreview
import org.meshtastic.feature.node.component.PowerMetricsPreview
import org.meshtastic.feature.node.component.SoilWaterMetricsPreview
import org.meshtastic.feature.node.component.TelemetricActionsSectionEmptyPreview
import org.meshtastic.feature.node.component.TelemetricActionsSectionLocalPreview
import org.meshtastic.feature.node.component.TelemetricActionsSectionPreview
import org.meshtastic.feature.node.component.UnheardNodesBannerPreview
import org.meshtastic.feature.node.detail.NodeDetailContentLoadingPreview
import org.meshtastic.feature.node.detail.NodeDetailContentLocalPreview
import org.meshtastic.feature.node.detail.NodeDetailContentMinimalPreview
import org.meshtastic.feature.node.detail.NodeDetailContentRemotePreview
import org.meshtastic.feature.node.metrics.DeviceMetricsCardPreview
import org.meshtastic.feature.node.metrics.LegendPreview
import org.meshtastic.feature.node.metrics.PreviewAirQualityCards
import org.meshtastic.feature.node.metrics.PreviewAirQualityCardsStatus
import org.meshtastic.feature.node.metrics.PreviewEnvironmentMetricsContent
import org.meshtastic.feature.node.metrics.PreviewEnvironmentMetricsContentLightning
import org.meshtastic.screenshots.LightDark
import org.meshtastic.screenshots.capture
import kotlin.test.Test

class NodeScreenshotTests {
    @Test
    fun screenshotDeviceActionsRemote() =
        capture("NodeScreenshotTests/ScreenshotDeviceActionsRemote", LightDark) { DeviceActionsRemotePreview() }

    @Test
    fun screenshotDeviceActionsLocal() =
        capture("NodeScreenshotTests/ScreenshotDeviceActionsLocal", LightDark) { DeviceActionsLocalPreview() }

    @Test
    fun screenshotTelemetricActionsSection() =
        capture("NodeScreenshotTests/ScreenshotTelemetricActionsSection", LightDark) {
            TelemetricActionsSectionPreview()
        }

    @Test
    fun screenshotTelemetricActionsSectionEmpty() =
        capture("NodeScreenshotTests/ScreenshotTelemetricActionsSectionEmpty", LightDark) {
            TelemetricActionsSectionEmptyPreview()
        }

    @Test
    fun screenshotTelemetricActionsSectionLocal() =
        capture("NodeScreenshotTests/ScreenshotTelemetricActionsSectionLocal", LightDark) {
            TelemetricActionsSectionLocalPreview()
        }

    @Test
    fun screenshotPositionInlineContent() =
        capture("NodeScreenshotTests/ScreenshotPositionInlineContent", LightDark) { PositionInlineContentPreview() }

    @Test
    fun screenshotEnvironmentMetricsCards() =
        capture("NodeScreenshotTests/ScreenshotEnvironmentMetricsCards", LightDark) { EnvironmentMetricsPreview() }

    @Test
    fun screenshotAirQualityInfoCards() =
        capture("NodeScreenshotTests/ScreenshotAirQualityInfoCards", LightDark) { AirQualityInfoCardsPreview() }

    @Test
    fun screenshotPowerMetrics() =
        capture("NodeScreenshotTests/ScreenshotPowerMetrics", LightDark) { PowerMetricsPreview() }

    @Test
    fun screenshotPowerMetricsPartial() =
        capture("NodeScreenshotTests/ScreenshotPowerMetricsPartial", LightDark) { PowerMetricsPartialPreview() }

    @Test
    fun screenshotPowerMetricsNoCurrent() =
        capture("NodeScreenshotTests/ScreenshotPowerMetricsNoCurrent", LightDark) { PowerMetricsNoCurrentPreview() }

    @Test
    fun screenshotNodeDetailsSection() =
        capture("NodeScreenshotTests/ScreenshotNodeDetailsSection", LightDark) { NodeDetailsSectionPreview() }

    @Test
    fun screenshotNodeDetailsSectionSigned() =
        capture("NodeScreenshotTests/ScreenshotNodeDetailsSectionSigned", LightDark) {
            NodeDetailsSectionSignedPreview()
        }

    @Test
    fun screenshotNodeDetailsSectionKeyMismatch() =
        capture("NodeScreenshotTests/ScreenshotNodeDetailsSectionKeyMismatch", LightDark) {
            NodeDetailsSectionKeyMismatchPreview()
        }

    @Test
    fun screenshotNodeDetailsSectionKeyCollision() =
        capture("NodeScreenshotTests/ScreenshotNodeDetailsSectionKeyCollision", LightDark) {
            NodeDetailsSectionKeyCollisionPreview()
        }

    @Test
    fun screenshotNodeDetailsSectionMakerHero() =
        capture("NodeScreenshotTests/ScreenshotNodeDetailsSectionMakerHero", LightDark) {
            NodeDetailsSectionWithMakerDeviceHeroPreview()
        }

    @Test
    fun screenshotNodeDetailContentRemote() =
        capture("NodeScreenshotTests/ScreenshotNodeDetailContentRemote", LightDark) { NodeDetailContentRemotePreview() }

    @Test
    fun screenshotNodeDetailContentLocal() =
        capture("NodeScreenshotTests/ScreenshotNodeDetailContentLocal", LightDark) { NodeDetailContentLocalPreview() }

    @Test
    fun screenshotNodeDetailContentLoading() =
        capture("NodeScreenshotTests/ScreenshotNodeDetailContentLoading", LightDark) {
            NodeDetailContentLoadingPreview()
        }

    @Test fun screenshotLegend() = capture("NodeScreenshotTests/ScreenshotLegend", LightDark) { LegendPreview() }

    @Test
    fun screenshotDeviceMetricsCard() =
        capture("NodeScreenshotTests/ScreenshotDeviceMetricsCard", LightDark) { DeviceMetricsCardPreview() }

    @Test
    fun screenshotEnvironmentMetricsContent() =
        capture("NodeScreenshotTests/ScreenshotEnvironmentMetricsContent", LightDark) {
            PreviewEnvironmentMetricsContent()
        }

    @Test
    fun screenshotAirQualityCards() =
        capture("NodeScreenshotTests/ScreenshotAirQualityCards", LightDark) { PreviewAirQualityCards() }

    // ---------------------------------------------------------------------------
    // Node list item screenshots (Complete + Compact densities)
    // ---------------------------------------------------------------------------
    @Test
    fun screenshotNodeItemComplete() =
        capture("NodeScreenshotTests/ScreenshotNodeItemComplete", LightDark) { NodeItemCompletePreview() }

    @Test
    fun screenshotNodeItemSigned() =
        capture("NodeScreenshotTests/ScreenshotNodeItemSigned", LightDark) { NodeItemSignedPreview() }

    @Test
    fun screenshotNodeItemUnknown() =
        capture("NodeScreenshotTests/ScreenshotNodeItemUnknown", LightDark) { NodeItemUnknownPreview() }

    @Test
    fun screenshotNodeItemCompactUnknown() =
        capture("NodeScreenshotTests/ScreenshotNodeItemCompactUnknown", LightDark) { NodeItemCompactUnknownPreview() }

    @Test
    fun screenshotNodeItemCompleteActive() =
        capture("NodeScreenshotTests/ScreenshotNodeItemCompleteActive", LightDark) { NodeItemCompleteActivePreview() }

    @Test
    fun screenshotNodeItemCompactAllFields() =
        capture("NodeScreenshotTests/ScreenshotNodeItemCompactAllFields", LightDark) {
            NodeItemCompactAllFieldsPreview()
        }

    @Test
    fun screenshotNodeItemCompactMinimal() =
        capture("NodeScreenshotTests/ScreenshotNodeItemCompactMinimal", LightDark) { NodeItemCompactMinimalPreview() }

    @Test
    fun screenshotNodeItemCompactActive() =
        capture("NodeScreenshotTests/ScreenshotNodeItemCompactActive", LightDark) { NodeItemCompactActivePreview() }

    @Test
    fun screenshotNodeItemCompactOnlineRemote() =
        capture("NodeScreenshotTests/ScreenshotNodeItemCompactOnlineRemote", LightDark) {
            NodeItemCompactOnlineRemotePreview()
        }

    @Test
    fun screenshotNodeItemCompleteOnlineRemote() =
        capture("NodeScreenshotTests/ScreenshotNodeItemCompleteOnlineRemote", LightDark) {
            NodeItemCompleteOnlineRemotePreview()
        }

    @Test
    fun screenshotNodeDetailContentMinimal() =
        capture("NodeScreenshotTests/ScreenshotNodeDetailContentMinimal", LightDark) {
            NodeDetailContentMinimalPreview()
        }

    // ---------------------------------------------------------------------------
    // Nodes-per-hop histogram (issue #5745)
    // ---------------------------------------------------------------------------
    @Test
    fun screenshotHopHistogramContent() =
        capture("NodeScreenshotTests/ScreenshotHopHistogramContent", LightDark) { HopHistogramContentPreview() }

    @Test
    fun screenshotHopHistogramEmpty() =
        capture("NodeScreenshotTests/ScreenshotHopHistogramEmpty", LightDark) { HopHistogramEmptyPreview() }

    @Test
    fun screenshotNodeItemUnheard() =
        capture("NodeScreenshotTests/ScreenshotNodeItemUnheard", LightDark) { NodeItemUnheardPreview() }

    @Test
    fun screenshotUnheardNodesBanner() =
        capture("NodeScreenshotTests/ScreenshotUnheardNodesBanner", LightDark) { UnheardNodesBannerPreview() }

    @Test
    fun screenshotNodeItemCompactUnheard() =
        capture("NodeScreenshotTests/ScreenshotNodeItemCompactUnheard", LightDark) { NodeItemCompactUnheardPreview() }

    // ---------------------------------------------------------------------------
    // Soil & water chemistry, lightning and PM sensor status (PR #7237)
    // ---------------------------------------------------------------------------
    @Test
    fun screenshotSoilWaterMetrics() =
        capture("NodeScreenshotTests/ScreenshotSoilWaterMetrics", LightDark) { SoilWaterMetricsPreview() }

    @Test
    fun screenshotEnvironmentMetricsLightning() =
        capture("NodeScreenshotTests/ScreenshotEnvironmentMetricsLightning", LightDark) {
            EnvironmentMetricsLightningPreview()
        }

    @Test
    fun screenshotAirQualityInfoCardsStatus() =
        capture("NodeScreenshotTests/ScreenshotAirQualityInfoCardsStatus", LightDark) {
            AirQualityInfoCardsStatusPreview()
        }

    @Test
    fun screenshotEnvironmentMetricsContentLightning() =
        capture("NodeScreenshotTests/ScreenshotEnvironmentMetricsContentLightning", LightDark) {
            PreviewEnvironmentMetricsContentLightning()
        }

    @Test
    fun screenshotAirQualityCardsStatus() =
        capture("NodeScreenshotTests/ScreenshotAirQualityCardsStatus", LightDark) { PreviewAirQualityCardsStatus() }

    @Test
    fun screenshotNodeFilterSearchBarEmpty() =
        capture("NodeScreenshotTests/ScreenshotNodeFilterSearchBarEmpty", LightDark) {
            NodeFilterSearchBarEmptyPreview()
        }

    @Test
    fun screenshotNodeFilterSearchBarWithQuery() =
        capture("NodeScreenshotTests/ScreenshotNodeFilterSearchBarWithQuery", LightDark) {
            NodeFilterSearchBarWithQueryPreview()
        }
}
