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
package org.meshtastic.core.testing.admin

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.meshtastic.core.common.di.asServiceScope
import org.meshtastic.core.domain.usecase.session.EnsureRemoteAdminSessionUseCase
import org.meshtastic.core.domain.usecase.session.EnsureSessionResult
import org.meshtastic.core.testing.radio.FakeRadioInterfaceService
import org.meshtastic.core.testing.radio.FakeServiceRepository

/** Answers each [invoke] with [answer] and records the node in [requests]; never touches a radio. */
class FakeEnsureRemoteAdminSession :
    EnsureRemoteAdminSessionUseCase(
        FakeRadioInterfaceService(),
        FakeServiceRepository(),
        CoroutineScope(Job()).asServiceScope(),
    ) {
    val requests = mutableListOf<Int>()
    var answer: suspend (Int) -> EnsureSessionResult = { EnsureSessionResult.AlreadyActive }

    override suspend fun invoke(destNum: Int): EnsureSessionResult {
        requests += destNum
        return answer(destNum)
    }
}
