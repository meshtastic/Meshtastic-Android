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

import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs

/**
 * Golden PNG store and tolerant comparison.
 *
 * Goldens live in `screenshot-tests/goldens/<id>.png`. With `SCREENSHOTS_RECORD=1` (or `-Dscreenshots.record=true`) a
 * missing or differing golden is rewritten and the case passes; otherwise a difference fails the case and writes
 * `<id>_actual.png` and `<id>_diff.png` under `screenshot-tests/build/screenshots/`. Goldens render with bundled fonts
 * and a pinned clock (`Hermetic`), and the Linux CI job is the gate; elsewhere the compare is skipped unless
 * `SCREENSHOTS_ANY_OS=1`.
 */
object Golden {
    /** A pixel differs when any channel is further than this from the golden (of 255); absorbs anti-aliasing noise. */
    const val CHANNEL_TOLERANCE = 8

    /** A case fails when more than this fraction of its pixels differ. */
    const val MAX_DIFF_FRACTION = 0.0005

    val record: Boolean =
        System.getenv("SCREENSHOTS_RECORD") == "1" || System.getProperty("screenshots.record") == "true"

    val moduleDir: File by lazy {
        System.getenv("SCREENSHOTS_MODULE_DIR")?.let(::File)
            ?: generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                .firstNotNullOfOrNull { dir ->
                    dir.takeIf { File(it, "screenshot-tests/module.yaml").exists() }?.resolve("screenshot-tests")
                        ?: dir.takeIf { it.name == "screenshot-tests" && File(it, "module.yaml").exists() }
                }
            ?: error("cannot find the screenshot-tests module from ${System.getProperty("user.dir")}")
    }

    val goldenDir: File
        get() = moduleDir.resolve("goldens")

    /** Goldens are rendered on Linux; the rasterizer differs elsewhere, so a compare there would only report noise. */
    private val comparable: Boolean =
        System.getProperty("os.name").startsWith("Linux") || System.getenv("SCREENSHOTS_ANY_OS") == "1"

    fun assertMatches(id: String, actual: BufferedImage) {
        if (!comparable && !record) return
        val golden = goldenDir.resolve("$id.png")
        val outcome = if (golden.exists()) compare(ImageIO.read(golden), actual) else Outcome.Missing
        if (outcome is Outcome.Match) return
        if (record) {
            golden.parentFile.mkdirs()
            ImageIO.write(actual, "png", golden)
            return
        }
        val out = moduleDir.resolve("build/screenshots")
        val actualFile = out.resolve("${id}_actual.png").also { it.parentFile.mkdirs() }
        ImageIO.write(actual, "png", actualFile)
        when (outcome) {
            Outcome.Missing -> error("no golden for $id; record it with SCREENSHOTS_RECORD=1 (actual: $actualFile)")

            is Outcome.SizeChanged ->
                error("$id changed size from ${outcome.expected} to ${outcome.actual} (actual: $actualFile)")

            is Outcome.Differs -> {
                val diffFile = out.resolve("${id}_diff.png")
                ImageIO.write(outcome.diff, "png", diffFile)
                error(
                    "$id differs from its golden in ${outcome.pixels} of ${outcome.total} pixels " +
                        "(actual: $actualFile, diff: $diffFile)",
                )
            }

            Outcome.Match -> Unit
        }
    }

    sealed interface Outcome {
        data object Match : Outcome

        data object Missing : Outcome

        data class SizeChanged(val expected: String, val actual: String) : Outcome

        data class Differs(val pixels: Int, val total: Int, val diff: BufferedImage) : Outcome
    }

    fun compare(expected: BufferedImage, actual: BufferedImage): Outcome {
        if (expected.width != actual.width || expected.height != actual.height) {
            return Outcome.SizeChanged("${expected.width}x${expected.height}", "${actual.width}x${actual.height}")
        }
        val diff = BufferedImage(actual.width, actual.height, BufferedImage.TYPE_INT_ARGB)
        var differing = 0
        for (y in 0 until actual.height) {
            for (x in 0 until actual.width) {
                val e = expected.getRGB(x, y)
                val a = actual.getRGB(x, y)
                val far =
                    (0..24 step 8).any { shift ->
                        abs(((e ushr shift) and 0xFF) - ((a ushr shift) and 0xFF)) > CHANNEL_TOLERANCE
                    }
                if (far) {
                    differing++
                    diff.setRGB(x, y, RED)
                } else {
                    diff.setRGB(x, y, (a and 0x00FFFFFF) or FADED_ALPHA)
                }
            }
        }
        val total = actual.width * actual.height
        return if (differing > total * MAX_DIFF_FRACTION) Outcome.Differs(differing, total, diff) else Outcome.Match
    }

    private const val RED = 0xFFFF0000.toInt()
    private const val FADED_ALPHA = 0x40000000
}
