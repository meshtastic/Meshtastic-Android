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
package org.meshtastic.feature.map.maplibre.layers

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.maplibre.compose.expression.Expression
import org.maplibre.compose.expression.dsl.asBoolean
import org.maplibre.compose.expression.dsl.asString
import org.maplibre.compose.expression.dsl.branch
import org.maplibre.compose.expression.dsl.case
import org.maplibre.compose.expression.dsl.const
import org.maplibre.compose.expression.dsl.feature
import org.maplibre.compose.expression.dsl.image
import org.maplibre.compose.expression.dsl.match
import org.maplibre.compose.expression.value.BooleanValue
import org.maplibre.compose.expression.value.FloatValue
import org.maplibre.compose.interaction.ClickResult
import org.maplibre.compose.interaction.FeatureClickHandler
import org.maplibre.compose.layer.SymbolLayer
import org.maplibre.compose.source.VectorSource
import org.meshtastic.core.model.Node
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Person
import org.meshtastic.core.ui.icon.Temperature
import org.meshtastic.core.ui.util.LocalEmojiFontReady
import org.meshtastic.feature.map.MapNodePolicy
import org.meshtastic.feature.map.maplibre.geojson.ClusterMember
import org.meshtastic.feature.map.maplibre.geojson.MapChipGlyph
import org.meshtastic.feature.map.maplibre.geojson.MapChipKey
import org.meshtastic.feature.map.maplibre.geojson.NodeFeatureKeys
import org.meshtastic.feature.map.maplibre.geojson.featureValue
import org.meshtastic.feature.map.maplibre.geojson.stackMembers
import org.meshtastic.feature.map.maplibre.geojson.toNodeChip

/**
 * Node markers drawn as chips — the rounded, node-coloured badge with the short name in it that
 * [org.meshtastic.core.ui.component.NodeChip] renders everywhere else in the app, and that the Google map also puts on
 * the map.
 *
 * A MapLibre text layer cannot draw a chip's label: a short name can be emoji, which the basemap glyphs lack, and it
 * has no strikethrough or minimum width. So a tinted SDF sprite under `iconTextFit` is no substitute.
 *
 * So the whole chip is rasterized instead, exactly as the Google flavor rasterizes a `NodeChip` per marker. One image
 * per *distinct* chip, and a single layer that picks between them with a `match` on the chip key the feature carries —
 * rather than a layer per chip, which is what made a shared short name a fatal duplicate layer id.
 *
 * @param chipFilter narrows which features get a chip. The main map passes the unclustered-only test; the smaller maps
 *   have no clusters and pass nothing.
 * @param nodes the nodes worth an image, already narrowed and ordered by the caller — [NodeLayers] passes only what the
 *   padded viewport can see, loneliest first, so the budget is spent on what is on screen rather than on whatever
 *   happens to come first in a mesh of thousands.
 */
@Composable
internal fun NodeChipLayer(
    id: String,
    source: VectorSource,
    nodes: List<Node>,
    onNodeClick: ((Int) -> Unit)? = null,
    chipFilter: Expression<BooleanValue>? = null,
    onStackClick: ((List<ClusterMember>) -> Unit)? = null,
) = MapChipLayer(
    id = id,
    source = source,
    // Already ordered by how likely each node is to be drawn on its own; MapChipLayer keeps as many as it can
    // afford.
    chips = remember(nodes) { nodes.map { it.toNodeChip() } },
    chipFilter = chipFilter,
    onClick =
    onNodeClick?.let { click ->
        FeatureClickHandler { event ->
            // The chip the user sees on top is the one they meant. Query order is not that order, so pick
            // by the rank [chipSortKey] draws by — on the Google map the highest zIndex marker takes the tap.
            val tapped = event.hits.map { it.feature.properties }.maxByOrNull { it.chipRank() }
            val stack = tapped?.stackMembers().orEmpty()
            if (onStackClick != null && stack.size > 1) {
                onStackClick(stack)
                ClickResult.Consume
            } else {
                tapped?.get(NodeFeatureKeys.NODE_NUM)?.let { nodeNum ->
                    click(nodeNum.jsonPrimitive.int)
                    ClickResult.Consume
                } ?: ClickResult.Pass
            }
        }
    },
)

/**
 * How far up the stack a node's chip is drawn, mirroring the Google flavor's `NodeClusterItem.zIndex`: this node and
 * favorites ride above everything else, and nothing distinguishes the rest.
 */
