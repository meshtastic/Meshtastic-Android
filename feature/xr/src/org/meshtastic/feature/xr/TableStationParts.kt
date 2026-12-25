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

import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.map.terrain.spatial.cross
import org.meshtastic.feature.map.terrain.spatial.dot
import org.meshtastic.feature.map.terrain.spatial.minus
import org.meshtastic.feature.map.terrain.spatial.normalized
import org.meshtastic.feature.map.terrain.spatial.plus
import org.meshtastic.feature.map.terrain.spatial.times
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Eight wings, each two blankets either side of its mast, in panels of cells. */
internal fun MeshAccumulator.stationSolarWings() {
    for (wx in STATION_WINGS) {
        for (sign in STATION_SIDES) {
            for (side in STATION_SIDES) {
                stationBlanket(wx + side * (STATION_WING_WIDTH * BLANKET_MIDDLE + BLANKET_OFFSET), sign)
            }
        }
    }
}

private fun MeshAccumulator.stationBlanket(x: Float, sign: Float) {
    val length = (STATION_WING_LENGTH - CELL_GAP * (CELL_PANELS + 1)) / CELL_PANELS
    val width = STATION_WING_WIDTH / 2 - BLANKET_MARGIN
    val half = Vec3(width / 2, BLANKET_HALF_THICKNESS, length / 2)
    for (panel in 0 until CELL_PANELS) {
        val along = STATION_WING_GAP + CELL_GAP + (length + CELL_GAP) * panel + length / 2
        stationBlock(StationBlock(Vec3(x, 0f, sign * along), half), SOLAR)
    }
}

/** The roll-out arrays over six of the wings, and the Russian segment's and the docked ships' wings. */
internal fun MeshAccumulator.stationRolloutWings() {
    for ((wx, sign) in ROLLOUTS) stationRolloutArray(wx, sign)
    for (block in FIXED_WINGS) stationBlock(block, ROLLOUT)
}

/** A roll-out array, canted over the outer half of a wing. */
private fun MeshAccumulator.stationRolloutArray(wx: Float, sign: Float) {
    val across = Vec3(cos(ROLLOUT_CANT), sin(ROLLOUT_CANT), 0f)
    val normal = Vec3(0f, 0f, 1f).cross(across)
    val start = STATION_WING_GAP + ROLLOUT_START
    val length = (ROLLOUT_LENGTH - ROLLOUT_GAP * (ROLLOUT_PANELS - 1)) / ROLLOUT_PANELS
    for (panel in 0 until ROLLOUT_PANELS) {
        val along = start + (length + ROLLOUT_GAP) * panel + length / 2
        stationBox(
            Vec3(wx, ROLLOUT_HEIGHT, sign * along),
            across * ROLLOUT_HALF_WIDTH,
            normal * ROLLOUT_HALF_THICKNESS,
            Vec3(0f, 0f, length / 2),
            ROLLOUT,
        )
    }
    val foot = Vec3(wx, 0f, sign * start)
    val head = Vec3(wx, ROLLOUT_HEIGHT, sign * (start + ROLLOUT_LEAN))
    stationStrut(foot, head, ROLLOUT_STRUT_WIDTH, ROLLOUT)
}

/** The main radiators, three each side of the middle, and the smaller ones by the wings. */
internal fun MeshAccumulator.stationRadiators() {
    stationMainRadiators()
    // The smaller radiators by the wings, hanging straight down.
    for (side in STATION_SIDES) {
        for (panel in 0 until SIDE_PANELS) {
            val y = -STATION_TRUSS_HALF_WIDTH - SIDE_DROP - SIDE_PITCH * (panel + HALF_STEP)
            val half = Vec3(SIDE_HALF_THICKNESS, SIDE_HALF_HEIGHT, SIDE_HALF_DEPTH)
            stationBlock(StationBlock(Vec3(side * SIDE_X, y, 0f), half), RADIATOR)
        }
    }
}

