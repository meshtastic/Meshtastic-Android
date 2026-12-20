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
package org.meshtastic.core.ui.viewmodel

import androidx.navigation3.runtime.NavKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.SharedContact

/**
 * The deep link and import requests waiting for the UI, held app-wide so every [UIViewModel] (one per desktop window,
 * for instance) sees the same pending request whichever instance received it. The channel dialog shows at once and
 * applies once a radio is connected; the contact dialog shows only while connected, so its request stays pending.
 */
@SingleIn(AppScope::class)
@Inject
class PendingAppRequests {
    /** The back stack the newest navigation deep link opens; replays until [clearNavigation]. */
    val navigation: SharedFlow<List<NavKey>>
        field: MutableSharedFlow<List<NavKey>> = MutableSharedFlow(replay = 1)

    val sharedContact: StateFlow<SharedContact?>
        field: MutableStateFlow<SharedContact?> = MutableStateFlow(null)

    val channelSet: StateFlow<ChannelSet?>
        field: MutableStateFlow<ChannelSet?> = MutableStateFlow(null)

    fun navigate(keys: List<NavKey>) {
        navigation.tryEmit(keys)
    }

    fun clearNavigation() {
        navigation.resetReplayCache()
    }

    fun setSharedContact(contact: SharedContact?) {
        sharedContact.value = contact
    }

    /** Advances on every channel request, equal ones included, so the UI can tell a repeated link from the last. */
    val channelRequestId: StateFlow<Int>
        field: MutableStateFlow<Int> = MutableStateFlow(0)

    fun setChannelSet(set: ChannelSet?) {
        if (set != null) channelRequestId.value += 1
        channelSet.value = set
    }
}
