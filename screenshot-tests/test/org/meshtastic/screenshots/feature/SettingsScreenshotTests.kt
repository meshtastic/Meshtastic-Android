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

import org.meshtastic.feature.settings.appfunctions.PreviewAppFunctionsSettings
import org.meshtastic.feature.settings.component.NodeLayoutSettingsCompactMinimalPreview
import org.meshtastic.feature.settings.component.NodeLayoutSettingsCompactPreview
import org.meshtastic.feature.settings.component.NodeLayoutSettingsCompletePreview
import org.meshtastic.feature.settings.component.NotificationSectionPreview
import org.meshtastic.feature.settings.component.SampleNodeCompactAllFieldsPreview
import org.meshtastic.feature.settings.component.SampleNodeCompactNameOnlyPreview
import org.meshtastic.feature.settings.component.SampleNodeCompactSignalOnlyPreview
import org.meshtastic.feature.settings.component.SampleNodeCompactToggleMatrixPreview
import org.meshtastic.feature.settings.component.SampleNodeCompleteDirectSignalPreview
import org.meshtastic.feature.settings.component.SampleNodeCompleteFahrenheitPreview
import org.meshtastic.feature.settings.component.SampleNodeCompleteImperialPreview
import org.meshtastic.feature.settings.component.SampleNodeCompletePreview
import org.meshtastic.feature.settings.component.SampleNodeCompleteToggleMatrixPreview
import org.meshtastic.feature.settings.radio.channel.ChannelShareAddPreview
import org.meshtastic.feature.settings.radio.channel.ChannelShareReplacePreview
import org.meshtastic.feature.settings.radio.component.MqttTopicFinderFinishedPreview
import org.meshtastic.feature.settings.radio.component.MqttTopicFinderListeningPreview
import org.meshtastic.feature.settings.radio.component.PacketAuthenticityBalancedPreview
import org.meshtastic.feature.settings.radio.component.PacketAuthenticityDefaultPreview
import org.meshtastic.feature.settings.radio.component.PacketAuthenticityStrictConfirmationPreview
import org.meshtastic.feature.settings.radio.component.PacketAuthenticityStrictPreview
import org.meshtastic.feature.settings.radio.component.PacketAuthenticityUnsupportedPreview
import org.meshtastic.feature.settings.radio.component.TakConfigCardPreview
import org.meshtastic.feature.settings.radio.component.TakServerSectionConnectedPreview
import org.meshtastic.feature.settings.radio.component.TakServerSectionDisabledPreview
import org.meshtastic.feature.settings.radio.component.TakServerSectionEnabledPreview
import org.meshtastic.feature.settings.radio.component.TakServerSectionFailedPreview
import org.meshtastic.feature.settings.radio.component.TakTestCardIdlePreview
import org.meshtastic.feature.settings.radio.component.TakTestCardResultsPreview
import org.meshtastic.feature.settings.radio.component.TakTestCardRunningPreview
import org.meshtastic.feature.settings.search.SettingsSearchNoResultsPreview
import org.meshtastic.feature.settings.search.SettingsSearchResultsPreview
import org.meshtastic.screenshots.LightDark
import org.meshtastic.screenshots.capture
import kotlin.test.Test

class SettingsScreenshotTests {
    @Test
    fun screenshotNotificationSection() =
        capture("SettingsScreenshotTests/ScreenshotNotificationSection", LightDark) { NotificationSectionPreview() }

    @Test
    fun screenshotTakConfigCard() =
        capture("SettingsScreenshotTests/ScreenshotTakConfigCard", LightDark) { TakConfigCardPreview() }

    @Test
    fun screenshotTakServerSectionDisabled() =
        capture("SettingsScreenshotTests/ScreenshotTakServerSectionDisabled", LightDark) {
            TakServerSectionDisabledPreview()
        }

    @Test
    fun screenshotTakServerSectionEnabled() =
        capture("SettingsScreenshotTests/ScreenshotTakServerSectionEnabled", LightDark) {
            TakServerSectionEnabledPreview()
        }

    @Test
    fun screenshotTakServerSectionConnected() =
        capture("SettingsScreenshotTests/ScreenshotTakServerSectionConnected", LightDark) {
            TakServerSectionConnectedPreview()
        }

    @Test
    fun screenshotTakServerSectionFailed() =
        capture("SettingsScreenshotTests/ScreenshotTakServerSectionFailed", LightDark) {
            TakServerSectionFailedPreview()
        }

    @Test
    fun screenshotTakTestCardIdle() =
        capture("SettingsScreenshotTests/ScreenshotTakTestCardIdle", LightDark) { TakTestCardIdlePreview() }

    @Test
    fun screenshotTakTestCardRunning() =
        capture("SettingsScreenshotTests/ScreenshotTakTestCardRunning", LightDark) { TakTestCardRunningPreview() }

    @Test
    fun screenshotTakTestCardResults() =
        capture("SettingsScreenshotTests/ScreenshotTakTestCardResults", LightDark) { TakTestCardResultsPreview() }

    @Test
    fun screenshotPacketAuthenticityDefault() =
        capture("SettingsScreenshotTests/ScreenshotPacketAuthenticityDefault", LightDark) {
            PacketAuthenticityDefaultPreview()
        }

    @Test
    fun screenshotPacketAuthenticityBalanced() =
        capture("SettingsScreenshotTests/ScreenshotPacketAuthenticityBalanced", LightDark) {
            PacketAuthenticityBalancedPreview()
        }

