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
package org.meshtastic.core.common.util

/** Validates if the given string is a valid network address (IP or domain), ignoring surrounding whitespace. */
fun String?.isValidAddress(): Boolean {
    val value = this?.trim()
    return when {
        value.isNullOrEmpty() -> false
        value == LOCALHOST -> true
        IPV4_PATTERN.matches(value) -> isValidIpv4(value)
        value.contains(':') -> isValidIpv6(value)
        else -> value.length <= MAX_DOMAIN_LENGTH && DOMAIN_PATTERN.matches(value)
    }
}

private val IPV4_PATTERN = Regex("^(?:\\d{1,3}\\.){3}\\d{1,3}${'$'}")
private val DOMAIN_PATTERN = Regex("^(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.)+[A-Za-z]{2,63}${'$'}")

// No IP-parsing API is common to every target, so this follows RFC 4291 section 2.2 directly: eight hex groups, or
// fewer with one "::" standing for at least one zero group, where a dotted IPv4 tail takes the place of the last two.
private fun isValidIpv6(value: String): Boolean {
    val tail = value.substringAfterLast(':')
    val hasIpv4Tail = '.' in tail
    val groupCount = if (hasIpv4Tail) IPV6_GROUPS - 2 else IPV6_GROUPS
    val head =
        if (!hasIpv4Tail) value else value.dropLast(tail.length).let { if (it.endsWith("::")) it else it.dropLast(1) }
    val halves = head.split("::")
    val groups = halves.flatMap { half -> if (half.isEmpty()) emptyList() else half.split(':') }
    val countFits = if (halves.size == 2) groups.size < groupCount else groups.size == groupCount
    return (!hasIpv4Tail || isValidIpv4(tail)) &&
        halves.size <= 2 &&
        groups.all { group -> group.length in 1..MAX_IPV6_GROUP_LENGTH && group.all(::isHexDigit) } &&
        countFits
}

private fun isValidIpv4(value: String): Boolean =
    IPV4_PATTERN.matches(value) && value.split('.').all { segment -> segment.toIntOrNull() in 0..MAX_IPV4_SEGMENT }

private fun isHexDigit(char: Char): Boolean = char in '0'..'9' || char.lowercaseChar() in 'a'..'f'

private const val IPV6_GROUPS = 8
private const val MAX_IPV6_GROUP_LENGTH = 4
private const val MAX_IPV4_SEGMENT = 255
private const val MAX_DOMAIN_LENGTH = 253
private const val LOCALHOST = "localhost"
