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

package org.meshtastic.feature.xr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.compose.LocalSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.IntSize2d
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.PanelEntity
import androidx.xr.scenecore.scene
import dev.zacsweers.metrox.viewmodel.ViewModelGraph
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.di.graphAccessor
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_terrain_layer_elevation
import org.meshtastic.core.resources.xr_terrain_links
import org.meshtastic.core.resources.xr_terrain_places
import org.meshtastic.core.resources.xr_terrain_zoom
import org.meshtastic.core.ui.component.rememberHoistedSliderState
import org.meshtastic.core.ui.di.MeshtasticDiRoot
import org.meshtastic.feature.map.terrain.spatial.SpatialWheelLayout
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The chip for the direct links between nodes, [offered] only when there are some to show. */
@Composable
internal fun LinksChip(offered: Boolean, shown: Boolean, onToggle: () -> Unit) {
    if (offered) ToggleChip(stringResource(Res.string.xr_terrain_links), shown, onToggle)
}

/** The zoom slider under its name: [onChange] as it is dragged, [onDone] when it is let go. */
@Composable
internal fun ZoomSlider(value: Float, onChange: (Float) -> Unit, onDone: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(TARGET_GAP)) {
        Text(stringResource(Res.string.xr_terrain_zoom), style = MaterialTheme.typography.labelLarge)
        Slider(
            state = rememberHoistedSliderState(value),
            onValueChange = onChange,
            onValueChangeFinished = onDone,
            // XrTargetSize: Android XR's pointer target, above Material's 48dp.
            modifier = Modifier.heightIn(min = XrTargetSize),
        )
    }
}

