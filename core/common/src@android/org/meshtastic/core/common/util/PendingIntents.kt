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

import android.app.PendingIntent
import android.app.TaskStackBuilder
import android.content.Context
import android.content.Intent

/**
 * The only place the app creates a [PendingIntent]. Every one is `FLAG_IMMUTABLE` unless the call site passes a
 * non-blank `mutableReason`, which names why the platform must fill the intent in (a RemoteInput reply, a bubble). The
 * `RawAndroidApiGuardTest` source scan in `core:konsist` rejects raw `PendingIntent.get*` calls anywhere else.
 */
object PendingIntents {

    /** `FLAG_IMMUTABLE`, or `FLAG_MUTABLE` when [mutableReason] is given, plus `FLAG_UPDATE_CURRENT` when asked. */
    fun flags(updateCurrent: Boolean = false, mutableReason: String? = null): Int {
        require(mutableReason == null || mutableReason.isNotBlank()) { "A mutable PendingIntent needs a reason" }
        val mutability = if (mutableReason == null) PendingIntent.FLAG_IMMUTABLE else PendingIntent.FLAG_MUTABLE
        return if (updateCurrent) mutability or PendingIntent.FLAG_UPDATE_CURRENT else mutability
    }

    fun activity(
        context: Context,
        requestCode: Int,
        intent: Intent,
        updateCurrent: Boolean = false,
        mutableReason: String? = null,
    ): PendingIntent = PendingIntent.getActivity(context, requestCode, intent, flags(updateCurrent, mutableReason))

    fun broadcast(
        context: Context,
        requestCode: Int,
        intent: Intent,
        updateCurrent: Boolean = false,
        mutableReason: String? = null,
    ): PendingIntent = PendingIntent.getBroadcast(context, requestCode, intent, flags(updateCurrent, mutableReason))

    fun service(
        context: Context,
        requestCode: Int,
        intent: Intent,
        updateCurrent: Boolean = false,
        mutableReason: String? = null,
    ): PendingIntent = PendingIntent.getService(context, requestCode, intent, flags(updateCurrent, mutableReason))

    /** The pending intent for [stack]; the platform returns null only under `FLAG_NO_CREATE`, which is never passed. */
    fun taskStack(
        stack: TaskStackBuilder,
        requestCode: Int,
        updateCurrent: Boolean = false,
        mutableReason: String? = null,
    ): PendingIntent = checkNotNull(stack.getPendingIntent(requestCode, flags(updateCurrent, mutableReason))) {
        "TaskStackBuilder returned no PendingIntent"
    }
}
