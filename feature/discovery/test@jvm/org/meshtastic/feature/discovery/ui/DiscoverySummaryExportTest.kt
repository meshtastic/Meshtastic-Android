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
package org.meshtastic.feature.discovery.ui

import androidx.compose.material3.SnackbarDuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.data.repository.DiscoveryRepositoryImpl
import org.meshtastic.core.database.entity.DiscoverySessionEntity
import org.meshtastic.core.testing.database.FakeDiscoveryDao
import org.meshtastic.core.testing.platform.FakeLocaleUnitsProvider
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.core.ui.util.LocalSnackbarManager
import org.meshtastic.core.ui.util.SnackbarManager
import org.meshtastic.feature.discovery.DiscoverySummaryGenerator
import org.meshtastic.feature.discovery.DiscoverySummaryViewModel
import org.meshtastic.feature.discovery.ai.AlgorithmicSummaryProvider
import org.meshtastic.feature.discovery.export.DiscoveryExportData
import org.meshtastic.feature.discovery.export.DiscoveryExporter
import org.meshtastic.feature.discovery.export.ExportResult
import org.meshtastic.feature.discovery.scan.DiscoveryRankingEngine
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** An export that produces no file says so, however it failed. */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class DiscoverySummaryExportTest {

    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `an exporter error is shown to the user`() = runComposeUiTest {
        assertEquals(listOf(FAILURE), messagesAfterExport { ExportResult.Error("PDF generation failed: boom") })
    }

    @Test
    fun `an exporter that throws is shown to the user`() = runComposeUiTest {
        assertEquals(listOf(FAILURE), messagesAfterExport { error("disk full") })
    }

    private fun ComposeUiTest.messagesAfterExport(export: (DiscoveryExportData) -> ExportResult): List<String> {
        val messages = mutableListOf<String>()
        val snackbars =
            object : SnackbarManager() {
                override fun showSnackbar(
                    message: String,
                    actionLabel: String?,
                    withDismissAction: Boolean,
                    duration: SnackbarDuration,
                    onAction: (() -> Unit)?,
                ) {
                    messages += message
                }
            }
        val dao = FakeDiscoveryDao()
        val sessionId = runBlocking {
            dao.insertSession(
                DiscoverySessionEntity(timestamp = 1L, presetsScanned = "LONG_FAST", homePreset = "LONG_FAST"),
            )
        }
        val viewModel =
            DiscoverySummaryViewModel(
                sessionId = sessionId,
                discoveryRepository = DiscoveryRepositoryImpl(dao),
                summaryGenerator = DiscoverySummaryGenerator(),
                rankingEngine = DiscoveryRankingEngine(),
                aiProvider = AlgorithmicSummaryProvider(DiscoverySummaryGenerator()),
                exporter =
                object : DiscoveryExporter {
                    override suspend fun export(data: DiscoveryExportData): ExportResult = export(data)
                },
                localeUnitsProvider = FakeLocaleUnitsProvider(),
            )
        setContent {
            CompositionLocalProvider(LocalSnackbarManager provides snackbars) {
                AppTheme { DiscoverySummaryScreen(viewModel, onNavigateUp = {}, onNavigateToMap = {}) }
            }
        }

        onNodeWithContentDescription("Export report").performClick()

        waitUntil { messages.isNotEmpty() }
        waitForIdle()
        return messages
    }

    private companion object {
        const val FAILURE = "Could not export the report"
    }
}