/** The control panel's face: [content], then who to credit for what is on the table. */
@Composable
internal fun MapControls(credits: List<String>, content: @Composable () -> Unit) {
    Surface(tonalElevation = 3.dp) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(TARGET_GAP),
        ) {
            content()
            if (credits.isNotEmpty()) {
                Text(credits.joinToString(" · "), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
internal fun ToggleChip(label: String, selected: Boolean, onClick: () -> Unit) {
    // XrTargetSize: Android XR's pointer target, above Material's 48dp.
    FilterChip(selected, onClick, label = { Text(label) }, modifier = Modifier.heightIn(min = XrTargetSize))
}

/** [overlays], the chips for what is drawn over the ground, then one per basemap and one for the elevation colors. */
@Composable
internal fun LayerChips(
    imagery: List<TerrainImagery>,
    selected: TerrainImagery?,
    onSelect: (TerrainImagery?) -> Unit,
    overlays: @Composable () -> Unit,
) {
    // Wrapped onto as many rows as they need: a row that scrolls is hard to work with a pointed ray. Targets keep
    // Material's 8 dp apart both ways, so one is not hit for its neighbor.
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(TARGET_GAP),
        verticalArrangement = Arrangement.spacedBy(TARGET_GAP),
    ) {
        overlays()
        for (layer in imagery) {
            FilterChip(
                selected = layer.id == selected?.id,
                onClick = { onSelect(layer) },
                label = { Text(layer.label) },
                // XrTargetSize: Android XR's pointer target, above Material's 48dp.
                modifier = Modifier.heightIn(min = XrTargetSize),
            )
        }
        FilterChip(
            selected = selected == null,
            onClick = { onSelect(null) },
            label = { Text(stringResource(Res.string.xr_terrain_layer_elevation)) },
            // XrTargetSize: Android XR's pointer target, above Material's 48dp.
            modifier = Modifier.heightIn(min = XrTargetSize),
        )
    }
}

/**
 * The map's controls on a panel below the table's front edge, leaning back to face the user, which goes where the table
 * is moved and is there while the ground is rebuilt. It is not a child of the table: a drag on a child of a movable
 * entity, the zoom slider's, moves the entity, so the panel is placed beside it and follows its pose instead.
 */
@Composable
internal fun TableControls(stage: TableStage?, session: Session, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val composition = rememberCompositionContext()
    // A view outside the activity's own tree finds neither of these by itself, and Compose will not start without.
    val lifecycle = LocalLifecycleOwner.current
    val savedState = LocalSavedStateRegistryOwner.current
    val shown by rememberUpdatedState(content)
    DisposableEffect(stage) {
        val table = stage ?: return@DisposableEffect onDispose {}
        val density = context.resources.displayMetrics.density
        val width = (CONTROLS_WIDTH_DP * density).toInt()
        val view = ComposeView(context)
        view.setViewTreeLifecycleOwner(lifecycle)
        view.setViewTreeSavedStateRegistryOwner(savedState)
        val main = session.scene.mainPanelEntity
        val panel = PanelEntity.create(session, view, IntSize2d(width, width / 2), "map controls", Pose.Identity, main)
        table.hang(panel)
        fun place() {
            // In the main panel's units, from the root's pose: the top edge under the grab bar, the rest hanging
            // forward and down from there.
            val root = table.currentRootPose()
            val half = panel.size.height / 2
            val lean = CONTROLS_LEAN_DEGREES * PI.toFloat() / 180f
            val top = Vector3(0f, CONTROLS_TOP, TABLE_DISK_RADIUS + SpatialWheelLayout.REACH + CONTROLS_GAP)
            val middle = top * table.rootScale + Vector3(0f, -half * cos(lean), half * sin(lean))
            // The system's 32 dp panel corner, which a panel made here does not get: dp to meters by the panel's own
            // size in pixels and in its units.
            panel.cornerRadius = PANEL_CORNER_DP * density * panel.size.width / panel.sizeInPixels.width
            val leaning = Quaternion.fromAxisAngle(Vector3.Right, -CONTROLS_LEAN_DEGREES)
            panel.setPose(Pose(root.transformPoint(middle), root.rotation * leaning))
        }
        table.placeControls = ::place
        place()
        view.setParentCompositionContext(composition)
        view.setContent {
            MeshtasticDiRoot(graphAccessor<ViewModelGraph>().metroViewModelFactory) {
                // As tall as what is on it, measured free of the panel's current height.
                Box(
                    Modifier.wrapContentHeight(align = Alignment.Top, unbounded = true).onSizeChanged {
                        if (!table.isGone && it.height > 0 && it.height != panel.sizeInPixels.height) {
                            panel.sizeInPixels = IntSize2d(width, it.height)
                            place()
                        }
                    },
                ) {
                    shown()
                }
            }
        }
        onDispose {
            table.placeControls = null
            table.letGo(panel)
        }
    }
}

/** The place names on offer, null until the source says it has some, and whether they are switched on. */
internal class PlacesChoice(val offered: TerrainPlaceSource?, val on: MutableState<Boolean>) {
    val shown: TerrainPlaceSource?
        get() = offered?.takeIf { on.value }
}

/** Who to credit for what is on the table, each once. */
internal fun credits(layer: TerrainImagery?, buildings: TerrainBuildingSource?, places: PlacesChoice): List<String> =
    listOfNotNull(layer?.attribution, buildings?.attribution, places.shown?.attribution).distinct()

@Composable
internal fun rememberPlaces(source: TerrainBuildingSource?): PlacesChoice {
    val offered by
        produceState<TerrainPlaceSource?>(null, source) {
            value = source?.places?.takeIf { orWithout("Place names", false) { it.available() } }
        }
    return PlacesChoice(offered, rememberSaveable { mutableStateOf(true) })
}

@Composable
internal fun PlacesChip(places: PlacesChoice) {
    if (places.offered == null) return
    ToggleChip(stringResource(Res.string.xr_terrain_places), places.on.value) { places.on.value = !places.on.value }
}

private const val CONTROLS_WIDTH_DP = 480
private const val PANEL_CORNER_DP = 32f
private val TARGET_GAP = 8.dp
private const val CONTROLS_LEAN_DEGREES = 35f
private const val CONTROLS_TOP = -0.08f
private const val CONTROLS_GAP = 0.05f
