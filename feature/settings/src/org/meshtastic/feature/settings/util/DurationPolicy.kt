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

import org.meshtastic.proto.FieldMetadata

private const val SECONDS_PER_MINUTE = 60
private const val SECONDS_PER_HOUR = 3600
private const val SECONDS_PER_DAY = 86_400

/** Native unit of a duration configuration field. */
enum class DurationUnit {
    SECONDS,
    MILLISECONDS,
}

/**
 * Validated numeric bounds for custom duration entry.
 *
 * @property min Inclusive lower bound for non-zero durations (`0` when the schema declares no minimum).
 * @property max Inclusive upper bound (`Int.MAX_VALUE` when the schema declares no maximum).
 * @property allowsZero Whether `0` (Unset / Disabled) is valid even when [min] > 0.
 * @property hasSchemaMin Whether [min] came from the protobuf field metadata.
 * @property hasSchemaMax Whether [max] came from the protobuf field metadata or an explicit caller cap.
 */
data class DurationBounds(
    val min: Int,
    val max: Int,
    val allowsZero: Boolean,
    val hasSchemaMin: Boolean,
    val hasSchemaMax: Boolean,
) {
    /** Whether [value] satisfies these bounds. */
    fun isValid(value: Int): Boolean = (allowsZero && value == 0) || value in min..max
}

/** Result of parsing and validating user text input against [DurationBounds]. */
sealed interface DurationParseResult {
    data class Valid(val value: Int) : DurationParseResult

    data object InvalidFormat : DurationParseResult

    data class OutOfRange(val bounds: DurationBounds) : DurationParseResult
}

/**
 * Resolves [DurationBounds] from optional protobuf [metadata], whether the field's preset list allows `0` (Unset), and
 * an optional explicit [maxOverride] cap (for example, a nanopb `int_size` storage limit not reflected in proto
 * `FieldMetadata`). When both `metadata` and [maxOverride] specify a maximum, the tighter cap applies. Inverted bounds
 * (`min > max`) are treated as unbounded rather than locking the user out.
 */
fun resolveDurationBounds(metadata: FieldMetadata?, allowsZero: Boolean, maxOverride: Int? = null): DurationBounds {
    val rawMin = metadata?.minIntValue?.coerceAtLeast(0)
    val rawMax = listOfNotNull(metadata?.maxIntValue?.coerceAtLeast(0), maxOverride?.coerceAtLeast(0)).minOrNull()
    val invalidSchemaBounds = rawMin != null && rawMax != null && rawMin > rawMax
    val min = if (invalidSchemaBounds) 0 else rawMin ?: 0
    val max = if (invalidSchemaBounds) Int.MAX_VALUE else rawMax ?: Int.MAX_VALUE
    return DurationBounds(
        min = min,
        max = max,
        allowsZero = allowsZero,
        hasSchemaMin = !invalidSchemaBounds && rawMin != null,
        hasSchemaMax = !invalidSchemaBounds && rawMax != null,
    )
}

/** Parses [input] as a non-negative whole number within `0..Int.MAX_VALUE` and validates it against [bounds]. */
fun parseDurationInput(input: String, bounds: DurationBounds): DurationParseResult {
    val trimmed = input.trim()
    val parsed =
        if (trimmed.isNotEmpty() && trimmed.all { it in '0'..'9' }) {
            trimmed.toLongOrNull()
        } else {
            null
        }
    return when {
        trimmed.isEmpty() || !trimmed.all { it in '0'..'9' } -> DurationParseResult.InvalidFormat

        parsed == null || parsed !in 0L..Int.MAX_VALUE.toLong() ->
            if (bounds.hasSchemaMin || bounds.hasSchemaMax) {
                DurationParseResult.OutOfRange(bounds)
            } else {
                DurationParseResult.InvalidFormat
            }

        bounds.isValid(parsed.toInt()) -> DurationParseResult.Valid(parsed.toInt())

        else -> DurationParseResult.OutOfRange(bounds)
    }
}

/** Decomposed calendar components of a duration in seconds for localized formatting. */
data class DurationParts(val days: Int, val hours: Int, val minutes: Int, val seconds: Int)

/**
 * Breaks [seconds] into days, hours, minutes, and remaining seconds, or returns null when [seconds] is under one minute
 * or equals `Int.MAX_VALUE` (Always On).
 */
fun decomposeDuration(seconds: Int): DurationParts? {
    if (seconds < SECONDS_PER_MINUTE || seconds == Int.MAX_VALUE) return null
    var remaining = seconds
    val days = remaining / SECONDS_PER_DAY
    remaining %= SECONDS_PER_DAY
    val hours = remaining / SECONDS_PER_HOUR
    remaining %= SECONDS_PER_HOUR
    val minutes = remaining / SECONDS_PER_MINUTE
    val secs = remaining % SECONDS_PER_MINUTE
    return DurationParts(days = days, hours = hours, minutes = minutes, seconds = secs)
}
