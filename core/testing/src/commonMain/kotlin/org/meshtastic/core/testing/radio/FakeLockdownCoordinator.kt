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

import org.meshtastic.core.repository.LockdownCoordinator
import org.meshtastic.proto.LockdownStatus

class FakeLockdownCoordinator : LockdownCoordinator {
    /** One [submitPassphrase] call. */
    data class PassphraseSubmission(
        val passphrase: String,
        val boots: Int,
        val hours: Int,
        val maxSessionSeconds: Int,
        val disable: Boolean,
    )

    var connectCount = 0
        private set

    var disconnectCount = 0
        private set

    var lockNowCount = 0
        private set

    val statuses = mutableListOf<LockdownStatus>()
    val passphraseSubmissions = mutableListOf<PassphraseSubmission>()

    /** What [submitPassphrase] answers. */
    var submitPassphraseResult = true

    /** What [lockNow] answers. */
    var lockNowResult = true

    /** Runs inside every [onConnect], so a test can log it against other collaborators' calls. */
    var onConnectHook: () -> Unit = {}

    /** Runs inside every [onDisconnect]. */
    var onDisconnectHook: () -> Unit = {}

    override fun onConnect() {
        connectCount++
        onConnectHook()
    }

    override fun onDisconnect() {
        disconnectCount++
        onDisconnectHook()
    }

    override fun handleLockdownStatus(status: LockdownStatus) {
        statuses += status
    }

    override fun submitPassphrase(
        passphrase: String,
        boots: Int,
        hours: Int,
        maxSessionSeconds: Int,
        disable: Boolean,
    ): Boolean {
        passphraseSubmissions += PassphraseSubmission(passphrase, boots, hours, maxSessionSeconds, disable)
        return submitPassphraseResult
    }

    override fun lockNow(): Boolean {
        lockNowCount++
        return lockNowResult
    }
}