/** Hanging down and aft in eight panels. */
private fun MeshAccumulator.stationMainRadiators() {
    val down = Vec3(0f, -1f, -AFT_SLANT).normalized()
    val face = down.cross(Vec3(1f, 0f, 0f))
    for (side in STATION_SIDES) {
        for (strip in 0 until STRIPS) {
            val x = side * (STRIP_X + strip * STRIP_PITCH)
            for (panel in 0 until MAIN_PANELS) {
                val along = MAIN_START + (MAIN_PANEL_LENGTH + MAIN_GAP) * panel + MAIN_PANEL_LENGTH / 2
                stationBox(
                    Vec3(x, -STATION_TRUSS_HALF_WIDTH, 0f) + down * along,
                    Vec3(MAIN_HALF_WIDTH, 0f, 0f),
                    face * MAIN_HALF_THICKNESS,
                    down * (MAIN_PANEL_LENGTH / 2),
                    RADIATOR,
                )
            }
        }
    }
}

/** The cupola's round top window, looking down, and a window in each of its sides. */
internal fun MeshAccumulator.stationWindows() {
    val cy = STATION_CUPOLA_BOTTOM
    val top = Vec3(STATION_CUPOLA_X, cy, STATION_UNITY_Z)
    val under = Vec3(STATION_CUPOLA_X, cy - PANE_DEPTH, STATION_UNITY_Z)
    stationTube(StationRun(under, top, PANE_RADIUS), WINDOW)
    for (i in 0 until STATION_CUPOLA_SIDES) {
        val angle = (i + HALF_STEP) * 2 * PI.toFloat() / STATION_CUPOLA_SIDES
        val mid = Vec3(cos(angle), 0f, sin(angle))
        val slope = (Vec3(0f, SLOPE_RISE, 0f) + mid * SLOPE_RUN).normalized()
        val center = Vec3(STATION_CUPOLA_X, cy + PANE_LIFT, STATION_UNITY_Z) + mid * PANE_REACH
        val along = Vec3(0f, 1f, 0f).cross(mid).normalized()
        val outward = along.cross(slope).normalized()
        stationBox(
            center + outward * PANE_PROUD,
            along * PANE_HALF_WIDTH,
            outward * PANE_HALF_THICKNESS,
            (slope - outward * slope.dot(outward)).normalized() * PANE_HALF_HEIGHT,
            WINDOW,
        )
    }
}

/** Canadarm2 reaching out from its base, two booms between its joints, and Kibo's small arm. */
internal fun MeshAccumulator.stationArms() {
    for (run in ARM_RUNS) stationTube(run, ARM)
}

/** Payload carriers on the truss, AMS-02, Kibo's outdoor platform and Dragon's heat shield and trunk. */
internal fun MeshAccumulator.stationCarriers() {
    for (block in DARK_BLOCKS) stationBlock(block, DARK)
    for (run in DARK_RUNS) stationTube(run, DARK)
}

/**
 * The Meshtastic mark, read from the front, standing proud of its plate: the slash and the two legs of the peak, each a
 * convex piece.
 */
internal fun MeshAccumulator.stationLogo() {
    val bottom = STATION_TRUSS_HALF_WIDTH * STATION_CENTER_TOP_SCALE + LOGO_LIFT
    for (piece in LOGO_OUTLINE) {
        val outline = piece.map { (x, y) -> Vec3(x * STATION_LOGO_WIDTH, 0f, -y * STATION_LOGO_WIDTH) }
        stationPrism(outline, bottom, bottom + LOGO_THICKNESS, LOGO)
    }
}

