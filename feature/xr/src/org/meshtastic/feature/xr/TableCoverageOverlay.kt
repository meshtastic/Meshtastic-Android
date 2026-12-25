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
package org.meshtastic.feature.xr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_table_coverage
import org.meshtastic.core.resources.xr_table_coverage_all
import org.meshtastic.core.resources.xr_table_coverage_light
import org.meshtastic.core.resources.xr_table_coverage_medium
import org.meshtastic.core.resources.xr_table_coverage_off
import org.meshtastic.core.resources.xr_table_coverage_selected
import org.meshtastic.core.resources.xr_table_coverage_strong
import org.meshtastic.feature.map.terrain.spatial.SpatialCoverageFile
import org.meshtastic.feature.map.terrain.spatial.SpatialCoverageFiles
import org.meshtastic.feature.map.terrain.spatial.SpatialCoverageImage
import org.meshtastic.feature.map.terrain.spatial.SpatialCoverageMode
import org.meshtastic.feature.map.terrain.spatial.SpatialCoverageOpacity
import org.meshtastic.feature.map.terrain.spatial.SpatialCoverageSetting
import org.meshtastic.feature.map.terrain.spatial.SpatialCoverageTexture
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.feature.map.terrain.spatial.SpatialWeatherRadar
import org.meshtastic.feature.xr.di.rememberXrAccessors
import org.meshtastic.feature.xr.di.rememberXrDispatchers
import org.meshtastic.feature.xr.table.TableWeatherRules

/**
 * Saved Site Planner coverage draped on the table, behind a chip that opens its choices: the estimates of the node
 * whose card is open, or of the connected radio with none open, or every estimate that reaches the table, and how
 * see-through the drape is. The choices are kept between sessions.
 */
internal object TableCoverageOverlay : TableOverlay {
    @Composable override fun parts(): TableOverlayParts = parts(null)

    @Composable
    override fun parts(input: TableInput?): TableOverlayParts {
        val accessors = rememberXrAccessors()
        val source by accessors.tableWeatherFeed.source.collectAsStateWithLifecycle()
        val prefs = accessors.spatialCoveragePrefs
        val mode by prefs.mode.collectAsStateWithLifecycle()
        val opacity by prefs.opacity.collectAsStateWithLifecycle()
        val setting = SpatialCoverageSetting(SpatialCoverageMode.fromKey(mode), SpatialCoverageOpacity.fromKey(opacity))
        val saved = remember(source) { source?.coverageFiles ?: flowOf(emptyList()) }
        val files by saved.collectAsStateWithLifecycle(emptyList())
        val connected = remember(source) { source?.connectedRadio ?: flowOf(null) }
        val radio by connected.collectAsStateWithLifecycle(null)
        var open by rememberSaveable { mutableStateOf(false) }
        // The node counts only in Selected: in All a tap would clear the drape to draw the same one again.
        val selected =
            input
                ?.takeIf { setting.mode == SpatialCoverageMode.SELECTED }
                ?.let { TableWeatherRules.coverageNode(it.selection.nodeId, it.nodes, radio) }
        return TableOverlayParts(
            chip = {
                if (files.isNotEmpty()) {
                    val on = setting.mode != SpatialCoverageMode.OFF
                    ToggleChip(stringResource(Res.string.xr_table_coverage), on) { open = !open }
                    if (open) {
                        CoverageChoices(setting, { prefs.setMode(it.key) }, { prefs.setOpacity(it.key) }) {
                            open = false
                        }
                    }
                }
            },
            entities = { stage, ground -> CoverageDrape(source, CoverageAsk(files, setting, selected), stage, ground) },
        )
    }
}

/** What to drape: the saved [files], the [setting] and the [selected] node's stored number. */
private data class CoverageAsk(
    val files: List<SpatialCoverageFile>,
    val setting: SpatialCoverageSetting,
    val selected: Int?,
) {
    /** The files worth reading under the setting. */
    val wanted: List<SpatialCoverageFile>
        get() = SpatialCoverageFiles.candidates(files, setting.mode, selected)
}

