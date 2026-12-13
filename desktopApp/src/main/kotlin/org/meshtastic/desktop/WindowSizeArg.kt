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
package org.meshtastic.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp

/** Debug builds only: open the window at `WxH` dp for this launch, without saving it over the restored bounds. */
internal const val WINDOW_SIZE_ARG = "--size"

private val WINDOW_SIZE_PATTERN = Regex("""(\d{1,5})x(\d{1,5})""")

/** Parses a `WxH` size in dp, such as `400x800`; null for anything else, including a zero dimension. */
internal fun parseWindowSize(value: String): DpSize? {
    val match = WINDOW_SIZE_PATTERN.matchEntire(value) ?: return null
    val width = match.groupValues[1].toInt()
    val height = match.groupValues[2].toInt()
    return if (width > 0 && height > 0) DpSize(width.dp, height.dp) else null
}

/**
 * The size given as `--size WxH` or `--size=WxH` in [args], or null when absent; a malformed one is reported on stderr.
 */
internal fun windowSizeArg(args: Array<String>): DpSize? {
    val inline = args.firstOrNull { it.startsWith("$WINDOW_SIZE_ARG=") }?.substringAfter('=')
    val index = args.indexOf(WINDOW_SIZE_ARG)
    if (inline == null && index < 0) return null
    val value = inline ?: args.getOrNull(index + 1)
    val size = value?.let(::parseWindowSize)
    if (size == null) {
        // The value is not echoed: a misplaced argument could be a channel link carrying its key.
        System.err.println("Ignoring $WINDOW_SIZE_ARG: expected WxH in dp, e.g. 400x800. Using the saved window size.")
    }
    return size
}
