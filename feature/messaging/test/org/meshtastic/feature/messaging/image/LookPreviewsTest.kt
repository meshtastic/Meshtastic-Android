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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import org.meshtastic.kim4.Im4Encoder
import org.meshtastic.kim4.Im4Look
import org.meshtastic.kim4.im4Sketch

private const val INK = 0xFF000000.toInt()

@OptIn(ExperimentalCoroutinesApi::class)
class LookPreviewsTest : ImageComposeViewModelFixture() {
    private val small = im4Sketch(SKETCH_SIDE, SKETCH_SIDE) { dot(10f, 10f, INK, 10f) }

    @Test
    fun lookPreviewsAreMadeOnlyWhileLookIsOpenAndDroppedOnAChange() = run {
        val viewModel = viewModel(encoder = { _, options -> Im4Encoder.start(small, options) })
        viewModel.onAction(ImageAction.SelectPhotoGroup(PhotoGroup.Crop))
        viewModel.setPhoto(ArgbPhoto(2, 2, IntArray(4) { INK }))
        advanceUntilIdle()
        assertTrue(viewModel.state.value.looks.documents.isEmpty())

        viewModel.onAction(ImageAction.SelectPhotoGroup(PhotoGroup.Look))
        advanceUntilIdle()
        val made = viewModel.state.value
        assertEquals(Im4Look.entries.toSet(), made.looks.of(made.sketch).keys)

        viewModel.onAction(ImageAction.Adjust(PhotoAdjust(brightness = 0.5f)))
        val changed = viewModel.state.value
        assertTrue(changed.looks.of(changed.sketch).isEmpty())
    }
}
