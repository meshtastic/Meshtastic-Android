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
package org.meshtastic.core.testing.device

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import org.meshtastic.core.model.FirmwareRelease
import org.meshtastic.core.repository.FirmwareReleaseRepository
import org.meshtastic.core.testing.support.BaseFake

/**
 * A test double for [FirmwareReleaseRepository] that exposes stable, alpha, and nightly releases as
 * [kotlinx.coroutines.flow.MutableStateFlow]s.
 *
 * Use [setStableRelease], [setAlphaRelease], and [setNightlyRelease] to drive the emitted values.
 */
class FakeFirmwareReleaseRepository :
    BaseFake(),
    FirmwareReleaseRepository {

    private val _stableRelease = mutableStateFlow<FirmwareRelease?>(null)
    private val _alphaRelease = mutableStateFlow<FirmwareRelease?>(null)
    private val _nightlyRelease = mutableStateFlow<FirmwareRelease?>(null)
    private val manifestTargets = mutableMapOf<String, Set<String>?>()

    /** When set, collecting [stableRelease] throws it, as a failed cache read does. */
    var stableReleaseFailure: Throwable? = null

    override val stableRelease: Flow<FirmwareRelease?> = flow {
        stableReleaseFailure?.let { throw it }
        emitAll(_stableRelease)
    }
    override val alphaRelease: Flow<FirmwareRelease?> = _alphaRelease
    override val nightlyRelease: Flow<FirmwareRelease?> = _nightlyRelease

    override suspend fun getManifestTargets(release: FirmwareRelease): Set<String>? = manifestTargets[release.id]

    var invalidateCacheCalls: Int = 0
        private set

    init {
        registerResetAction {
            invalidateCacheCalls = 0
            stableReleaseFailure = null
            manifestTargets.clear()
        }
    }

    override suspend fun invalidateCache() {
        invalidateCacheCalls++
    }

    fun setStableRelease(release: FirmwareRelease?) {
        _stableRelease.value = release
    }

    fun setAlphaRelease(release: FirmwareRelease?) {
        _alphaRelease.value = release
    }

    fun setNightlyRelease(release: FirmwareRelease?) {
        _nightlyRelease.value = release
    }

    fun setManifestTargets(releaseId: String, targets: Set<String>?) {
        manifestTargets[releaseId] = targets
    }
}
