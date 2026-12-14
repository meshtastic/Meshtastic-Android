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
package org.meshtastic.feature.widget

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.DateFormatter
import org.meshtastic.core.resources.formatDuration
import org.meshtastic.core.ui.util.formatAgo
import kotlin.time.DurationUnit

/**
 * A string a layout decision names without resolving it, so the decision can be read on the JVM. [resolve] turns it
 * into the translated text inside a widget composition.
 */
internal sealed interface WidgetText {
    data class Literal(val text: String) : WidgetText

    /** [args] are [WidgetText] or plain format arguments. */
    data class Resource(val res: StringResource, val args: List<Any> = emptyList()) : WidgetText

    data class Elapsed(val seconds: Long, val smallest: DurationUnit) : WidgetText

    data class ShortDate(val millis: Long) : WidgetText

    data class Ago(val epochSeconds: Int) : WidgetText

    /** Empty parts are left out, so a missing label does not leave a stray separator. */
    data class Joined(val parts: List<WidgetText>, val separator: String) : WidgetText
}

internal fun String.asText(): WidgetText = WidgetText.Literal(this)

internal fun StringResource.asText(vararg args: Any): WidgetText = WidgetText.Resource(this, args.toList())

@Composable
internal fun WidgetText.resolve(): String = when (this) {
    is WidgetText.Literal -> text
    is WidgetText.Resource -> resolveResource(res, args.map { (it as? WidgetText)?.resolve() ?: it })
    is WidgetText.Elapsed -> formatDuration(seconds, smallest)
    is WidgetText.ShortDate -> DateFormatter.formatShortDate(millis)
    is WidgetText.Ago -> formatAgo(epochSeconds)
    is WidgetText.Joined -> parts.map { it.resolve() }.filter { it.isNotEmpty() }.joinToString(separator)
}

/** A label and its value, as a [StatGrid] line. */
internal data class ReadingSpec(val label: StringResource, val value: WidgetText)

@Composable
private fun resolveResource(res: StringResource, args: List<Any>): String = when (args.size) {
    0 -> stringResource(res)
    1 -> stringResource(res, args[0])
    2 -> stringResource(res, args[0], args[1])
    else -> error("A widget string takes at most two arguments")
}
