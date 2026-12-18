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
package org.meshtastic.core.testing.lifecycle

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.coroutineScope
import kotlinx.coroutines.Job

/**
 * A [LifecycleOwner] for tests, backed by [LifecycleRegistry.createUnsafe] so it skips the registry's main-thread check
 * that fails on a plain JVM host.
 */
class TestLifecycleOwner(initialState: Lifecycle.State = Lifecycle.State.RESUMED) : LifecycleOwner {
    override val lifecycle: LifecycleRegistry =
        LifecycleRegistry.createUnsafe(this).apply { currentState = initialState }

    fun moveTo(state: Lifecycle.State) {
        lifecycle.currentState = state
    }

    fun moveTo(event: Lifecycle.Event) {
        lifecycle.handleLifecycleEvent(event)
    }

    fun destroy() = moveTo(Lifecycle.State.DESTROYED)

    /**
     * [destroy], then waits for the lifecycle's coroutine scope to finish cancelling. Collectors on other threads would
     * otherwise still be running when the test resets the main dispatcher.
     */
    suspend fun destroyAndAwait() {
        val scope = lifecycle.coroutineScope
        destroy()
        scope.coroutineContext[Job]?.join()
    }
}
