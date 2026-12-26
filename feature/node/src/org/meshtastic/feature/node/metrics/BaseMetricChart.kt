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
package org.meshtastic.feature.node.metrics

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import com.patrykandpatrick.vico.compose.cartesian.AutoScrollCondition
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.FadingEdges
import com.patrykandpatrick.vico.compose.cartesian.Scroll
import com.patrykandpatrick.vico.compose.cartesian.VicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.Zoom
import com.patrykandpatrick.vico.compose.cartesian.axis.Axis
import com.patrykandpatrick.vico.compose.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.compose.cartesian.decoration.Decoration
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarkerVisibilityListener
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.cartesian.rememberFadingEdges
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoZoomState
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.model.TelemetryType
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.collapse_chart
import org.meshtastic.core.resources.expand_chart
import org.meshtastic.core.resources.info
import org.meshtastic.core.resources.logs
import org.meshtastic.core.resources.save
import org.meshtastic.core.ui.component.MainAppBar
import org.meshtastic.core.ui.icon.BarChart
import org.meshtastic.core.ui.icon.Info
import org.meshtastic.core.ui.icon.List
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Save
import kotlin.math.roundToInt

/** Minimum x-step (in seconds) to prevent the default GCD from producing a value of 1 with irregular timestamps. */
private const val MIN_X_STEP_SECONDS = 60.0
private const val STACKED_CHART_FRACTION = 0.45f

/**
 * A generic chart host for Meshtastic metric charts. Handles common boilerplate for markers, scrolling, and point
 * selection synchronization.
 *
 * Uses [FadingEdges] to indicate scrollable content beyond the visible area, and accepts optional [Decoration]s for
 * reference threshold lines/bands. The chart is one canvas, so [summary] is all a screen reader gets from it.
 */
@Composable
fun GenericMetricChart(
    modelProducer: CartesianChartModelProducer,
    layers: List<LineCartesianLayer>,
    summary: List<ChartSeriesSummary>,
    modifier: Modifier = Modifier,
    startAxis: VerticalAxis<Axis.Position.Vertical.Start>? = null,
    endAxis: VerticalAxis<Axis.Position.Vertical.End>? = null,
    bottomAxis: HorizontalAxis<Axis.Position.Horizontal.Bottom>? = null,
    marker: CartesianMarker? = null,
    decorations: List<Decoration> = emptyList(),
    selectedX: Double? = null,
    onPointSelected: ((Double) -> Unit)? = null,
    vicoScrollState: VicoScrollState = rememberVicoScrollState(),
) {
    val description = chartDescription(summary)
    // Key on layer count so Compose rebuilds the entire subtree when legend chip toggles
    // add/remove layers. rememberCartesianChart uses vararg internally, so changing the
    // argument count without a key corrupts the slot table.
    key(layers.size) {
        val zoomState = rememberVicoZoomState(zoomEnabled = true, initialZoom = Zoom.Content)

        val markerVisibilityListener =
            remember(onPointSelected) {
                object : CartesianMarkerVisibilityListener {
                    override fun onShown(marker: CartesianMarker, targets: List<CartesianMarker.Target>) {
                        targets.firstOrNull()?.let { onPointSelected?.invoke(it.x) }
                    }

                    override fun onUpdated(marker: CartesianMarker, targets: List<CartesianMarker.Target>) {
                        targets.firstOrNull()?.let { onPointSelected?.invoke(it.x) }
                    }
                }
            }

        CartesianChartHost(
            chart =
            @Suppress("SpreadOperator")
            rememberCartesianChart(
                *layers.toTypedArray(),
                startAxis = startAxis,
                endAxis = endAxis,
                bottomAxis = bottomAxis,
                marker = marker,
                markerVisibilityListener = markerVisibilityListener,
                persistentMarkers = { _ -> if (selectedX != null && marker != null) marker at selectedX },
                fadingEdges = rememberFadingEdges(),
                decorations = decorations,
                // Telemetry timestamps arrive at irregular intervals. Without an explicit
                // x-step, Vico computes the GCD of consecutive x-value differences which can
                // be as small as 1 second, making the chart logically enormous. A 60-second
                // floor keeps the internal slot count reasonable for any practical interval.
                getXStep = { model, _, _ -> maxOf(model.getXDeltaGcd(), MIN_X_STEP_SECONDS) },
            ),
            modelProducer = modelProducer,
            modifier = modifier.semantics { contentDescription = description },
            scrollState = vicoScrollState,
            zoomState = zoomState,
        )
    }
}

