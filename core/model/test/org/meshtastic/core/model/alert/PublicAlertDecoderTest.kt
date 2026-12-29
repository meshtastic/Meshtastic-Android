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
package org.meshtastic.core.model.alert

import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PublicAlertDecoderTest {

    @Test
    fun decodes_the_tornado_test_alert_fields() {
        val alert = decoded(TORNADO_TEST)

        assertEquals(410632124, alert.alertId)
        assertEquals(1797980400L, alert.revision)
        assertEquals(AlertStatus.Test, alert.status)
        assertFalse(alert.cancelled)
        assertEquals("TOR", alert.eventCode)
        assertEquals(AlertSeverity.Extreme, alert.severity)
        assertEquals(AlertUrgency.Immediate, alert.urgency)
        assertEquals(AlertCertainty.Observed, alert.certainty)
        assertEquals(1797980400L, alert.issued)
        assertEquals(2700L, alert.expiresAfter)
        assertEquals(listOf("040031"), alert.area.regionCodes)
        assertEquals("TEST Comanche, OK", alert.area.description)
        assertTrue(alert.hasIssuerId)
        assertEquals(1, alert.textId)
    }

    @Test
    fun decodes_the_cancellation_as_cancelled_with_its_own_revision() {
        val cancel = decoded(TORNADO_CANCEL)

        assertTrue(cancel.cancelled)
        assertEquals(1797981600L, cancel.revision)
        assertEquals(410632124, cancel.alertId)
        assertEquals(9, cancel.textId)
    }

    @Test
    fun radar_packets_return_null() {
        assertNull(decodePublicAlert(RADAR_MAP_LAYER.decodeHex()))
        assertNull(decodePublicAlert(RADAR_AREA_ONLY.decodeHex()))
    }

    @Test
    fun every_truncation_of_an_alert_returns_null_without_throwing() {
        val payload = TORNADO_TEST.decodeHex()
        for (length in 0 until payload.size) {
            assertNull(decodePublicAlert(payload.substring(0, length)))
        }
    }

    @Test
    fun every_single_flipped_byte_never_throws() {
        val bytes = TORNADO_TEST.decodeHex().toByteArray()
        for (index in bytes.indices) {
            val flipped = bytes.copyOf()
            flipped[index] = (flipped[index].toInt() xor FLIP_MASK).toByte()
            decodePublicAlert(flipped.toByteString())
        }
    }

    private companion object {
        const val FLIP_MASK = 0xFF
    }
}