    @Test
    fun screenshotPacketAuthenticityStrict() =
        capture("SettingsScreenshotTests/ScreenshotPacketAuthenticityStrict", LightDark) {
            PacketAuthenticityStrictPreview()
        }

    @Test
    fun screenshotPacketAuthenticityUnsupported() =
        capture("SettingsScreenshotTests/ScreenshotPacketAuthenticityUnsupported", LightDark) {
            PacketAuthenticityUnsupportedPreview()
        }

    @Test
    fun screenshotPacketAuthenticityStrictConfirmation() =
        capture("SettingsScreenshotTests/ScreenshotPacketAuthenticityStrictConfirmation", LightDark) {
            PacketAuthenticityStrictConfirmationPreview()
        }

    // ---------------------------------------------------------------------------
    // Node layout settings screenshots
    // ---------------------------------------------------------------------------
    @Test
    fun screenshotNodeLayoutSettingsCompact() =
        capture("SettingsScreenshotTests/ScreenshotNodeLayoutSettingsCompact", LightDark) {
            NodeLayoutSettingsCompactPreview()
        }

    @Test
    fun screenshotNodeLayoutSettingsComplete() =
        capture("SettingsScreenshotTests/ScreenshotNodeLayoutSettingsComplete", LightDark) {
            NodeLayoutSettingsCompletePreview()
        }

    @Test
    fun screenshotNodeLayoutSettingsCompactMinimal() =
        capture("SettingsScreenshotTests/ScreenshotNodeLayoutSettingsCompactMinimal", LightDark) {
            NodeLayoutSettingsCompactMinimalPreview()
        }

    // ---------------------------------------------------------------------------
    // Isolated sample node screenshots
    // ---------------------------------------------------------------------------
    @Test
    fun screenshotSampleNodeComplete() =
        capture("SettingsScreenshotTests/ScreenshotSampleNodeComplete", LightDark) { SampleNodeCompletePreview() }

    @Test
    fun screenshotSampleNodeCompleteDirectSignal() =
        capture("SettingsScreenshotTests/ScreenshotSampleNodeCompleteDirectSignal", LightDark) {
            SampleNodeCompleteDirectSignalPreview()
        }

    @Test
    fun screenshotSampleNodeCompactAllFields() =
        capture("SettingsScreenshotTests/ScreenshotSampleNodeCompactAllFields", LightDark) {
            SampleNodeCompactAllFieldsPreview()
        }

    @Test
    fun screenshotSampleNodeCompactSignalOnly() =
        capture("SettingsScreenshotTests/ScreenshotSampleNodeCompactSignalOnly", LightDark) {
            SampleNodeCompactSignalOnlyPreview()
        }

    @Test
    fun screenshotSampleNodeCompactNameOnly() =
        capture("SettingsScreenshotTests/ScreenshotSampleNodeCompactNameOnly", LightDark) {
            SampleNodeCompactNameOnlyPreview()
        }

    @Test
    fun screenshotSampleNodeCompleteFahrenheit() =
        capture("SettingsScreenshotTests/ScreenshotSampleNodeCompleteFahrenheit", LightDark) {
            SampleNodeCompleteFahrenheitPreview()
        }

    @Test
    fun screenshotSampleNodeCompleteImperial() =
        capture("SettingsScreenshotTests/ScreenshotSampleNodeCompleteImperial", LightDark) {
            SampleNodeCompleteImperialPreview()
        }

    @Test
    fun screenshotSampleNodeCompactToggleMatrix() =
        capture("SettingsScreenshotTests/ScreenshotSampleNodeCompactToggleMatrix", LightDark) {
            SampleNodeCompactToggleMatrixPreview()
        }

    @Test
    fun screenshotSampleNodeCompleteToggleMatrix() =
        capture("SettingsScreenshotTests/ScreenshotSampleNodeCompleteToggleMatrix", LightDark) {
            SampleNodeCompleteToggleMatrixPreview()
        }

    @Test
    fun screenshotAppFunctionsSettings() =
        capture("SettingsScreenshotTests/ScreenshotAppFunctionsSettings", LightDark) { PreviewAppFunctionsSettings() }

    @Test
    fun screenshotSettingsSearchResults() =
        capture("SettingsScreenshotTests/ScreenshotSettingsSearchResults", LightDark) { SettingsSearchResultsPreview() }

    @Test
    fun screenshotSettingsSearchNoResults() =
        capture("SettingsScreenshotTests/ScreenshotSettingsSearchNoResults", LightDark) {
            SettingsSearchNoResultsPreview()
        }

    @Test
    fun screenshotMqttTopicFinderFinished() =
        capture("SettingsScreenshotTests/ScreenshotMqttTopicFinderFinished", LightDark) {
            MqttTopicFinderFinishedPreview()
        }

    @Test
    fun screenshotMqttTopicFinderListening() =
        capture("SettingsScreenshotTests/ScreenshotMqttTopicFinderListening", LightDark) {
            MqttTopicFinderListeningPreview()
        }

    @Test
    fun screenshotChannelShareReplace() =
        capture("SettingsScreenshotTests/ScreenshotChannelShareReplace", LightDark) { ChannelShareReplacePreview() }

    @Test
    fun screenshotChannelShareAdd() =
        capture("SettingsScreenshotTests/ScreenshotChannelShareAdd", LightDark) { ChannelShareAddPreview() }
}