internal fun JsonObject?.chipRank(): Int = when {
    this == null -> MapNodePolicy.PRIORITY_ORDINARY
    this[NodeFeatureKeys.IS_SELF]?.jsonPrimitive?.booleanOrNull == true -> MapNodePolicy.PRIORITY_PROMINENT
    this[NodeFeatureKeys.IS_FAVORITE]?.jsonPrimitive?.booleanOrNull == true -> MapNodePolicy.PRIORITY_PROMINENT
    else -> MapNodePolicy.PRIORITY_ORDINARY
}

/**
 * The same ranking as an expression, for the layer's `symbol-sort-key`.
 *
 * With `icon-allow-overlap` on, the spec draws **higher** sort keys over lower ones (it is the other way round when
 * overlap is disallowed, which is what makes this easy to get backwards). Without it the draw order is the source
 * order, so which of two overlapping chips is legible was arbitrary and could change on any data refresh.
 */
private fun chipSortKey(): Expression<FloatValue> = case(
    branch(feature[NodeFeatureKeys.IS_SELF].asBoolean(), const(MapNodePolicy.PRIORITY_PROMINENT.toFloat())),
    branch(feature[NodeFeatureKeys.IS_FAVORITE].asBoolean(), const(MapNodePolicy.PRIORITY_PROMINENT.toFloat())),
    fallback = const(MapNodePolicy.PRIORITY_ORDINARY.toFloat()),
)

/**
 * The chip layer itself: one rasterized image per distinct chip, picked per feature by the [MapChipKey.featureValue]
 * the feature carries under [NodeFeatureKeys.CHIP].
 *
 * Shared by the node maps and the discovery map, which draws differently coloured chips for the same reason.
 */
@Composable
internal fun MapChipLayer(
    id: String,
    source: VectorSource,
    chips: List<MapChipKey>,
    chipFilter: Expression<BooleanValue>? = null,
    onClick: FeatureClickHandler? = null,
) {
    val distinct = remember(chips) { chips.distinct().take(MAX_CHIP_IMAGES) }
    val images = rememberChipImages(distinct)
    val blank = rememberBlankPainter()

    SymbolLayer(id = id, source = source) {
        filter = chipFilter
        iconImage =
            match(
                input = feature[NodeFeatureKeys.CHIP].asString(),
                branches = images.map { (key, chip) -> branch(key, image(chip)) },
                // Nothing at all for a node past the image ceiling, rather than someone else's chip.
                fallback = image(blank, size = DpSize(1.dp, 1.dp)),
            )
        iconAllowOverlap = const(true)
        sortKey = chipSortKey()
        interactions { onClick(handler = onClick) }
    }
}

/**
 * Rasterizes every distinct chip once, and keeps it while the set of chips on the map changes around it.
 *
 * A zoom changes that set on most frames. Bitmaps rather than painters, because maplibre-compose renders a painter
 * through a layer capture that on Android blocks the main thread for each one, and again whenever a chip comes back
 * into view.
 */
@Composable
internal fun rememberChipImages(chips: List<MapChipKey>): Map<String, ImageBitmap> {
    val emojiFontReady = LocalEmojiFontReady.current
    val measurer = key(emojiFontReady) { rememberTextMeasurer() }
    val density = LocalDensity.current
    val textStyle = MaterialTheme.typography.labelLarge

    // Vector painters have to be built in composition, so they are resolved here and handed to the rasterizer rather
    // than looked up inside it.
    val glyphs =
        mapOf(
            MapChipGlyph.SENSOR to rememberVectorPainter(MeshtasticIcons.Temperature),
            MapChipGlyph.SOCIAL to rememberVectorPainter(MeshtasticIcons.Person),
        )

    val drawn = remember(measurer, density, textStyle, glyphs) { mutableMapOf<MapChipKey, ImageBitmap>() }
    return remember(chips, drawn) {
        val images = chips.associate { chip ->
            chip.featureValue() to drawn.getOrPut(chip) { chip.rasterize(measurer, textStyle, density, glyphs) }
        }
        if (drawn.size > MAX_KEPT_CHIP_IMAGES) drawn.keys.retainAll(chips.toSet())
        images
    }
}

