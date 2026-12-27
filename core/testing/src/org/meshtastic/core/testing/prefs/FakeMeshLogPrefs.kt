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
package org.meshtastic.core.testing.prefs

import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.repository.MeshLogCleanupPolicy
import org.meshtastic.core.repository.MeshLogPrefs
import org.meshtastic.core.testing.support.BaseFake

class FakeMeshLogPrefs :
    BaseFake(),
    MeshLogPrefs {
    private val _retentionDays = mutableStateFlow(MeshLogPrefs.DEFAULT_RETENTION_DAYS)
    override val retentionDays = _retentionDays

    override fun setRetentionDays(days: Int) {
        _retentionDays.value = days
    }

    private val _loggingEnabled = mutableStateFlow(true)
    override val loggingEnabled = _loggingEnabled

    override fun setLoggingEnabled(enabled: Boolean) {
        _loggingEnabled.value = enabled
        if (!enabled) storeClearRequest()
    }

    private val clearUpTo = mutableStateFlow<Long?>(null)

    override suspend fun requestClear() = storeClearRequest()

    private fun storeClearRequest() {
        val previous = clearUpTo.value
        clearUpTo.value = if (previous == null) nowMillis else maxOf(nowMillis, previous + 1)
    }

    override suspend fun setClearFinished(upTo: Long) {
        if (clearUpTo.value == upTo) clearUpTo.value = null
    }

    override suspend fun awaitCleanupPolicy(): MeshLogCleanupPolicy =
        MeshLogCleanupPolicy(loggingEnabled.value, retentionDays.value, clearUpTo.value)
}
