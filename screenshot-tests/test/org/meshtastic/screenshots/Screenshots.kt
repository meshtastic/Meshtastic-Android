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

package org.meshtastic.screenshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.SystemTheme
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.tooling.preview.PreviewWrapperProvider
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.meshtastic.core.ui.theme.LocalEventTheme
import org.meshtastic.core.ui.theme.LocalMonospaceFontFamily
import java.awt.image.BufferedImage

/**
 * One rendering of a preview: a named window size (dp; null width is the phone width, null height wraps), theme, font
 * scale and layout direction.
 */
data class Variant(
    val name: String,
    val widthDp: Int? = null,
    val heightDp: Int? = null,
    val dark: Boolean = false,
    val fontScale: Float = 1f,
    val rtl: Boolean = false,
)

/** The `@PreviewLightDark` pair: the default phone-width, content-height window in each theme. */
val LightDark = listOf(Variant("Light"), Variant("Dark", dark = true))

// The density and window the Gradle-era references were recorded at (a 1080 x 2400 px phone, 420 dpi).
private const val DENSITY = 2.625f
private const val PHONE_WIDTH_PX = 1080
private const val PHONE_HEIGHT_PX = 2400
private const val TAG = "screenshot"

// Compose 1.13 marks LocalSystemTheme deprecated with no replacement; it is the only way to pin isSystemInDarkTheme().
@OptIn(InternalComposeUiApi::class)
@Suppress("DEPRECATION")
private fun systemTheme(dark: Boolean) = LocalSystemTheme provides if (dark) SystemTheme.Dark else SystemTheme.Light

/**
 * Renders [content] once per [variant] on the desktop test host and checks each against its golden, named
 * `<id>_<variant>.png`. A variant with no height wraps its content, as an auto-sized preview does. Content that
 * finishes off the test clock (the markdown renderer parses on a background dispatcher) names a [readyText] to wait
 * for.
 */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
fun capture(
    id: String,
    variants: List<Variant>,
    wrapper: PreviewWrapperProvider? = null,
    readyText: String? = null,
    content: @Composable () -> Unit,
) {
    for (variant in variants) {
        val widthPx = variant.widthDp?.let { Math.round(it * DENSITY) } ?: PHONE_WIDTH_PX
        val heightPx = variant.heightDp?.let { Math.round(it * DENSITY) } ?: PHONE_HEIGHT_PX
        Hermetic.pinClock()
        runSkikoComposeUiTest(size = Size(widthPx.toFloat(), heightPx.toFloat()), density = Density(DENSITY)) {
            mainClock.autoAdvance = false
            setContent {
                val density = Density(DENSITY, variant.fontScale)
                CompositionLocalProvider(
                    systemTheme(variant.dark),
                    LocalDensity provides density,
                    LocalLayoutDirection provides if (variant.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    LocalEventTheme provides Hermetic.eventTheme,
                    LocalMonospaceFontFamily provides Hermetic.robotoMono,
                ) {
                    Box(Modifier.wrapContentSize(Alignment.TopStart)) {
                        val size =
                            if (variant.heightDp != null) {
                                Modifier.size(variant.widthDp!!.dp, variant.heightDp.dp)
                            } else {
                                Modifier.width(Dp(widthPx / DENSITY))
                            }
                        Box(Modifier.testTag(TAG).then(size)) {
                            if (wrapper != null) wrapper.Wrap(content) else content()
                        }
                    }
                }
            }
            waitForIdle()
            if (readyText != null) {
                waitUntil(timeoutMillis = READY_TIMEOUT_MS) {
                    mainClock.advanceTimeByFrame()
                    onAllNodesWithText(readyText, substring = true, useUnmergedTree = true)
                        .fetchSemanticsNodes()
                        .isNotEmpty()
                }
            }
            mainClock.advanceTimeBy(SETTLE_MS)
            // A dialog draws in a root of its own, so the content box is empty and the capture is the largest root.
            val box = onAllNodesWithTag(TAG, useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()?.size
            val roots = onAllNodes(isRoot()).fetchSemanticsNodes()
            val largest = roots.indices.maxByOrNull { roots[it].size.width.toLong() * roots[it].size.height }
            val image =
                when {
                    box != null && box.width > 0 && box.height > 0 ->
                        onAllNodesWithTag(TAG, useUnmergedTree = true).onFirst().captureToImage().toAwtImage()

                    largest != null && roots[largest].size.width > 0 && roots[largest].size.height > 0 ->
                        onAllNodes(isRoot())[largest].captureToImage().toAwtImage()

                    // Content that draws nothing: a surface has no zero-sized image, so it is recorded as one pixel.
                    else -> BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB)
                }
            Golden.assertMatches("${id}_${variant.name.replace(Regex("[^A-Za-z0-9]+"), "-")}", image)
        }
    }
}

private const val SETTLE_MS = 500L
private const val READY_TIMEOUT_MS = 10_000L
