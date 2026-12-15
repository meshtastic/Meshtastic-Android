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

import org.meshtastic.core.ui.qr.PreviewScannedQrCodeAddToFullRadio
import org.meshtastic.core.ui.share.PreviewSharedContactImportAlert
import org.meshtastic.core.ui.util.PreviewComposableAlert
import org.meshtastic.core.ui.util.PreviewHtmlAlert
import org.meshtastic.core.ui.util.PreviewIconAlert
import org.meshtastic.core.ui.util.PreviewMultipleChoiceAlert
import org.meshtastic.core.ui.util.PreviewNfcWriteFailedAlert
import org.meshtastic.core.ui.util.PreviewNfcWriteSuccessAlert
import org.meshtastic.core.ui.util.PreviewShareDialog
import org.meshtastic.core.ui.util.PreviewShareDialogWithNfc
import org.meshtastic.core.ui.util.PreviewTextAlert
import org.meshtastic.screenshots.LightDark
import org.meshtastic.screenshots.capture
import kotlin.test.Test

class AlertScreenshotTests {
    @Test
    fun screenshotTextAlert() = capture("AlertScreenshotTests/ScreenshotTextAlert", LightDark) { PreviewTextAlert() }

    @Test
    fun screenshotIconAlert() = capture("AlertScreenshotTests/ScreenshotIconAlert", LightDark) { PreviewIconAlert() }

    @Test
    fun screenshotHtmlAlert() = capture("AlertScreenshotTests/ScreenshotHtmlAlert", LightDark) { PreviewHtmlAlert() }

    @Test
    fun screenshotMultipleChoiceAlert() =
        capture("AlertScreenshotTests/ScreenshotMultipleChoiceAlert", LightDark) { PreviewMultipleChoiceAlert() }

    @Test
    fun screenshotComposableAlert() =
        capture("AlertScreenshotTests/ScreenshotComposableAlert", LightDark) { PreviewComposableAlert() }

    @Test
    fun screenshotNfcWriteSuccessAlert() =
        capture("AlertScreenshotTests/ScreenshotNfcWriteSuccessAlert", LightDark) { PreviewNfcWriteSuccessAlert() }

    @Test
    fun screenshotNfcWriteFailedAlert() =
        capture("AlertScreenshotTests/ScreenshotNfcWriteFailedAlert", LightDark) { PreviewNfcWriteFailedAlert() }

    @Test
    fun screenshotSharedContactImportAlert() =
        capture("AlertScreenshotTests/ScreenshotSharedContactImportAlert", LightDark) {
            PreviewSharedContactImportAlert()
        }

    @Test
    fun screenshotShareDialog() =
        capture("AlertScreenshotTests/ScreenshotShareDialog", LightDark) { PreviewShareDialog() }

    @Test
    fun screenshotShareDialogWithNfc() =
        capture("AlertScreenshotTests/ScreenshotShareDialogWithNfc", LightDark) { PreviewShareDialogWithNfc() }

    @Test
    fun screenshotScannedQrCodeAddToFullRadio() =
        capture("AlertScreenshotTests/ScreenshotScannedQrCodeAddToFullRadio", LightDark) {
            PreviewScannedQrCodeAddToFullRadio()
        }
}
