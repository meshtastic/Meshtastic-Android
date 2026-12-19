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
package org.meshtastic.feature.map.terrain.tiles3d

import kotlin.math.max

/** Whether and how long a fetched tile may be kept, from its response headers. */
sealed interface TileCachePolicy {
    /** Keep nothing: use the response once. */
    data object DoNotStore : TileCachePolicy

    /**
     * Serve from the cache until [freshUntilEpochSeconds]; until [staleUntilEpochSeconds] it may still be shown while a
     * refetch runs (`stale-while-revalidate`). Delete it after that; it is never kept for offline use.
     */
    data class Store(val freshUntilEpochSeconds: Long, val staleUntilEpochSeconds: Long) : TileCachePolicy
}

/**
 * The cache policy for one response as a private cache (RFC 9111): `no-store` and `no-cache` keep nothing, `private` is
 * allowed, `s-maxage` is for shared caches and ignored, and `max-age` wins over `Expires`. A response with no freshness
 * information is not kept, since the Map Tiles policies allow caching only as the headers permit.
 */
fun tileCachePolicy(
    cacheControl: String?,
    age: String?,
    expires: String?,
    date: String?,
    nowEpochSeconds: Long,
): TileCachePolicy {
    val directives =
        cacheControl
            .orEmpty()
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .associate {
                it.substringBefore('=').trim().lowercase() to it.substringAfter('=', "").trim().trim('"')
            }
    val lifetime =
        when {
            "no-store" in directives || "no-cache" in directives -> null
            "max-age" in directives -> directives["max-age"]?.toLongOrNull()
            expires != null -> (parseHttpDate(expires) ?: 0L) - (date?.let(::parseHttpDate) ?: nowEpochSeconds)
            else -> null
        }
    val currentAge = max(age?.trim()?.toLongOrNull() ?: 0L, 0L)
    val freshUntil = nowEpochSeconds + (lifetime ?: 0L) - currentAge
    val staleWindow =
        if ("must-revalidate" in directives) 0L else directives["stale-while-revalidate"]?.toLongOrNull() ?: 0L
    val staleUntil = freshUntil + max(staleWindow, 0L)
    return if (lifetime == null || staleUntil <= nowEpochSeconds) {
        TileCachePolicy.DoNotStore
    } else {
        TileCachePolicy.Store(freshUntil, staleUntil)
    }
}

private val IMF_FIXDATE = Regex("""^[A-Za-z]{3}, (\d{2}) ([A-Za-z]{3}) (\d{4}) (\d{2}):(\d{2}):(\d{2}) GMT$""")
private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
private const val DATE_FIELDS = 3
private const val SECONDS_PER_DAY = 86_400L
private const val SECONDS_PER_HOUR = 3_600L
private const val SECONDS_PER_MINUTE = 60L

/** Epoch seconds of an RFC 9110 IMF-fixdate, or null for any other form (which a cache treats as already expired). */
internal fun parseHttpDate(value: String): Long? {
    val match = IMF_FIXDATE.matchEntire(value.trim()) ?: return null
    val fields = match.groupValues.drop(1)
    val (day, monthName, year) = fields
    val (hour, minute, second) = fields.drop(DATE_FIELDS)
    val month = MONTHS.indexOf(monthName.lowercase()) + 1
    return if (month == 0) {
        null
    } else {
        daysFromCivil(year.toLong(), month, day.toInt()) * SECONDS_PER_DAY +
            hour.toLong() * SECONDS_PER_HOUR +
            minute.toLong() * SECONDS_PER_MINUTE +
            second.toLong()
    }
}

/** Days since 1970-01-01 of a proleptic Gregorian date (Howard Hinnant's days_from_civil). */
private fun daysFromCivil(year: Long, month: Int, day: Int): Long {
    val y = if (month <= 2) year - 1 else year
    val era = y.floorDiv(YEARS_PER_ERA)
    val yearOfEra = y - era * YEARS_PER_ERA
    val marchMonth = if (month > 2) month - MARCH else month + MONTHS_AFTER_MARCH
    val dayOfYear = (DAYS_PER_FIVE_MONTHS * marchMonth + 2) / FIVE_MONTHS + day - 1
    val dayOfEra = yearOfEra * DAYS_PER_YEAR + yearOfEra / LEAP_EVERY - yearOfEra / CENTURY + dayOfYear
    return era * DAYS_PER_ERA + dayOfEra - DAYS_FROM_ERA_TO_EPOCH
}

private const val YEARS_PER_ERA = 400L
private const val DAYS_PER_ERA = 146_097L
private const val DAYS_FROM_ERA_TO_EPOCH = 719_468L
private const val DAYS_PER_YEAR = 365L
private const val LEAP_EVERY = 4L
private const val CENTURY = 100L
private const val MARCH = 3
private const val MONTHS_AFTER_MARCH = 9
private const val DAYS_PER_FIVE_MONTHS = 153
private const val FIVE_MONTHS = 5
