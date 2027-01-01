/*
 * Copyright (c) 2027 Meshtastic LLC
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
package org.meshtastic.desktop.notification

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Native notifications the user clicked, each as the `NotificationDeepLinks` path it opens, or null for one that only
 * brings the app forward. The window and the deep link router both collect it.
 */
internal object NotificationClicks {
    private val pending = MutableSharedFlow<String?>(extraBufferCapacity = 8)

    val deepLinks: SharedFlow<String?> = pending.asSharedFlow()

    /** Safe from any thread: a native sender calls it from whichever one the OS reports the click on. */
    fun open(deepLink: String?) {
        pending.tryEmit(deepLink)
    }
}
