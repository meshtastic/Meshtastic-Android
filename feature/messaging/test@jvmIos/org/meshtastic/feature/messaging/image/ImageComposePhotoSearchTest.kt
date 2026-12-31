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

package org.meshtastic.feature.messaging.image

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import org.meshtastic.kim4.Im4EncodeOptionsBuilder
import org.meshtastic.kim4.Im4Encoder
import org.meshtastic.kim4.Im4Look
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val BLACK = 0xFF000000.toInt()
private const val PHOTO_SIDE = 32
private const val PHOTO_STEP = 8
private const val TILE = 8
private const val QUICK_BYTES = 100

/**
 * Tests that search a photo with the real encoder. They take seconds each in a browser, which gives a module's tests 30
 * seconds in all, so they run on the JVM and iOS only.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ImageComposePhotoSearchTest : ImageComposeViewModelFixture() {
    @Test
    fun choosingAnAlternativeSurvivesAnEdit() = run {
        val viewModel = viewModel()
        viewModel.setPhoto(tiles())
        advanceUntilIdle()
        val winner = assertIs<EncodeState.Fits>(viewModel.state.value.encode).encoding
        val other = viewModel.state.value.choices.first { it !== winner }
        viewModel.onAction(ImageAction.Choose(other))

        viewModel.add(dot(10f))
        advanceUntilIdle()

        val next = assertIs<EncodeState.Fits>(viewModel.state.value.encode)
        assertEquals(colorBand(other.photoColors), colorBand(next.encoding.photoColors))
        assertTrue(viewModel.state.value.choices.map { colorBand(it.photoColors) }.toSet().size > 1)
        assertEquals(Im4Look.Automatic, viewModel.state.value.sketch.look)
    }

    @Test
    fun theRowKeepsItsBandsInOrderWhileSearching() = run {
        val viewModel = viewModel(encoder = quickly())
        viewModel.setPhoto(tiles())
        advanceUntilIdle()
        val rows = mutableListOf<List<Int>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { state -> rows += state.choices.map { it.photoColors } }
        }

        viewModel.add(dot(10f))
        advanceUntilIdle()

        val before = rows.first().map(::colorBand).toSet()
        val after = rows.last().map(::colorBand).toSet()
        rows.forEach { row ->
            assertEquals(row.sorted(), row)
            assertTrue(row.map(::colorBand).containsAll(before intersect after), "A band left the row: $rows")
        }
    }

    @Test
    fun replacingThePhotoKeepsThePickedBand() = run {
        val viewModel = viewModel(encoder = quickly())
        viewModel.setPhoto(tiles())
        advanceUntilIdle()
        val other = viewModel.state.value.choices.first { it !== viewModel.state.value.marked }
        viewModel.onAction(ImageAction.Choose(other))

        viewModel.setPhoto(tiles())

        assertEquals(colorBand(other.photoColors), viewModel.state.value.sketch.band)
        // Nothing here waits for the second photo's encode.
        viewModel.onAction(ImageAction.RemovePhoto)
    }

    @Test
    fun sendBeforeRefinedSendsWhatIsShown() = run {
        val viewModel = viewModel(encoder = quickly())
        var shown: ByteArray? = null
        val watcher =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.state.collect {
                    val fits = it.encode as? EncodeState.Fits
                    if (shown == null && fits != null && !fits.refined) {
                        shown = fits.encoding.toByteArray()
                        viewModel.send()
                    }
                }
            }

        viewModel.setPhoto(tiles())
        advanceUntilIdle()
        watcher.cancel()

        val refined = assertIs<EncodeState.Fits>(viewModel.state.value.encode)
        assertFalse(refined.encoding.toByteArray().contentEquals(shown), "Refining has to change the bytes")
        assertContentEquals(shown, sent.single())
    }

    // A gradient in flat tiles, which the encoder searches much faster than a smooth one.
    private fun tiles() = ArgbPhoto(
        PHOTO_SIDE,
        PHOTO_SIDE,
        IntArray(PHOTO_SIDE * PHOTO_SIDE) {
            val red = it % PHOTO_SIDE / TILE * TILE * PHOTO_STEP
            val green = it / PHOTO_SIDE / TILE * TILE * PHOTO_STEP
            BLACK or (red shl 16) or (green shl 8) or 0x80
        },
    )

    /** A tight budget and one look, which the encoder gets through in a fraction of the time. */
    private fun quickly() = SketchEncoder { sketch, _ ->
        Im4Encoder.start(sketch, Im4EncodeOptionsBuilder(QUICK_BYTES).apply { look(Im4Look.Photo) }.build())
    }
}