/**
 * Common scaffold for all metric chart composables. Provides:
 * - A [Column] container with the supplied [modifier]
 * - An empty-data guard (returns early when [isEmpty] is true)
 * - A remembered [CartesianChartModelProducer] passed to [content]
 * - A trailing [Legend] strip
 *
 * @param isEmpty Whether the chart data is empty — when true, nothing is rendered.
 * @param legendData Legend items shown below the chart.
 * @param hiddenSet Indices of hidden legend items (toggleable legend).
 * @param onToggle Callback when a legend item is toggled; when null, a read-only legend is rendered.
 * @param content Builder lambda receiving the [CartesianChartModelProducer] and a standard `Modifier.weight(1f)`
 *   suitable for the chart area.
 *
 * A single [CartesianChartModelProducer] is created per scaffold instance. Vico forbids swapping the producer attached
 * to a live [CartesianChartHost] (it throws "A new `CartesianChartModelProducer` was provided…"), so callers must push
 * new data through [CartesianChartModelProducer.runTransaction] instead of recreating the producer. Keying the scaffold
 * on external state (e.g. a selected channel) caused exactly that crash, so the previous `key` parameter was removed.
 */
@Composable
fun MetricChartScaffold(
    isEmpty: Boolean,
    legendData: List<LegendData>,
    modifier: Modifier = Modifier,
    hiddenSet: Set<Int> = emptySet(),
    onToggle: ((Int) -> Unit)? = null,
    content: @Composable ColumnScope.(CartesianChartModelProducer, Modifier) -> Unit,
) {
    Column(modifier = modifier) {
        if (isEmpty) return@Column
        val modelProducer = remember { CartesianChartModelProducer() }
        val chartModifier = Modifier.weight(1f).padding(horizontal = 8.dp).padding(bottom = 0.dp)
        content(modelProducer, chartModifier)
        Legend(
            legendData = legendData,
            modifier = Modifier.padding(top = 0.dp),
            hiddenSet = hiddenSet,
            onToggle = onToggle,
        )
    }
}

/**
 * An adaptive layout for metric screens. Splits side-by-side when [calculatePaneScaffoldDirective] allows more than one
 * horizontal partition and the layout's own width is in the expanded size class, and stacks otherwise. The second check
 * matters when the screen is an extra pane: the window is expanded but the pane is not. When [isChartExpanded] is true,
 * the card list is hidden and the chart fills the available space.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun AdaptiveMetricLayout(
    chartPart: @Composable (Modifier) -> Unit,
    listPart: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    isChartExpanded: Boolean = false,
) {
    val windowAllowsSplit = calculatePaneScaffoldDirective(currentWindowAdaptiveInfoV2()).maxHorizontalPartitions > 1
    BoxWithConstraints(modifier = modifier) {
        val paneIsExpanded =
            WindowSizeClass.BREAKPOINTS_V2.computeWindowSizeClass(maxWidth.value, maxHeight.value)
                .isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND)
        MetricPanes(
            chartPart = chartPart,
            listPart = listPart,
            isSplit = windowAllowsSplit && paneIsExpanded,
            isChartExpanded = isChartExpanded,
            splitListWidth = maxWidth / 2,
        )
    }
}

@Composable
private fun MetricPanes(
    chartPart: @Composable (Modifier) -> Unit,
    listPart: @Composable (Modifier) -> Unit,
    isSplit: Boolean,
    isChartExpanded: Boolean,
    splitListWidth: Dp,
    modifier: Modifier = Modifier,
) {
    if (isSplit) {
        Row(modifier = modifier.fillMaxSize()) {
            chartPart(Modifier.weight(1f).fillMaxHeight())
            // Not weighted: a weight fixes the pane's width, so the shrink could not narrow it
            // and the chart would jump.
            AnimatedVisibility(
                visible = !isChartExpanded,
                modifier = Modifier.fillMaxHeight(),
                enter = expandHorizontally(MaterialTheme.motionScheme.defaultSpatialSpec()),
                exit = shrinkHorizontally(MaterialTheme.motionScheme.defaultSpatialSpec()),
            ) {
                listPart(Modifier.width(splitListWidth).fillMaxHeight())
            }
        }
    } else {
        // The chart's height animates and the weighted list takes what is left; a weighted AnimatedVisibility could
        // not shrink, so the panes snapped to an even split and then jumped.
        val chartFraction =
            animateFloatAsState(
                targetValue = if (isChartExpanded) 1f else STACKED_CHART_FRACTION,
                animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
            )
        val showList by remember(isChartExpanded) { derivedStateOf { !isChartExpanded || chartFraction.value < 1f } }
        Column(modifier = modifier.fillMaxSize()) {
            chartPart(
                Modifier.fillMaxWidth().layout { measurable, constraints ->
                    val height =
                        (constraints.maxHeight * chartFraction.value)
                            .roundToInt()
                            .coerceIn(constraints.minHeight, constraints.maxHeight)
                    val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                },
            )
            if (showList) listPart(Modifier.fillMaxWidth().weight(1f))
        }
    }
}

/**
 * A high-level template for metric screens that handles the Scaffold, AppBar, adaptive layout, and chart-to-list
 * synchronisation.
 *
 * @param extraActions Additional composable actions rendered in the app bar before the standard buttons (e.g. a
 *   cooldown traceroute button).
 * @param onExportCsv When non-null, a Save [IconButton] is rendered in the app bar that invokes this callback. This
 *   centralises the CSV export affordance so individual screens only need to provide the export logic.
 * @param bottomContent Optional content pinned below the adaptive chart/list area.
 */
