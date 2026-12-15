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
package org.meshtastic.core.di

import kotlinx.coroutines.MainCoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertSame

class CoroutineDispatchersTest {

    @Test
    fun `a Main dispatcher scope runs on its immediate dispatcher`() {
        val immediate = FakeMain(null)
        val main = FakeMain(immediate)

        val scope = CoroutineDispatchers(io = main, main = main, default = main).toViewModelScope()

        assertSame(immediate, scope.coroutineContext[ContinuationInterceptor])
    }

    @Test
    fun `a plain dispatcher scope runs on that dispatcher`() {
        val test = StandardTestDispatcher()

        val scope = CoroutineDispatchers(io = test, main = test, default = test).toViewModelScope()

        assertSame(test, scope.coroutineContext[ContinuationInterceptor])
    }
}

private class FakeMain(private val immediateOrNull: MainCoroutineDispatcher?) : MainCoroutineDispatcher() {
    override val immediate: MainCoroutineDispatcher
        get() = immediateOrNull ?: this

    override fun dispatch(context: CoroutineContext, block: Runnable) = Unit
}
