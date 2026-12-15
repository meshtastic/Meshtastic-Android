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

import android.content.Context
import android.content.res.Resources

// SPIKE: a Toolchain kmp/lib ships no Android res (KTC-5852), so the notification icon and alert sound live in the
// app's res and are looked up by name. The names appear as literals here, which keeps them through resource shrinking.
internal object AppRes {
    fun notificationIcon(context: Context): Int = context.appResId("meshtastic_ic_notification", "drawable")

    fun alertSound(context: Context): Int = context.appResId("meshtastic_alert", "raw")
}

@Suppress("DiscouragedApi")
private fun Context.appResId(name: String, type: String): Int = resources.getIdentifier(name, type, packageName).also {
    if (it == 0) throw Resources.NotFoundException("$type/$name is missing from $packageName's res")
}
