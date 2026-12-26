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
@file:Suppress("MagicNumber")

package org.meshtastic.feature.discovery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import co.touchlab.kermit.Logger
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.DateFormatter
import org.meshtastic.core.common.util.NumberFormatter
import org.meshtastic.core.database.entity.DiscoveredNodeEntity
import org.meshtastic.core.database.entity.DiscoveryPresetResultEntity
import org.meshtastic.core.database.entity.DiscoverySessionEntity
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.back
import org.meshtastic.core.resources.discovery_export_failed
import org.meshtastic.core.resources.discovery_export_report
import org.meshtastic.core.resources.discovery_rerun_analysis
import org.meshtastic.core.resources.discovery_scan_summary
import org.meshtastic.core.resources.discovery_stat_analysis
import org.meshtastic.core.resources.discovery_stat_channel_utilization
import org.meshtastic.core.resources.discovery_stat_date
import org.meshtastic.core.resources.discovery_stat_session_overview
import org.meshtastic.core.resources.discovery_stat_status
import org.meshtastic.core.resources.discovery_stat_total_dwell_time
import org.meshtastic.core.resources.discovery_stat_total_unique_nodes
import org.meshtastic.core.resources.discovery_summary_not_available
import org.meshtastic.core.resources.discovery_view_map
import org.meshtastic.core.resources.formatDuration
import org.meshtastic.core.ui.icon.ArrowBack
import org.meshtastic.core.ui.icon.Map
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Refresh
import org.meshtastic.core.ui.icon.Share
import org.meshtastic.core.ui.util.rememberShowToastResource
import org.meshtastic.feature.discovery.DiscoverySummaryViewModel
import org.meshtastic.feature.discovery.export.ExportResult
import org.meshtastic.feature.discovery.export.rememberExportSaver
import org.meshtastic.feature.discovery.scan.PresetRanking
import org.meshtastic.feature.discovery.ui.component.PresetResultCard
import kotlin.time.DurationUnit

@Composable
fun DiscoverySummaryScreen(
    viewModel: DiscoverySummaryViewModel,
    onNavigateUp: () -> Unit,
    onNavigateToMap: (Long) -> Unit,
) {
    val session by viewModel.session.collectAsStateWithLifecycle()
    val presetResults by viewModel.presetResults.collectAsStateWithLifecycle()
    val nodesByPreset by viewModel.nodesByPreset.collectAsStateWithLifecycle()
    val rankings by viewModel.rankings.collectAsStateWithLifecycle()
    val algorithmicSummary by viewModel.algorithmicSummary.collectAsStateWithLifecycle()
    val aiSummary by viewModel.aiSummary.collectAsStateWithLifecycle()
    val presetAiSummaries by viewModel.presetAiSummaries.collectAsStateWithLifecycle()
    val isGeneratingAi by viewModel.isGeneratingAi.collectAsStateWithLifecycle()
    val exportResult by viewModel.exportResult.collectAsStateWithLifecycle()
    val exportSaver = rememberExportSaver()

    ExportResultEffect(exportResult, onSave = exportSaver::save, onConsume = viewModel::clearExportResult)

    DiscoverySummaryContent(
        session = session,
        presetResults = presetResults,
        nodesByPreset = nodesByPreset,
        rankings = rankings,
        algorithmicSummary = algorithmicSummary,
        aiSummary = aiSummary,
        presetAiSummaries = presetAiSummaries,
        isGeneratingAi = isGeneratingAi,
        onNavigateUp = onNavigateUp,
        onNavigateToMap = onNavigateToMap,
        onExport = viewModel::exportReport,
        onRerunAnalysis = viewModel::rerunAnalysis,
    )
}

@Composable
internal fun ExportResultEffect(
    exportResult: ExportResult?,
    onSave: (ExportResult.Success) -> Unit,
    onConsume: () -> Unit,
) {
    val showToast = rememberShowToastResource()
    val currentOnSave by rememberUpdatedState(onSave)
    val currentOnConsume by rememberUpdatedState(onConsume)
    LaunchedEffect(exportResult) {
        when (exportResult) {
            null -> return@LaunchedEffect

            is ExportResult.Success -> currentOnSave(exportResult)

            is ExportResult.Error -> {
                Logger.w { "Discovery report export failed: ${exportResult.message}" }
                showToast(Res.string.discovery_export_failed)
            }
        }
        // Last, because clearing the result restarts this effect and cancels whatever is still running in it.
        currentOnConsume()
    }
}

