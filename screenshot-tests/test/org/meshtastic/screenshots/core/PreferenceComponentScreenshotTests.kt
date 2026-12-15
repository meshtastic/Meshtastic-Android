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

import org.meshtastic.core.ui.component.BitwisePreferencePreview
import org.meshtastic.core.ui.component.DropDownPreferencePreview
import org.meshtastic.core.ui.component.EditIPv4PreferencePreview
import org.meshtastic.core.ui.component.EditListPreferencePreview
import org.meshtastic.core.ui.component.EditPasswordPreferencePreview
import org.meshtastic.core.ui.component.EditTextPreferencePreview
import org.meshtastic.core.ui.component.ElevationInfoPreview
import org.meshtastic.core.ui.component.IAQScalePreview
import org.meshtastic.core.ui.component.IconInfoPreview
import org.meshtastic.core.ui.component.NodeChipPreview
import org.meshtastic.core.ui.component.PositionPrecisionPreferencePreview
import org.meshtastic.core.ui.component.PreferenceCategoryPreview
import org.meshtastic.core.ui.component.PreviewAllSecurityIconsWithDialog
import org.meshtastic.core.ui.component.PreviewImportFABChannel
import org.meshtastic.core.ui.component.PreviewImportFABContact
import org.meshtastic.core.ui.component.RegularPreferencePreview
import org.meshtastic.core.ui.component.SliderPreferenceDisabledPreview
import org.meshtastic.core.ui.component.SliderPreferencePreview
import org.meshtastic.core.ui.component.SwitchPreferencePreview
import org.meshtastic.core.ui.component.TextDividerPreferencePreview
import org.meshtastic.screenshots.LightDark
import org.meshtastic.screenshots.capture
import kotlin.test.Test

class PreferenceComponentScreenshotTests {
    @Test
    fun screenshotSliderPreference() =
        capture("PreferenceComponentScreenshotTests/ScreenshotSliderPreference", LightDark) {
            SliderPreferencePreview()
        }

    @Test
    fun screenshotSliderPreferenceDisabled() =
        capture("PreferenceComponentScreenshotTests/ScreenshotSliderPreferenceDisabled", LightDark) {
            SliderPreferenceDisabledPreview()
        }

    @Test
    fun screenshotEditTextPreference() =
        capture("PreferenceComponentScreenshotTests/ScreenshotEditTextPreference", LightDark) {
            EditTextPreferencePreview()
        }

    @Test
    fun screenshotEditListPreference() =
        capture("PreferenceComponentScreenshotTests/ScreenshotEditListPreference", LightDark) {
            EditListPreferencePreview()
        }

    @Test
    fun screenshotSwitchPreference() =
        capture("PreferenceComponentScreenshotTests/ScreenshotSwitchPreference", LightDark) {
            SwitchPreferencePreview()
        }

    @Test
    fun screenshotBitwisePreference() =
        capture("PreferenceComponentScreenshotTests/ScreenshotBitwisePreference", LightDark) {
            BitwisePreferencePreview()
        }

    @Test
    fun screenshotPositionPrecisionPreference() =
        capture("PreferenceComponentScreenshotTests/ScreenshotPositionPrecisionPreference", LightDark) {
            PositionPrecisionPreferencePreview()
        }

    @Test
    fun screenshotRegularPreference() =
        capture("PreferenceComponentScreenshotTests/ScreenshotRegularPreference", LightDark) {
            RegularPreferencePreview()
        }

    @Test
    fun screenshotDropDownPreference() =
        capture("PreferenceComponentScreenshotTests/ScreenshotDropDownPreference", LightDark) {
            DropDownPreferencePreview()
        }

    @Test
    fun screenshotEditIPv4Preference() =
        capture("PreferenceComponentScreenshotTests/ScreenshotEditIPv4Preference", LightDark) {
            EditIPv4PreferencePreview()
        }

    @Test
    fun screenshotEditPasswordPreference() =
        capture("PreferenceComponentScreenshotTests/ScreenshotEditPasswordPreference", LightDark) {
            EditPasswordPreferencePreview()
        }

    @Test
    fun screenshotPreferenceCategory() =
        capture("PreferenceComponentScreenshotTests/ScreenshotPreferenceCategory", LightDark) {
            PreferenceCategoryPreview()
        }

    @Test
    fun screenshotTextDividerPreference() =
        capture("PreferenceComponentScreenshotTests/ScreenshotTextDividerPreference", LightDark) {
            TextDividerPreferencePreview()
        }

    @Test
    fun screenshotElevationInfo() =
        capture("PreferenceComponentScreenshotTests/ScreenshotElevationInfo", LightDark) { ElevationInfoPreview() }

    @Test
    fun screenshotAllSecurityIcons() =
        capture("PreferenceComponentScreenshotTests/ScreenshotAllSecurityIcons", LightDark) {
            PreviewAllSecurityIconsWithDialog()
        }

    @Test
    fun screenshotIAQScale() =
        capture("PreferenceComponentScreenshotTests/ScreenshotIAQScale", LightDark) { IAQScalePreview() }

    @Test
    fun screenshotNodeChip() =
        capture("PreferenceComponentScreenshotTests/ScreenshotNodeChip", LightDark) { NodeChipPreview() }

    @Test
    fun screenshotIconInfo() =
        capture("PreferenceComponentScreenshotTests/ScreenshotIconInfo", LightDark) { IconInfoPreview() }

    @Test
    fun screenshotImportFABContact() =
        capture("PreferenceComponentScreenshotTests/ScreenshotImportFABContact", LightDark) {
            PreviewImportFABContact()
        }

    @Test
    fun screenshotImportFABChannel() =
        capture("PreferenceComponentScreenshotTests/ScreenshotImportFABChannel", LightDark) {
            PreviewImportFABChannel()
        }
}