/** A blanket's middle is this share of the wing's width out from its mast. */
private const val BLANKET_MIDDLE = 0.25f
private const val BLANKET_OFFSET = 0.0002f
private const val BLANKET_MARGIN = 0.0005f
private const val BLANKET_HALF_THICKNESS = 0.0001f
private const val CELL_PANELS = 10
private const val CELL_GAP = 0.00025f
private const val ROLLOUT_CANT = 0.2f
private const val ROLLOUT_PANELS = 6
private const val ROLLOUT_GAP = 0.0002f
private const val ROLLOUT_LENGTH = 0.02f
private const val ROLLOUT_START = 0.0125f
private const val ROLLOUT_HEIGHT = 0.0011f
private const val ROLLOUT_HALF_WIDTH = 0.0031f
private const val ROLLOUT_HALF_THICKNESS = 0.00008f
private const val ROLLOUT_LEAN = 0.001f
private const val ROLLOUT_STRUT_WIDTH = 0.0003f
private const val AFT_SLANT = 0.9f
private const val STRIPS = 3
private const val STRIP_X = 0.0127f
private const val STRIP_PITCH = 0.0037f
private const val MAIN_PANELS = 8
private const val MAIN_PANEL_LENGTH = 0.0023f
private const val MAIN_GAP = 0.00015f
private const val MAIN_START = 0.0006f
private const val MAIN_HALF_WIDTH = 0.0016f
private const val MAIN_HALF_THICKNESS = 0.0001f
private const val SIDE_X = 0.0475f
private const val SIDE_PANELS = 6
private const val SIDE_DROP = 0.0006f
private const val SIDE_PITCH = 0.0021f
private const val SIDE_HALF_THICKNESS = 0.0001f
private const val SIDE_HALF_HEIGHT = 0.00095f
private const val SIDE_HALF_DEPTH = 0.0016f
private const val HALF_STEP = 0.5f
private const val PANE_DEPTH = 0.00006f
private const val PANE_RADIUS = 0.00085f
private const val SLOPE_RISE = 0.002f
private const val SLOPE_RUN = 0.0005f
private const val PANE_LIFT = 0.001f
private const val PANE_REACH = 0.00128f
private const val PANE_PROUD = 0.00004f
private const val PANE_HALF_WIDTH = 0.0004f
private const val PANE_HALF_THICKNESS = 0.00003f
private const val PANE_HALF_HEIGHT = 0.00055f
private const val LOGO_LIFT = 0.0003f
private const val LOGO_THICKNESS = 0.00025f

/** The main solar wings' blankets: their amber, as they look in sunlight. */
private val SOLAR = StationPaint(Rgb(0.62f, 0.43f, 0.17f))

/** The roll-out arrays, and the Russian segment's and the docked ships' wings: the newer cells' deep blue. */
private val ROLLOUT = StationPaint(Rgb(0.1f, 0.13f, 0.27f))
private val RADIATOR = StationPaint(Rgb(0.95f, 0.95f, 0.95f))

/** The cupola's windows: dark glass with the module's light behind it, the two added. */
private val WINDOW = StationPaint(Rgb(0.58f, 0.575f, 0.565f), glows = true)

/** Canadarm2 and Kibo's small arm. */
private val ARM = StationPaint(Rgb(0.93f, 0.93f, 0.93f))

/** Payload carriers, Kibo's outdoor platform and Dragon's trunk. */
private val DARK = StationPaint(Rgb(0.22f, 0.22f, 0.22f))

/** Meshtastic green, glowing so it reads in the station's shade. */
private val LOGO = StationPaint(Rgb(103f / 255f, 234f / 255f, 148f / 255f), glows = true)

/** Which wings carry a roll-out array: where along the truss, and which side of it. */
private val ROLLOUTS =
    listOf(-0.0535f to 1f, -0.0535f to -1f, 0.0415f to 1f, 0.0415f to -1f, 0.0535f to 1f, 0.0535f to -1f)

private val FIXED_WINGS = STATION_SIDES.flatMap { side ->
    listOf(
        // Zvezda's wings, out either side of its wide end.
        StationBlock(Vec3(side * 0.0088f, STATION_MODULE_Y, -0.0368f), Vec3(0.0058f, 0.0001f, 0.0016f)),
        // The Soyuz's wings on Poisk, and the Progress's at the back.
        StationBlock(Vec3(side * 0.0037f, 0.0066f, -0.0276f), Vec3(0.0023f, 0.0006f, 0.0001f)),
        StationBlock(Vec3(side * 0.0036f, STATION_MODULE_Y, -0.0478f), Vec3(0.0022f, 0.0001f, 0.0006f)),
    )
}

private val SHOULDER =
    Vec3(STATION_ARM_X, STATION_TRUSS_HALF_WIDTH + 0.0012f, STATION_TRUSS_HALF_WIDTH * STATION_ARM_Z_SHARE)
