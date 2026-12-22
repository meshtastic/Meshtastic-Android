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

import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TvServiceLifetimeTest {

    @Test
    fun aDialogOverTheAppIsNotLeavingIt() = runTest(UnconfinedTestDispatcher()) {
        val state = MutableStateFlow(Lifecycle.State.RESUMED)
        val left = backgroundScope.launch { awaitAppLeft(state, MutableStateFlow(false)) }

        state.value = Lifecycle.State.STARTED
        assertFalse(left.isCompleted)

        state.value = Lifecycle.State.CREATED
        assertTrue(left.isCompleted)
    }

    @Test
    fun aRadioOperationFinishesBeforeTheAppCountsAsLeft() = runTest(UnconfinedTestDispatcher()) {
        val busy = MutableStateFlow(true)
        val left = backgroundScope.launch { awaitAppLeft(MutableStateFlow(Lifecycle.State.CREATED), busy) }
        assertFalse(left.isCompleted)

        busy.value = false
        assertTrue(left.isCompleted)
    }
}
