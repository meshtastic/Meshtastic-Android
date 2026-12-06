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
package org.meshtastic.feature.docs.viewmodel

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.feature.docs.ai.AIDocAssistant
import org.meshtastic.feature.docs.ai.ChirpySessionHolder
import org.meshtastic.feature.docs.model.AIDocAssistantResult
import org.meshtastic.feature.docs.model.DocsAiError
import org.meshtastic.feature.docs.model.ModelReadiness
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ChirpyViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `a late unsupported answer does not hide the FAB while the model downloads`() = runTest(testDispatcher) {
        val supported = CompletableDeferred<Boolean>()
        val assistant = DownloadingAssistant(supported)
        val viewModel =
            ChirpyViewModel(
                aiAssistant = assistant,
                holder =
                ChirpySessionHolder(
                    assistant,
                    CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher),
                ),
            )
        advanceUntilIdle()
        assertTrue(viewModel.isSupported.value, "a downloading model shows the FAB")

        supported.complete(false)
        advanceUntilIdle()

        assertTrue(viewModel.isSupported.value)
    }
}

/** Gemini Nano mid-download: readiness reports progress while [isSupported] answers false. */
private class DownloadingAssistant(private val supported: CompletableDeferred<Boolean>) : AIDocAssistant {
    override val modelStatus: StateFlow<ModelReadiness> =
        MutableStateFlow(ModelReadiness.Downloading(bytesDownloaded = 1, totalBytes = 10))

    override suspend fun isSupported(): Boolean = supported.await()

    override suspend fun answer(question: String, currentPageId: String?): AIDocAssistantResult =
        AIDocAssistantResult.Error(DocsAiError.ModelUnavailable)

    override fun answerStream(question: String, currentPageId: String?): Flow<AIDocAssistantResult> = emptyFlow()

    override fun resetSession() = Unit
}
