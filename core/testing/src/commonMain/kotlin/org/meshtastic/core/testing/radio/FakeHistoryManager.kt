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
package org.meshtastic.core.testing.radio

import org.meshtastic.core.repository.HistoryManager
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.proto.ModuleConfig

class FakeHistoryManager : HistoryManager {
    /** One [requestHistoryReplay] call. */
    data class ReplayRequest(
        val trigger: String,
        val myNodeNum: Int?,
        val storeForwardConfig: ModuleConfig.StoreForwardConfig?,
        val transport: String,
        val session: RadioSessionContext,
    )

    /** One [updateStoreForwardLastRequest] call. */
    data class LastRequestUpdate(val source: String, val lastRequest: Int, val transport: String)

    val replayRequests = mutableListOf<ReplayRequest>()
    val lastRequestUpdates = mutableListOf<LastRequestUpdate>()

    /** Runs inside every [requestHistoryReplay] after it is recorded. */
    var onReplayRequested: suspend (ReplayRequest) -> Unit = {}

    override suspend fun requestHistoryReplay(
        trigger: String,
        myNodeNum: Int?,
        storeForwardConfig: ModuleConfig.StoreForwardConfig?,
        transport: String,
        session: RadioSessionContext,
    ) {
        val request = ReplayRequest(trigger, myNodeNum, storeForwardConfig, transport, session)
        replayRequests += request
        onReplayRequested(request)
    }

    override fun updateStoreForwardLastRequest(source: String, lastRequest: Int, transport: String) {
        lastRequestUpdates += LastRequestUpdate(source, lastRequest, transport)
    }
}
