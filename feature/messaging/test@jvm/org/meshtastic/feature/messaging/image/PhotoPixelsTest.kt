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

import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A 32 x 16 JPEG, red on the left and blue on the right, tagged with EXIF orientation 6 (turn 90 degrees clockwise).
 */
private const val TAGGED_JPEG =
    "/9j/4QAiRXhpZgAATU0AKgAAAAgAAQESAAMAAAABAAYAAAAAAAD/4AAQSkZJRgABAQAAAQABAAD/2wBDAAEBAQEBAQEBAQEBAQEB" +
        "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQH/2wBDAQEBAQEBAQEBAQEBAQEBAQEBAQEB" +
        "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQH/wAARCAAQACADAREAAhEBAxEB/8QAFQABAQAAAAAA" +
        "AAAAAAAAAAAAAAn/xAAUEAEAAAAAAAAAAAAAAAAAAAAA/8QAFwEBAQEBAAAAAAAAAAAAAAAAAAsJCv/EABQRAQAAAAAAAAAAAAAA" +
        "AAAAAAD/2gAMAwEAAhEDEQA/AIvsp3fwAkOqoJr4CvCVepQAJDqqCa+A/9k="

class PhotoPixelsTest {
    @Test
    fun aPhotoIsTurnedAsItsExifTagSays() {
        val photo = assertNotNull(decodePhoto(Base64.decode(TAGGED_JPEG), maxSide = 16))

        assertEquals(8, photo.width)
        assertEquals(16, photo.height)
        val top = photo.argb.first()
        val bottom = photo.argb.last()
        assertTrue((top shr 16 and 0xFF) > 200 && (top and 0xFF) < 60, "The left half, red, belongs at the top")
        assertTrue((bottom and 0xFF) > 200 && (bottom shr 16 and 0xFF) < 60, "The right half belongs at the bottom")
    }
}
