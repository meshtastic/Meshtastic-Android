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
package org.meshtastic.core.testing.paging

import androidx.paging.PagingData
import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Presents [PagingData] the way production UI collectors do: every [PagingDataEvent] refreshes the recorded snapshot
 * from the presenter's own page store, so tests observe the real presented items, not emission counts. The context
 * defaults to [EmptyCoroutineContext] because PagingDataPresenter's own default is Dispatchers.Main, which plain-JVM
 * tests do not have.
 */
class PagingDataTestPresenter<T : Any>(context: CoroutineContext = EmptyCoroutineContext) :
    PagingDataPresenter<T>(context) {
    private val _snapshots = MutableStateFlow<List<T>>(emptyList())

    /** The items presented by the most recent [PagingDataEvent], empty before the first refresh lands. */
    val snapshots: StateFlow<List<T>> = _snapshots

    override suspend fun presentPagingDataEvent(event: PagingDataEvent<T>) {
        _snapshots.value = snapshot().items
    }
}
