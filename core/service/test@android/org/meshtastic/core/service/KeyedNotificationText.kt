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
package org.meshtastic.core.service

import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.resources.UiText
import kotlin.time.DurationUnit

/**
 * Renders a string as its resource key and arguments, so a test asserts which string was chosen and how it was filled.
 */
internal object KeyedNotificationText : NotificationText {
    fun render(resource: StringResource, vararg args: Any): String =
        if (args.isEmpty()) resource.key else resource.key + args.joinToString(",", "(", ")")

    fun durationText(totalSeconds: Long, smallest: DurationUnit = DurationUnit.SECONDS) =
        "duration($totalSeconds,$smallest)"

    fun relativeText(epochMillis: Long) = "relative($epochMillis)"

    override suspend fun string(resource: StringResource): String = render(resource)

    override suspend fun string(resource: StringResource, arg1: Any): String = render(resource, arg1)

    override suspend fun string(resource: StringResource, arg1: Any, arg2: Any): String = render(resource, arg1, arg2)

    override suspend fun string(resource: StringResource, arg1: Any, arg2: Any, arg3: Any): String =
        render(resource, arg1, arg2, arg3)

    override suspend fun plural(resource: PluralStringResource, quantity: Int, arg1: Any): String =
        resource.key + "[" + quantity + "](" + arg1 + ")"

    override suspend fun resolve(text: UiText): String = when (text) {
        is UiText.DynamicString -> text.value
        is UiText.Resource -> render(text.res, *text.args)
    }

    override suspend fun duration(totalSeconds: Long, smallest: DurationUnit): String =
        durationText(totalSeconds, smallest)

    override fun relativeTime(epochMillis: Long): String = relativeText(epochMillis)
}
