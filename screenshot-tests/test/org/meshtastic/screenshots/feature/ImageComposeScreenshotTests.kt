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

package org.meshtastic.screenshots.feature

import androidx.compose.runtime.Composable
import org.meshtastic.feature.messaging.image.ImageComposeAdjustSample
import org.meshtastic.feature.messaging.image.ImageComposeCloseNoDraftSample
import org.meshtastic.feature.messaging.image.ImageComposeCloseSample
import org.meshtastic.feature.messaging.image.ImageComposeCropSample
import org.meshtastic.feature.messaging.image.ImageComposeDrawingSample
import org.meshtastic.feature.messaging.image.ImageComposeEmptySample
import org.meshtastic.feature.messaging.image.ImageComposeLandscapeSample
import org.meshtastic.feature.messaging.image.ImageComposeLandscapeTypingSample
import org.meshtastic.feature.messaging.image.ImageComposePhotoSample
import org.meshtastic.feature.messaging.image.ImageComposeSelectedCaptionSample
import org.meshtastic.feature.messaging.image.ImageComposeSelectedSample
import org.meshtastic.feature.messaging.image.ImageComposeTooBigSample
import org.meshtastic.feature.messaging.image.ImageComposeTypingSample
import org.meshtastic.feature.messaging.image.ImageComposeWideSample
import org.meshtastic.screenshots.LightDark
import org.meshtastic.screenshots.Variant
import org.meshtastic.screenshots.capture
import kotlin.test.Test

class ImageComposeScreenshotTests {
    private fun screen(name: String, content: @Composable () -> Unit) =
        capture("ImageComposeScreenshotTests/ScreenshotImageCompose$name", LightDark, content = content)

    private fun tall(name: String, content: @Composable () -> Unit) = capture(
        "ImageComposeScreenshotTests/ScreenshotImageCompose$name",
        listOf(Variant("Light", widthDp = 411, heightDp = 1100)),
        content = content,
    )

    @Test fun screenshotImageComposeEmpty() = screen("Empty") { ImageComposeEmptySample() }

    @Test fun screenshotImageComposeDrawing() = screen("Drawing") { ImageComposeDrawingSample() }

    @Test fun screenshotImageComposePhoto() = screen("Photo") { ImageComposePhotoSample() }

    @Test fun screenshotImageComposeCrop() = tall("Crop") { ImageComposeCropSample() }

    @Test fun screenshotImageComposeAdjust() = tall("Adjust") { ImageComposeAdjustSample() }

    @Test fun screenshotImageComposeClose() = screen("Close") { ImageComposeCloseSample() }

    @Test fun screenshotImageComposeCloseNoDraft() = screen("CloseNoDraft") { ImageComposeCloseNoDraftSample() }

    @Test fun screenshotImageComposeSelected() = screen("Selected") { ImageComposeSelectedSample() }

    @Test
    fun screenshotImageComposeSelectedCaption() = screen("SelectedCaption") { ImageComposeSelectedCaptionSample() }

    @Test fun screenshotImageComposeTyping() = screen("Typing") { ImageComposeTypingSample() }

    @Test fun screenshotImageComposeTooBig() = screen("TooBig") { ImageComposeTooBigSample() }

    @Test
    fun screenshotImageComposeWide() = capture(
        "ImageComposeScreenshotTests/ScreenshotImageComposeWide",
        listOf(Variant("Light", widthDp = 960, heightDp = 600)),
    ) {
        ImageComposeWideSample()
    }

    @Test
    fun screenshotImageComposeNarrow() = capture(
        "ImageComposeScreenshotTests/ScreenshotImageComposeNarrow",
        listOf(Variant("Light", widthDp = 360, heightDp = 800)),
    ) {
        ImageComposeDrawingSample()
    }

    @Test
    fun screenshotImageComposeLargeText() = capture(
        "ImageComposeScreenshotTests/ScreenshotImageComposeLargeText",
        listOf(Variant("Light", widthDp = 360, heightDp = 800, fontScale = 2f)),
    ) {
        ImageComposeDrawingSample()
    }

    @Test
    fun screenshotImageComposeLandscape() = capture(
        "ImageComposeScreenshotTests/ScreenshotImageComposeLandscape",
        // A Pixel 6a on its side, less the app's navigation rail.
        listOf(Variant("Light", widthDp = 834, heightDp = 387)),
    ) {
        ImageComposeLandscapeSample()
    }

    @Test
    fun screenshotImageComposeLandscapeTyping() = capture(
        "ImageComposeScreenshotTests/ScreenshotImageComposeLandscapeTyping",
        listOf(Variant("Light", widthDp = 914, heightDp = 128)),
    ) {
        ImageComposeLandscapeTypingSample()
    }
}