private fun MapChipKey.rasterize(
    measurer: TextMeasurer,
    textStyle: TextStyle,
    density: Density,
    glyphs: Map<MapChipGlyph, Painter>,
): ImageBitmap {
    val style =
        textStyle.copy(textDecoration = TextDecoration.LineThrough.takeIf { struckThrough }, color = Color(foreground))
    // A chip carrying a glyph shows the icon instead of the name, so it measures no text.
    val layout = if (glyph == null) measurer.measure(AnnotatedString(label), style, density = density) else null

    // NodeChip is a Card with 8dp of horizontal padding around text that is at least 64dp wide and 28dp tall. Sizing
    // the sprite the same way is what keeps a map chip the size of the chip in the node list. An icon chip needs no
    // room for text, so it is a square badge instead.
    val width =
        with(density) {
            layout?.let { maxOf(MIN_WIDTH_DP.dp, it.size.width.toDp() + HORIZONTAL_PADDING_DP.dp * 2) } ?: HEIGHT_DP.dp
        }
    val cornerRadiusPx = with(density) { CORNER_RADIUS_DP.dp.toPx() }
    val borderPx = if (outlined) with(density) { BORDER_DP.dp.toPx() } else 0f

    val painter =
        ChipPainter(
            chip = this,
            layout = layout,
            cornerRadiusPx = cornerRadiusPx,
            borderPx = borderPx,
            glyphPainter = glyph?.let(glyphs::get),
            glyphSizePx = with(density) { GLYPH_DP.dp.toPx() },
        )
    val pixels = with(density) { IntSize(width.roundToPx(), HEIGHT_DP.dp.roundToPx()) }
    val bitmap = ImageBitmap(pixels.width, pixels.height)
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bitmap), pixels.toSize()) {
        with(painter) { draw(size) }
    }
    return bitmap
}

/** Draws the chip: the marker's colour behind, and its name or its icon centred in the foreground colour. */
private class ChipPainter(
    private val chip: MapChipKey,
    private val layout: TextLayoutResult?,
    private val cornerRadiusPx: Float,
    private val borderPx: Float,
    private val glyphPainter: Painter?,
    private val glyphSizePx: Float,
) : Painter() {
    // Never read: the caller always names an explicit size, which is what makes the chip's width follow its text.
    override val intrinsicSize: Size = Size.Unspecified

    override fun DrawScope.onDraw() {
        drawRoundRect(color = Color(chip.background), cornerRadius = CornerRadius(cornerRadiusPx))
        if (borderPx > 0f) {
            // Inset by half the stroke: a centred stroke on the sprite's own edge would be clipped to half width.
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(borderPx / 2f, borderPx / 2f),
                size = Size(size.width - borderPx, size.height - borderPx),
                cornerRadius = CornerRadius(cornerRadiusPx),
                style = Stroke(width = borderPx),
            )
        }
        if (glyphPainter != null) {
            val glyph = Size(glyphSizePx, glyphSizePx)
            translate(left = (size.width - glyphSizePx) / 2f, top = (size.height - glyphSizePx) / 2f) {
                with(glyphPainter) { draw(glyph, colorFilter = ColorFilter.tint(Color(chip.foreground))) }
            }
        } else if (layout != null) {
            drawText(
                textLayoutResult = layout,
                topLeft =
                Offset(
                    x = (size.width - layout.size.width) / 2f,
                    y = (size.height - layout.size.height) / 2f,
                ),
            )
        }
    }
}

/** The image a node past [MAX_CHIP_IMAGES] resolves to: one transparent pixel, drawn once. */
@Composable
private fun rememberBlankPainter(): Painter = remember {
    object : Painter() {
        override val intrinsicSize: Size = Size.Unspecified

        override fun DrawScope.onDraw() = Unit
    }
}

/** Material 3's `shapes.small`, which is the shape NodeChip asks its Card for. */
private const val CORNER_RADIUS_DP = 8
private const val MIN_WIDTH_DP = 64
private const val HEIGHT_DP = 28
private const val HORIZONTAL_PADDING_DP = 8

/** Border width for an outlined chip, matching the discovery map's own 1dp. */
private const val BORDER_DP = 1

/** Icon size inside a glyph chip, matching the discovery marker's own 16dp. */
private const val GLYPH_DP = 16

/**
 * A ceiling on how many chip images one layer will show.
 *
 * Each distinct chip is a bitmap uploaded to the style, so this bounds both the style's memory and the size of the
 * `match` expression. Far above any real mesh in view; it exists so a pathological node list degrades instead of
 * stalling — and what it degrades to is the plain coloured dot `NodeLayers` draws underneath, which stays visible and
 * tappable.
 */
private const val MAX_CHIP_IMAGES = 250

/** How many drawn chips are kept before those off the map are dropped. */
private const val MAX_KEPT_CHIP_IMAGES = MAX_CHIP_IMAGES * 2
