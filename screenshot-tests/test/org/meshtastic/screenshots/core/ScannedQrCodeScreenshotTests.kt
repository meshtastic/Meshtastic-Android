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

import org.meshtastic.core.ui.qr.PreviewScannedQrCodeAddWithRoom
import org.meshtastic.core.ui.qr.PreviewScannedQrCodeReplaceFewChanges
import org.meshtastic.core.ui.qr.PreviewScannedQrCodeReplaceManyChanges
import org.meshtastic.screenshots.LightDark
import org.meshtastic.screenshots.Variant
import org.meshtastic.screenshots.capture
import kotlin.test.Test

class ScannedQrCodeScreenshotTests {
    // The channel import dialog keeps its title and its Cancel and confirm buttons on screen while the channels and the
    // list of changes scroll between them. The short-window and large-font references fail if the buttons are pushed
    // off.
    @Test
    fun screenshotScannedQrCodeReplaceManyChanges() =
        capture("ScannedQrCodeScreenshotTests/ScreenshotScannedQrCodeReplaceManyChanges", LightDark) {
            PreviewScannedQrCodeReplaceManyChanges()
        }

    // A fixed window height: a short dialog in an auto-sized preview is measured twice and records a clipped list.
    @Test
    fun screenshotScannedQrCodeReplaceFewChanges() = capture(
        "ScannedQrCodeScreenshotTests/ScreenshotScannedQrCodeReplaceFewChanges",
        listOf(
            Variant("phone - light", widthDp = 360, heightDp = 800),
            Variant("phone - dark", widthDp = 360, heightDp = 800, dark = true),
        ),
    ) {
        PreviewScannedQrCodeReplaceFewChanges()
    }

    @Test
    fun screenshotScannedQrCodeAddWithRoom() = capture(
        "ScannedQrCodeScreenshotTests/ScreenshotScannedQrCodeAddWithRoom",
        listOf(
            Variant("phone - light", widthDp = 360, heightDp = 800),
            Variant("phone - dark", widthDp = 360, heightDp = 800, dark = true),
        ),
    ) {
        PreviewScannedQrCodeAddWithRoom()
    }

    @Test
    fun screenshotScannedQrCodeReplaceManyChangesShortPhone() = capture(
        "ScannedQrCodeScreenshotTests/ScreenshotScannedQrCodeReplaceManyChangesShortPhone",
        listOf(
            Variant("short phone - light", widthDp = 360, heightDp = 640),
            Variant("short phone - dark", widthDp = 360, heightDp = 640, dark = true),
        ),
    ) {
        PreviewScannedQrCodeReplaceManyChanges()
    }

    @Test
    fun screenshotScannedQrCodeReplaceManyChangesLargeFont() = capture(
        "ScannedQrCodeScreenshotTests/ScreenshotScannedQrCodeReplaceManyChangesLargeFont",
        listOf(Variant("short phone - font scale 2x", widthDp = 360, heightDp = 640, fontScale = 2.0f)),
    ) {
        PreviewScannedQrCodeReplaceManyChanges()
    }
}