@Composable
@Suppress("LongMethod")
fun <T> BaseMetricScreen(
    onNavigateUp: () -> Unit,
    telemetryType: TelemetryType?,
    titleRes: StringResource,
    nodeName: String,
    data: List<T>,
    timeProvider: (T) -> Double,
    infoData: List<InfoDialogData> = emptyList(),
    onRequestTelemetry: (() -> Unit)? = null,
    onExportCsv: (() -> Unit)? = null,
    extraActions: @Composable () -> Unit = {},
    chartPart: @Composable (Modifier, Double?, VicoScrollState, (Double) -> Unit) -> Unit,
    listPart: @Composable (Modifier, Double?, LazyListState, (Double) -> Unit) -> Unit,
    controlPart: @Composable () -> Unit = {},
    bottomContent: @Composable () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var displayInfoDialog by rememberSaveable { mutableStateOf(false) }
    var isChartExpanded by rememberSaveable { mutableStateOf(false) }

    val lazyListState = rememberLazyListState()
    val vicoScrollState =
        rememberVicoScrollState(
            autoScroll = Scroll.Absolute.End,
            autoScrollCondition = AutoScrollCondition.OnModelGrowth,
        )
    val coroutineScope = rememberCoroutineScope()
    var selectedX by remember { mutableStateOf<Double?>(null) }

    Scaffold(
        modifier = modifier,
        topBar = {
            MainAppBar(
                title = nodeName,
                subtitle = stringResource(titleRes) + " (${data.size} ${stringResource(Res.string.logs)})",
                ourNode = null,
                showNodeChip = false,
                canNavigateUp = true,
                onNavigateUp = onNavigateUp,
                actions = {
                    extraActions()
                    if (onExportCsv != null && data.isNotEmpty()) {
                        IconButton(onClick = onExportCsv) {
                            Icon(
                                imageVector = MeshtasticIcons.Save,
                                contentDescription = stringResource(Res.string.save),
                            )
                        }
                    }
                    IconToggleButton(checked = isChartExpanded, onCheckedChange = { isChartExpanded = it }) {
                        Icon(
                            imageVector =
                            if (isChartExpanded) {
                                MeshtasticIcons.List
                            } else {
                                MeshtasticIcons.BarChart
                            },
                            contentDescription =
                            stringResource(
                                if (isChartExpanded) Res.string.collapse_chart else Res.string.expand_chart,
                            ),
                        )
                    }
                    if (infoData.isNotEmpty()) {
                        IconButton(onClick = { displayInfoDialog = true }) {
                            Icon(
                                imageVector = MeshtasticIcons.Info,
                                contentDescription = stringResource(Res.string.info),
                            )
                        }
                    }
                    if (telemetryType != null) {
                        RequestTelemetryButton(
                            onClick = { onRequestTelemetry?.invoke() },
                            modifier = Modifier.testTag("refresh_button"),
                        )
                    }
                },
                onClickChip = {},
            )
        },
    ) { innerPadding ->
        Column(modifier = Modifier.padding(innerPadding)) {
            if (displayInfoDialog) {
                LegendInfoDialog(infoData = infoData, onDismiss = { displayInfoDialog = false })
            }

            controlPart()

            AdaptiveMetricLayout(
                isChartExpanded = isChartExpanded,
                modifier = Modifier.weight(1f),
                chartPart = { modifier ->
                    chartPart(modifier, selectedX, vicoScrollState) { x ->
                        selectedX = x
                        val index = data.indexOfFirst { timeProvider(it) == x }
                        if (index != -1) {
                            coroutineScope.launch { lazyListState.animateScrollToItem(index) }
                        }
                    }
                },
                listPart = { modifier ->
                    listPart(modifier, selectedX, lazyListState) { x ->
                        selectedX = x
                        coroutineScope.launch {
                            vicoScrollState.animateScroll(Scroll.Absolute.x(x, CommonCharts.SCROLL_BIAS))
                        }
                    }
                },
            )

            bottomContent()
        }
    }
}
