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
package org.meshtastic.app.di

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.testing.support.runRealTimeTest
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AndroidAppGraphTest {

    private val root = Files.createTempDirectory("graph").toFile()
    private val uncaught = CopyOnWriteArrayList<Throwable>()
    private val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
    private val viewModels = mutableListOf<androidx.lifecycle.ViewModel>()
    private var graph: AndroidAppGraph? = null

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(DiscardingDispatcher)
        Thread.setDefaultUncaughtExceptionHandler { _, error -> uncaught += error }
    }

    @AfterTest
    fun tearDown() {
        viewModels.forEach { it.viewModelScope.cancel() }
        closeGraph()
        Dispatchers.resetMain()
        Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        root.deleteRecursively()
    }

    private fun closeGraph() = runRealTimeTest { graph?.databaseManager?.close() }

    @Test
    fun `every plain view model provider constructs its view model without an uncaught exception`() = runRealTimeTest {
        val appGraph = createGraphOnJvm(JvmApplication(root)).also { graph = it }

        appGraph.viewModelProviders.forEach { (type, provider) ->
            val viewModel = provider()
            viewModels += viewModel
            assertEquals(
                true,
                type.isInstance(viewModel),
                "${type.simpleName} provider built ${viewModel::class.simpleName}",
            )
        }
        delay(DRAIN_MILLIS)

        assertEquals(
            emptyList(),
            uncaught.map { it.stackTraceToString().lineSequence().take(STACK_LINES).joinToString("\n") },
        )
    }

    private object DiscardingDispatcher : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) = Unit
    }

    private companion object {
        const val DRAIN_MILLIS = 500L
        const val STACK_LINES = 14
    }
}
