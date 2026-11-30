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
package org.meshtastic.feature.settings.util

import org.meshtastic.proto.Config
import org.meshtastic.proto.FieldMetadata
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.node_info_broadcast_secs
import org.meshtastic.proto.publish_interval_secs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DurationPolicyTest {

    @Test
    fun resolveDurationBounds_readsSchemaMinForNodeInfoBroadcastSecs() {
        val bounds = resolveDurationBounds(Config.DeviceConfig.node_info_broadcast_secs, allowsZero = true)

        assertEquals(3600, bounds.min)
        assertEquals(Int.MAX_VALUE, bounds.max)
        assertTrue(bounds.allowsZero)
        assertTrue(bounds.hasSchemaMin)
        assertFalse(bounds.hasSchemaMax)
    }

    @Test
    fun resolveDurationBounds_readsSchemaMinWithoutZeroForMapPublish() {
        val bounds = resolveDurationBounds(ModuleConfig.MapReportSettings.publish_interval_secs, allowsZero = false)

        assertEquals(3600, bounds.min)
        assertEquals(Int.MAX_VALUE, bounds.max)
        assertFalse(bounds.allowsZero)
        assertTrue(bounds.hasSchemaMin)
        assertFalse(bounds.hasSchemaMax)
    }

    @Test
    fun resolveDurationBounds_handlesUnboundedAndInvertedMetadata() {
        val unbounded = resolveDurationBounds(null, allowsZero = false)
        assertEquals(0, unbounded.min)
        assertEquals(Int.MAX_VALUE, unbounded.max)
        assertFalse(unbounded.hasSchemaMin)
        assertFalse(unbounded.hasSchemaMax)

        val inverted =
            resolveDurationBounds(FieldMetadata.Builder().min_value(100.0).max_value(10.0).build(), allowsZero = false)
        assertEquals(0, inverted.min)
        assertEquals(Int.MAX_VALUE, inverted.max)
        assertFalse(inverted.hasSchemaMin)
        assertFalse(inverted.hasSchemaMax)
    }

    @Test
    fun parseDurationInput_validatesFormatAndRangeWithAllowsZero() {
        val bounds = resolveDurationBounds(Config.DeviceConfig.node_info_broadcast_secs, allowsZero = true)

        assertEquals(DurationParseResult.Valid(0), parseDurationInput("0", bounds))
        assertEquals(DurationParseResult.Valid(3600), parseDurationInput(" 3600 ", bounds))
        assertEquals(DurationParseResult.Valid(5400), parseDurationInput("5400", bounds))
        assertIs<DurationParseResult.OutOfRange>(parseDurationInput("3599", bounds))
        assertIs<DurationParseResult.OutOfRange>(parseDurationInput("60", bounds))
        assertEquals(DurationParseResult.InvalidFormat, parseDurationInput("", bounds))
        assertEquals(DurationParseResult.InvalidFormat, parseDurationInput("-5", bounds))
        assertEquals(DurationParseResult.InvalidFormat, parseDurationInput("12abc", bounds))
        assertIs<DurationParseResult.OutOfRange>(parseDurationInput("2147483648", bounds))
    }

    @Test
    fun parseDurationInput_rejectsZeroWhenAllowsZeroIsFalse() {
        val bounds = resolveDurationBounds(ModuleConfig.MapReportSettings.publish_interval_secs, allowsZero = false)

        assertIs<DurationParseResult.OutOfRange>(parseDurationInput("0", bounds))
        assertEquals(DurationParseResult.Valid(3600), parseDurationInput("3600", bounds))
    }

    @Test
    fun parseDurationInput_unboundedRejectsOverflowAsInvalidFormat() {
        val bounds = resolveDurationBounds(null, allowsZero = true)

        assertEquals(DurationParseResult.Valid(0), parseDurationInput("0", bounds))
        assertEquals(DurationParseResult.Valid(Int.MAX_VALUE), parseDurationInput(Int.MAX_VALUE.toString(), bounds))
        assertEquals(DurationParseResult.InvalidFormat, parseDurationInput("2147483648", bounds))
    }

    @Test
    fun formatDurationPreview_formatsMinutesHoursDays() {
        assertNull(formatDurationPreview(0))
        assertNull(formatDurationPreview(59))
        assertEquals("1m", formatDurationPreview(60))
        assertEquals("1m 30s", formatDurationPreview(90))
        assertEquals("1h 30m", formatDurationPreview(5400))
        assertEquals("1d", formatDurationPreview(86_400))
        assertEquals("1d 1h 1m 1s", formatDurationPreview(90_061))
        assertNull(formatDurationPreview(Int.MAX_VALUE))
    }
}
