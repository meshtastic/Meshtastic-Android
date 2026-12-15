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

package org.meshtastic.screenshots.docs

import org.meshtastic.feature.firmware.BootloaderReviewSample
import org.meshtastic.feature.firmware.CheckingStatePreview
import org.meshtastic.feature.firmware.ErrorStatePreview
import org.meshtastic.feature.firmware.RadioCardSample
import org.meshtastic.feature.firmware.SendingStateSample
import org.meshtastic.feature.firmware.SuccessStatePreview
import org.meshtastic.feature.firmware.UpdateChecklistSample
import org.meshtastic.feature.firmware.UsbFirmwareSaveSample
import org.meshtastic.feature.firmware.VerifyingStatePreview
import org.meshtastic.screenshots.LightDark
import org.meshtastic.screenshots.capture
import kotlin.test.Test

class FirmwareScreenshotTests {
    @Test
    fun screenshotFirmwareVerifying() =
        capture("FirmwareScreenshotTests/ScreenshotFirmwareVerifying", LightDark) { VerifyingStatePreview() }

    @Test
    fun screenshotFirmwareChecking() =
        capture("FirmwareScreenshotTests/ScreenshotFirmwareChecking", LightDark) { CheckingStatePreview() }

    @Test
    fun screenshotFirmwareError() =
        capture("FirmwareScreenshotTests/ScreenshotFirmwareError", LightDark) { ErrorStatePreview() }

    @Test
    fun screenshotFirmwareSuccess() =
        capture("FirmwareScreenshotTests/ScreenshotFirmwareSuccess", LightDark) { SuccessStatePreview() }

    @Test
    fun screenshotFirmwareChecklist() =
        capture("FirmwareScreenshotTests/ScreenshotFirmwareChecklist", LightDark) { UpdateChecklistSample() }

    @Test
    fun screenshotFirmwareSending() =
        capture("FirmwareScreenshotTests/ScreenshotFirmwareSending", LightDark) { SendingStateSample() }

    @Test
    fun screenshotFirmwareUsbSteps() =
        capture("FirmwareScreenshotTests/ScreenshotFirmwareUsbSteps", LightDark) { UsbFirmwareSaveSample() }

    @Test
    fun screenshotFirmwareBootloaderReview() =
        capture("FirmwareScreenshotTests/ScreenshotFirmwareBootloaderReview", LightDark) { BootloaderReviewSample() }

    @Test
    fun screenshotFirmwareRadioCard() =
        capture("FirmwareScreenshotTests/ScreenshotFirmwareRadioCard", LightDark) { RadioCardSample() }
}
