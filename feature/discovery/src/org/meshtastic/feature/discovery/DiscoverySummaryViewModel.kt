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
package org.meshtastic.feature.discovery

import androidx.lifecycle.ViewModel
import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactoryKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.meshtastic.core.common.util.LocaleUnitsProvider
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.database.entity.DiscoveredNodeEntity
import org.meshtastic.core.database.entity.DiscoveryPresetResultEntity
import org.meshtastic.core.database.entity.DiscoverySessionEntity
import org.meshtastic.core.repository.DiscoveryRepository
import org.meshtastic.core.ui.viewmodel.safeLaunch
import org.meshtastic.core.ui.viewmodel.stateInWhileSubscribed
import org.meshtastic.feature.discovery.ai.DiscoverySummaryAiProvider
import org.meshtastic.feature.discovery.export.DiscoveryExportData
import org.meshtastic.feature.discovery.export.DiscoveryExporter
import org.meshtastic.feature.discovery.export.ExportResult
import org.meshtastic.feature.discovery.scan.DiscoveryRankingEngine
import org.meshtastic.feature.discovery.scan.PresetRanking
import org.meshtastic.feature.discovery.scan.PresetRankingInput

@AssistedInject
class DiscoverySummaryViewModel(
    @Assisted private val sessionId: Long,
    private val discoveryRepository: DiscoveryRepository,
    private val summaryGenerator: DiscoverySummaryGenerator,
    private val rankingEngine: DiscoveryRankingEngine,
    private val aiProvider: DiscoverySummaryAiProvider,
    private val exporter: DiscoveryExporter,
    private val localeUnitsProvider: LocaleUnitsProvider,
) : ViewModel() {

    val session: StateFlow<DiscoverySessionEntity?> =
        discoveryRepository.getSessionFlow(sessionId).stateInWhileSubscribed(initialValue = null)

    val presetResults: StateFlow<List<DiscoveryPresetResultEntity>> =
        discoveryRepository.getPresetResultsFlow(sessionId).stateInWhileSubscribed(initialValue = emptyList())

    private val _nodesByPreset = MutableStateFlow<Map<Long, List<DiscoveredNodeEntity>>>(emptyMap())
    val nodesByPreset: StateFlow<Map<Long, List<DiscoveredNodeEntity>>> = _nodesByPreset.asStateFlow()

    private val _rankings = MutableStateFlow<List<PresetRanking>>(emptyList())
    val rankings: StateFlow<List<PresetRanking>> = _rankings.asStateFlow()

    private val _algorithmicSummary = MutableStateFlow<String?>(null)
    val algorithmicSummary: StateFlow<String?> = _algorithmicSummary.asStateFlow()

    private val _aiSummary = MutableStateFlow<String?>(null)
    val aiSummary: StateFlow<String?> = _aiSummary.asStateFlow()

    private val _presetAiSummaries = MutableStateFlow<Map<Long, String>>(emptyMap())
    val presetAiSummaries: StateFlow<Map<Long, String>> = _presetAiSummaries.asStateFlow()

    private val _isGeneratingAi = MutableStateFlow(false)
    val isGeneratingAi: StateFlow<Boolean> = _isGeneratingAi.asStateFlow()

    private val _exportResult = MutableStateFlow<ExportResult?>(null)
    val exportResult: StateFlow<ExportResult?> = _exportResult.asStateFlow()

    init {
        loadNodes()
    }

    fun exportReport() {
        safeLaunch(tag = "exportReport") {
            _exportResult.value =
                safeCatching { buildExport() }
                    .getOrElse { e ->
                        Logger.e(e) { "Could not build the discovery report" }
                        ExportResult.Error("Could not build the report: ${e.message}")
                    }
        }
    }

    private suspend fun buildExport(): ExportResult {
        val currentSession = discoveryRepository.getSession(sessionId) ?: return ExportResult.Error("Session not found")
        return exporter.export(
            DiscoveryExportData(
                session = currentSession,
                presetResults = discoveryRepository.getPresetResults(sessionId),
                nodesByPreset = _nodesByPreset.value,
                measurementSystem = localeUnitsProvider.measurementSystem.value,
            ),
        )
    }

    fun clearExportResult() {
        _exportResult.value = null
    }

    /** Re-run all AI analysis, clearing cached results first. */
    fun rerunAnalysis() {
        safeLaunch(tag = "rerunAnalysis") {
            _isGeneratingAi.value = true
            _aiSummary.value = null
            _presetAiSummaries.value = emptyMap()

            val currentSession = discoveryRepository.getSession(sessionId) ?: return@safeLaunch
            val results = discoveryRepository.getPresetResults(sessionId)

            // Clear persisted AI summaries
            discoveryRepository.updateSession(currentSession.copy(aiSummary = null))
            for (result in results) {
                discoveryRepository.updatePresetResult(result.copy(aiSummary = null))
            }

            // Regenerate algorithmic
            _algorithmicSummary.value = summaryGenerator.generateSessionSummary(currentSession, results)

            // Recompute rankings
            val rankingInputs = results.map { result ->
                PresetRankingInput(
                    presetResult = result,
                    discoveredNodes = _nodesByPreset.value[result.id].orEmpty(),
                )
            }
            _rankings.value = rankingEngine.rank(rankingInputs)

            // Regenerate AI
            generateAiSummary(currentSession, results)
            generatePresetAiSummaries(results)

            _isGeneratingAi.value = false
        }
    }

    private fun loadNodes() {
        safeLaunch(tag = "loadNodes") {
            val results = discoveryRepository.getPresetResults(sessionId)
            val nodesMap = discoveryRepository.getNodesByPresetResult(results.map { it.id })
            _nodesByPreset.value = nodesMap

            // Compute deterministic rankings
            val rankingInputs = results.map { result ->
                PresetRankingInput(presetResult = result, discoveredNodes = nodesMap[result.id].orEmpty())
            }
            _rankings.value = rankingEngine.rank(rankingInputs)

            // Load cached per-preset AI summaries
            val cachedPresetSummaries =
                results
                    .mapNotNull { result -> result.aiSummary?.takeUnless { it.isBlank() }?.let { result.id to it } }
                    .toMap()
            _presetAiSummaries.value = cachedPresetSummaries

            val session = discoveryRepository.getSession(sessionId)
            if (session != null) {
                _algorithmicSummary.value = summaryGenerator.generateSessionSummary(session, results)

                // Use cached AI summary if available, otherwise generate
                if (!session.aiSummary.isNullOrBlank()) {
                    _aiSummary.value = session.aiSummary
                } else {
                    generateAiSummary(session, results)
                }

                // Generate per-preset summaries for any without cached results
                val uncached = results.filter { it.aiSummary.isNullOrBlank() && it.uniqueNodes > 0 }
                if (uncached.isNotEmpty()) {
                    generatePresetAiSummaries(uncached)
                }
            }
        }
    }

    private fun generateAiSummary(session: DiscoverySessionEntity, results: List<DiscoveryPresetResultEntity>) {
        if (!aiProvider.isAvailable) return
        safeLaunch(tag = "aiSummary") {
            val summary = aiProvider.generateSessionSummary(session, results)
            if (summary != null) {
                _aiSummary.value = summary
                discoveryRepository.updateSession(session.copy(aiSummary = summary))
            }
        }
    }

    private fun generatePresetAiSummaries(results: List<DiscoveryPresetResultEntity>) {
        if (!aiProvider.isAvailable) return
        safeLaunch(tag = "presetAiSummaries") {
            for (result in results) {
                val summary = aiProvider.generatePresetSummary(result)
                if (summary != null) {
                    _presetAiSummaries.value = _presetAiSummaries.value + (result.id to summary)
                    discoveryRepository.updatePresetResult(result.copy(aiSummary = summary))
                }
            }
        }
    }

    @AssistedFactory
    @ManualViewModelAssistedFactoryKey
    @ContributesIntoMap(AppScope::class)
    fun interface Factory : ManualViewModelAssistedFactory {
        fun create(sessionId: Long): DiscoverySummaryViewModel
    }
}