@Composable
private fun CoverageDrape(source: TableWeatherSource?, ask: CoverageAsk, stage: TableStage?, ground: Ground?) {
    val compute = rememberXrDispatchers().default
    val wanted = ask.wanted
    val mode = ask.setting.mode
    // The opacity is no key here: changing it draws the same image again, and reads no file.
    val image by
        produceState<SpatialCoverageImage?>(null, source, wanted, mode, ask.selected, ground) {
            value = null
            val from = source
            val land = ground
            if (from != null && land != null && wanted.isNotEmpty()) {
                val estimates = wanted.mapNotNull { from.coverageEstimate(it) }
                value =
                    withContext(compute) {
                        val frame = land.geometry.transform.frame
                        val (width, height) = SpatialWeatherRadar.drapeSize(frame)
                        SpatialCoverageTexture.drape(estimates, mode, ask.selected, frame, width, height)?.image
                    }
            }
        }
    val alpha = ask.setting.opacity.alpha
    val sheets =
        remember(image, alpha) {
            image?.let {
                listOf(DrapeSheet(it.width, it.height, it.argb, SpatialTerrainGeometry.OVERLAY_LIFT, alpha))
            }
        }
    DrapeSheets(stage, ground, sheets)
}

/** The coverage choices over the chips: which estimates, then how see-through, each a single choice. */
@Composable
private fun CoverageChoices(
    setting: SpatialCoverageSetting,
    onMode: (SpatialCoverageMode) -> Unit,
    onOpacity: (SpatialCoverageOpacity) -> Unit,
    onClose: () -> Unit,
) {
    Popup(alignment = Alignment.TopCenter, onDismissRequest = onClose) {
        Surface(Modifier.widthIn(max = CHOICES_WIDTH), shape = MaterialTheme.shapes.extraLarge, tonalElevation = 3.dp) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(CHOICE_GAP)) {
                ChoiceRow(SpatialCoverageMode.entries, setting.mode, true, { it.label }, onMode)
                ChoiceRow(
                    SpatialCoverageOpacity.entries,
                    setting.opacity,
                    setting.isOpacityEnabled,
                    { it.label },
                    onOpacity,
                )
            }
        }
    }
}

/** One of [choices] at a time, read out as radio buttons. */
@Composable
private fun <T> ChoiceRow(
    choices: List<T>,
    chosen: T,
    enabled: Boolean,
    label: (T) -> StringResource,
    onChoose: (T) -> Unit,
) {
    FlowRow(
        Modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(CHOICE_GAP),
        verticalArrangement = Arrangement.spacedBy(CHOICE_GAP),
    ) {
        for (choice in choices) {
            FilterChip(
                selected = choice == chosen,
                onClick = { onChoose(choice) },
                label = { Text(stringResource(label(choice))) },
                enabled = enabled,
                // XrTargetSize: Android XR's pointer target, above Material's 48dp.
                modifier = Modifier.heightIn(min = XrTargetSize).semantics { role = Role.RadioButton },
            )
        }
    }
}

private val SpatialCoverageMode.label: StringResource
    get() =
        when (this) {
            SpatialCoverageMode.OFF -> Res.string.xr_table_coverage_off
            SpatialCoverageMode.SELECTED -> Res.string.xr_table_coverage_selected
            SpatialCoverageMode.ALL -> Res.string.xr_table_coverage_all
        }

private val SpatialCoverageOpacity.label: StringResource
    get() =
        when (this) {
            SpatialCoverageOpacity.LIGHT -> Res.string.xr_table_coverage_light
            SpatialCoverageOpacity.MEDIUM -> Res.string.xr_table_coverage_medium
            SpatialCoverageOpacity.STRONG -> Res.string.xr_table_coverage_strong
        }

private val CHOICES_WIDTH = 420.dp
private val CHOICE_GAP = 8.dp