private val ELBOW = Vec3(0.0143f, 0.0085f, 0.0062f)
private val WRIST = Vec3(0.0173f, 0.0034f, 0.0128f)
private val SMALL_ARM_ROOT = Vec3(-0.0140f, STATION_MODULE_Y + STATION_MODULE_RADIUS, 0.0090f)
private val SMALL_ARM_ELBOW = Vec3(-0.0160f, STATION_MODULE_Y + STATION_MODULE_RADIUS + 0.0018f, 0.0075f)
private val SMALL_ARM_TIP = Vec3(-0.0180f, STATION_MODULE_Y + STATION_MODULE_RADIUS + 0.0006f, 0.0095f)

private val ARM_RUNS =
    listOf(
        StationRun(SHOULDER - Vec3(0f, 0.0004f, 0f), SHOULDER + Vec3(0f, 0.0004f, 0f), 0.0005f, sides = 10),
        StationRun(SHOULDER, ELBOW, 0.00028f, sides = 8),
        StationRun(ELBOW - Vec3(0.0004f, 0f, 0f), ELBOW + Vec3(0.0004f, 0f, 0f), 0.0005f, sides = 10),
        StationRun(ELBOW, WRIST, 0.00028f, sides = 8),
        StationRun(WRIST, WRIST - Vec3(0f, 0.0012f, 0f), 0.0004f, sides = 10),
        // Kibo's small arm, folded at the end of the lab.
        StationRun(SMALL_ARM_ROOT, SMALL_ARM_ELBOW, 0.00018f, sides = 6),
        StationRun(SMALL_ARM_ELBOW, SMALL_ARM_TIP, 0.00016f, sides = 6),
    )

private val DARK_BLOCKS =
    // Payload carriers on the truss.
    listOf(-0.027f, 0.027f).flatMap { x ->
        listOf(STATION_TRUSS_HALF_WIDTH + 0.0006f, -STATION_TRUSS_HALF_WIDTH - 0.0006f).map { y ->
            StationBlock(Vec3(x, y, 0f), Vec3(0.002f, 0.0006f, 0.0021f))
        }
    } +
        // Kibo's outdoor platform with its experiments.
        StationBlock(Vec3(-0.0178f, STATION_MODULE_Y, STATION_KIBO_Z), Vec3(0.0029f, 0.0006f, 0.0028f)) +
        listOf(-0.0166f to 0.0080f, -0.0186f to 0.0102f, -0.0192f to 0.0078f).map { (x, z) ->
            StationBlock(Vec3(x, STATION_MODULE_Y + 0.001f, z), Vec3(0.0006f, 0.0004f, 0.0005f))
        }

private val DARK_RUNS =
    listOf(
        // AMS-02 on top of the starboard side.
        StationRun(
            Vec3(0.0305f, STATION_TRUSS_HALF_WIDTH, 0f),
            Vec3(0.0305f, STATION_TRUSS_HALF_WIDTH + 0.0018f, 0f),
            0.0016f,
            sides = 12,
        ),
        // Dragon's heat shield and trunk behind the capsule.
        StationRun(
            Vec3(0f, STATION_MODULE_Y, 0.0185f),
            Vec3(0f, STATION_MODULE_Y, 0.0189f),
            0.0021f,
            sides = 18,
        ),
        StationRun(
            Vec3(0f, STATION_MODULE_Y, 0.0189f),
            Vec3(0f, STATION_MODULE_Y, 0.0218f),
            0.0020f,
            sides = 18,
        ),
    )

/** The Meshtastic mark from the app's logo artwork, a unit wide, centered, y up: the slash and the peak's two legs. */
private val LOGO_OUTLINE =
    listOf(
        listOf(-0.4401f to -0.2634f, -0.1085f to 0.223f, -0.1684f to 0.2638f, -0.5f to -0.2225f),
        listOf(
            0.1556f to 0.1526f,
            -0.1283f to -0.2638f,
            -0.1882f to -0.223f,
            0.1256f to 0.2372f,
            0.1555f to 0.253f,
        ),
        listOf(0.1555f to 0.253f, 0.1855f to 0.2373f, 0.5f to -0.2222f, 0.4402f to -0.2631f, 0.1556f to 0.1526f),
    )