@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Suppress("LongParameterList", "LongMethod")
private fun DiscoverySummaryContent(
    session: DiscoverySessionEntity?,
    presetResults: List<DiscoveryPresetResultEntity>,
    nodesByPreset: Map<Long, List<DiscoveredNodeEntity>>,
    rankings: List<PresetRanking>,
    algorithmicSummary: String?,
    aiSummary: String?,
    presetAiSummaries: Map<Long, String>,
    isGeneratingAi: Boolean,
    onNavigateUp: () -> Unit,
    onNavigateToMap: (Long) -> Unit,
    onExport: () -> Unit,
    onRerunAnalysis: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.discovery_scan_summary)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateUp) {
                        Icon(MeshtasticIcons.ArrowBack, contentDescription = stringResource(Res.string.back))
                    }
                },
                actions = {
                    if (session != null) {
                        IconButton(onClick = { onNavigateToMap(session.id) }) {
                            Icon(
                                MeshtasticIcons.Map,
                                contentDescription = stringResource(Res.string.discovery_view_map),
                            )
                        }
                    }
                    IconButton(onClick = onExport) {
                        Icon(
                            MeshtasticIcons.Share,
                            contentDescription = stringResource(Res.string.discovery_export_report),
                        )
                    }
                },
            )
        },
    ) { padding ->
        if (session == null) {
            Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                LoadingIndicator()
            }
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Spacer(modifier = Modifier.height(4.dp)) }

            item { SessionOverviewCard(session = session) }

            items(presetResults, key = { it.id }) { result ->
                val ranking = rankings.find { it.presetResult.id == result.id }
                PresetResultCard(
                    result = result,
                    nodes = nodesByPreset[result.id].orEmpty(),
                    aiSummary = presetAiSummaries[result.id],
                    rank = ranking?.rank,
                    isTied = ranking?.isTied == true,
                )
            }

            item {
                AiSummaryCard(
                    aiSummary = aiSummary ?: session.aiSummary,
                    algorithmicSummary = algorithmicSummary,
                    isGenerating = isGeneratingAi,
                    onRerunAnalysis = onRerunAnalysis,
                )
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun SessionOverviewCard(session: DiscoverySessionEntity) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(Res.string.discovery_stat_session_overview),
                style = MaterialTheme.typography.titleMediumEmphasized,
            )
            Spacer(modifier = Modifier.height(8.dp))

            StatRow(
                label = stringResource(Res.string.discovery_stat_date),
                value = DateFormatter.formatDateTime(session.timestamp),
            )
            StatRow(
                label = stringResource(Res.string.discovery_stat_total_unique_nodes),
                value = session.totalUniqueNodes.toString(),
            )
            StatRow(
                label = stringResource(Res.string.discovery_stat_total_dwell_time),
                value = formatDuration(session.totalDwellSeconds, smallest = DurationUnit.MINUTES),
            )
            StatRow(
                label = stringResource(Res.string.discovery_stat_status),
                value = session.completionStatus.replaceFirstChar { it.uppercase() },
            )
            StatRow(
                label = stringResource(Res.string.discovery_stat_channel_utilization),
                value = "${NumberFormatter.format(session.avgChannelUtilization, 1)}%",
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AiSummaryCard(
    aiSummary: String?,
    algorithmicSummary: String?,
    isGenerating: Boolean,
    onRerunAnalysis: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(Res.string.discovery_stat_analysis),
                    style = MaterialTheme.typography.titleMediumEmphasized,
                )
                if (isGenerating) {
                    LoadingIndicator()
                } else {
                    IconButton(onClick = onRerunAnalysis) {
                        Icon(
                            MeshtasticIcons.Refresh,
                            contentDescription = stringResource(Res.string.discovery_rerun_analysis),
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))

            val summaryText =
                aiSummary ?: algorithmicSummary ?: stringResource(Res.string.discovery_summary_not_available)

            Text(
                text = summaryText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
        }
    }
}

@Composable
internal fun StatRow(label: String, value: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = value, style = MaterialTheme.typography.bodyMediumEmphasized)
    }
}
