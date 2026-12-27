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

import org.meshtastic.core.ui.component.KeyVerificationComparePreview
import org.meshtastic.core.ui.component.KeyVerificationEnterNumberPreview
import org.meshtastic.core.ui.component.KeyVerificationMismatchPreview
import org.meshtastic.core.ui.component.KeyVerificationShowNumberPreview
import org.meshtastic.core.ui.component.KeyVerificationVerifiedPreview
import org.meshtastic.core.ui.component.KeyVerificationWaitingPreview
import org.meshtastic.screenshots.LightDark
import org.meshtastic.screenshots.capture
import kotlin.test.Test

class KeyVerificationScreenshotTests {
    @Test
    fun screenshotKeyVerificationWaiting() =
        capture("KeyVerificationScreenshotTests/ScreenshotKeyVerificationWaiting", LightDark) {
            KeyVerificationWaitingPreview()
        }

    @Test
    fun screenshotKeyVerificationShowNumber() =
        capture("KeyVerificationScreenshotTests/ScreenshotKeyVerificationShowNumber", LightDark) {
            KeyVerificationShowNumberPreview()
        }

    @Test
    fun screenshotKeyVerificationEnterNumber() =
        capture("KeyVerificationScreenshotTests/ScreenshotKeyVerificationEnterNumber", LightDark) {
            KeyVerificationEnterNumberPreview()
        }

    @Test
    fun screenshotKeyVerificationCompare() =
        capture("KeyVerificationScreenshotTests/ScreenshotKeyVerificationCompare", LightDark) {
            KeyVerificationComparePreview()
        }

    @Test
    fun screenshotKeyVerificationVerified() =
        capture("KeyVerificationScreenshotTests/ScreenshotKeyVerificationVerified", LightDark) {
            KeyVerificationVerifiedPreview()
        }

    @Test
    fun screenshotKeyVerificationMismatch() =
        capture("KeyVerificationScreenshotTests/ScreenshotKeyVerificationMismatch", LightDark) {
            KeyVerificationMismatchPreview()
        }
}
