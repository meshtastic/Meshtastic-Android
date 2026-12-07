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
package org.meshtastic.screenshots.docs.feature

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.PreviewLightDark
import com.android.tools.screenshot.PreviewTest
import org.meshtastic.feature.firmware.BootloaderReviewSample
import org.meshtastic.feature.firmware.CheckingStatePreview
import org.meshtastic.feature.firmware.ErrorStatePreview
import org.meshtastic.feature.firmware.RadioCardSample
import org.meshtastic.feature.firmware.SendingStateSample
import org.meshtastic.feature.firmware.SuccessStatePreview
import org.meshtastic.feature.firmware.UpdateChecklistSample
import org.meshtastic.feature.firmware.UsbFirmwareSaveSample
import org.meshtastic.feature.firmware.VerifyingStatePreview

@PreviewTest
@PreviewLightDark
@Composable
fun ScreenshotFirmwareVerifying() {
    VerifyingStatePreview()
}

@PreviewTest
@PreviewLightDark
@Composable
fun ScreenshotFirmwareChecking() {
    CheckingStatePreview()
}

@PreviewTest
@PreviewLightDark
@Composable
fun ScreenshotFirmwareError() {
    ErrorStatePreview()
}

@PreviewTest
@PreviewLightDark
@Composable
fun ScreenshotFirmwareSuccess() {
    SuccessStatePreview()
}

@PreviewTest
@PreviewLightDark
@Composable
fun ScreenshotFirmwareChecklist() {
    UpdateChecklistSample()
}

@PreviewTest
@PreviewLightDark
@Composable
fun ScreenshotFirmwareSending() {
    SendingStateSample()
}

@PreviewTest
@PreviewLightDark
@Composable
fun ScreenshotFirmwareUsbSteps() {
    UsbFirmwareSaveSample()
}

@PreviewTest
@PreviewLightDark
@Composable
fun ScreenshotFirmwareBootloaderReview() {
    BootloaderReviewSample()
}

@PreviewTest
@PreviewLightDark
@Composable
fun ScreenshotFirmwareRadioCard() {
    RadioCardSample()
}
