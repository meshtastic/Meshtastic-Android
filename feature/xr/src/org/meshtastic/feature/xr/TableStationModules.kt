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
import org.meshtastic.feature.map.terrain.spatial.minus
import org.meshtastic.feature.map.terrain.spatial.normalized
import org.meshtastic.feature.map.terrain.spatial.plus
import org.meshtastic.feature.map.terrain.spatial.times

/** The pressurized modules and the docked ships. */
internal fun MeshAccumulator.stationModules() {
    for (hull in HULLS) stationHull(hull)
    for (run in PLAIN_RUNS) stationTube(run, MODULE)
    for ((center, radius) in BALLS) stationBall(center, radius, MODULE)
    // The cupola under Tranquility, its seven sides tapering down to the round window.
    val bottom = Vec3(STATION_CUPOLA_X, STATION_CUPOLA_BOTTOM, STATION_UNITY_Z)
    val top = Vec3(STATION_CUPOLA_X, STATION_MODULE_Y - STATION_MODULE_RADIUS + CUPOLA_SINK, STATION_UNITY_Z)
    stationTube(StationRun(bottom, top, CUPOLA_BOTTOM_RADIUS, CUPOLA_TOP_RADIUS, STATION_CUPOLA_SIDES), MODULE)
}

/** A module, with the berthing rings at each end, a little proud of the hull. */
private fun MeshAccumulator.stationHull(hull: StationRun) {
    stationTube(hull, MODULE)
    val depth = (hull.to - hull.from).normalized() * RING_DEPTH
    val radius = hull.radius * RING_SCALE
    stationTube(StationRun(hull.from, hull.from + depth, radius), MODULE)
    stationTube(StationRun(hull.to - depth, hull.to, radius), MODULE)
}

internal const val STATION_KIBO_Z = 0.009f
internal const val STATION_UNITY_Z = -0.0082f
internal const val STATION_CUPOLA_X = -0.0062f
internal const val STATION_CUPOLA_SIDES = 7
internal const val STATION_CUPOLA_BOTTOM = STATION_MODULE_Y - STATION_MODULE_RADIUS - 0.0017f

private const val Y = STATION_MODULE_Y
private const val R = STATION_MODULE_RADIUS
private const val ZVEZDA_NODE_Z = -0.0276f
private const val RING_DEPTH = 0.0003f
private const val RING_SCALE = 1.06f
private const val CUPOLA_SINK = 0.0003f
private const val CUPOLA_BOTTOM_RADIUS = 0.0012f
private const val CUPOLA_TOP_RADIUS = 0.0017f
private const val NAUKA_TOP = Y - 0.0014f
private const val NAUKA_BOTTOM = NAUKA_TOP - 0.0125f
private const val RASSVET_TOP = Y - 0.00225f

private val MODULE = StationPaint(Rgb(0.9f, 0.9f, 0.87f))

/** A point on the modules' own axis, [z] along it. */
private fun axial(z: Float) = Vec3(0f, Y, z)

/** The modules that have berthing rings. */
private val HULLS =
    listOf(
        // Destiny
        StationRun(axial(-0.0047f), axial(0.0047f), R),
        // Harmony
        StationRun(axial(0.0051f), axial(0.0128f), R),
        // Columbus
        StationRun(Vec3(0.0024f, Y, STATION_KIBO_Z), Vec3(0.0098f, Y, STATION_KIBO_Z), R * 0.98f),
        // Kibo
        StationRun(Vec3(-0.0024f, Y, STATION_KIBO_Z), Vec3(-0.0146f, Y, STATION_KIBO_Z), R),
        // Kibo's storage
        StationRun(Vec3(-0.0075f, Y + R, STATION_KIBO_Z), Vec3(-0.0075f, Y + R + 0.0045f, STATION_KIBO_Z), R * 0.9f),
        // Unity
        StationRun(axial(STATION_UNITY_Z + 0.0031f), axial(STATION_UNITY_Z - 0.0031f), R),
        // Quest
        StationRun(Vec3(0.0024f, Y, STATION_UNITY_Z), Vec3(0.0058f, Y, STATION_UNITY_Z), R * 0.9f),
        // Tranquility
        StationRun(Vec3(-0.0024f, Y, STATION_UNITY_Z), Vec3(-0.0096f, Y, STATION_UNITY_Z), R),
        // The storage module
        StationRun(
            Vec3(STATION_CUPOLA_X, Y, STATION_UNITY_Z + R),
            Vec3(STATION_CUPOLA_X, Y, STATION_UNITY_Z + R + 0.0062f),
            R * 0.98f,
        ),
        // Zarya, tapering aft (its cone is below), with Rassvet under it.
        StationRun(axial(-0.0130f), axial(-0.0230f), 0.00225f),
        StationRun(Vec3(0f, RASSVET_TOP, -0.0180f), Vec3(0f, RASSVET_TOP - 0.0066f, -0.0180f), 0.0013f),
        // Nauka down from Zvezda's node.
        StationRun(Vec3(0f, NAUKA_TOP, ZVEZDA_NODE_Z), Vec3(0f, NAUKA_BOTTOM, ZVEZDA_NODE_Z), 0.0021f),
    )

private val PLAIN_RUNS =
    listOf(
        // Columbus's end cone.
        StationRun(
            Vec3(0.0098f, Y, STATION_KIBO_Z),
            Vec3(0.0105f, Y, STATION_KIBO_Z),
            R * 0.98f,
            R * 0.55f,
        ),
        // Quest's airlock end.
        StationRun(Vec3(0.0058f, Y, STATION_UNITY_Z), Vec3(0.0084f, Y, STATION_UNITY_Z), R * 0.65f),
        // BEAM
        StationRun(Vec3(-0.0072f, Y, STATION_UNITY_Z - R), Vec3(-0.0072f, Y, STATION_UNITY_Z - R - 0.002f), 0.0015f),
        // The adapters fore and aft, and the Crew Dragon docked at the front.
        StationRun(axial(0.0128f), axial(0.0150f), 0.0013f, 0.0009f),
        StationRun(axial(0.0150f), axial(0.0185f), 0.0009f, 0.0021f, sides = 18),
        StationRun(axial(-0.0112f), axial(-0.0130f), 0.0014f),
        // Zarya's aft cone.
        StationRun(axial(-0.0230f), axial(-0.0262f), 0.00225f, 0.0014f),
        // Zvezda: the narrow and wide halves and the cone aft of its forward node.
        StationRun(axial(-0.0289f), axial(-0.0340f), 0.0016f),
        StationRun(axial(-0.0340f), axial(-0.0344f), 0.0016f, 0.0023f),
        StationRun(axial(-0.0344f), axial(-0.0398f), 0.0023f),
        StationRun(axial(-0.0398f), axial(-0.0418f), 0.0023f, 0.0010f),
        // Poisk up from the node, with a Soyuz on it: orbital module, descent module (a ball), service module.
        StationRun(Vec3(0f, Y + 0.0014f, ZVEZDA_NODE_Z), Vec3(0f, 0.0001f, ZVEZDA_NODE_Z), 0.0013f),
        StationRun(Vec3(0f, 0.0025f, ZVEZDA_NODE_Z), Vec3(0f, 0.0045f, ZVEZDA_NODE_Z), 0.0008f, 0.0012f),
        StationRun(Vec3(0f, 0.0045f, ZVEZDA_NODE_Z), Vec3(0f, 0.0074f, ZVEZDA_NODE_Z), 0.0012f),
        // The Progress at the back: cargo, tanks, service module.
        StationRun(axial(-0.0418f), axial(-0.0450f), 0.0012f),
        StationRun(axial(-0.0450f), axial(-0.0462f), 0.0010f),
        StationRun(axial(-0.0462f), axial(-0.0490f), 0.0013f),
    )

/** Zvezda's forward node, the Soyuz's descent module and Prichal at Nauka's end. */
private val BALLS =
    listOf(
        axial(ZVEZDA_NODE_Z) to 0.0015f,
        Vec3(0f, 0.0014f, ZVEZDA_NODE_Z) to 0.0012f,
        Vec3(0f, NAUKA_BOTTOM - 0.0011f, ZVEZDA_NODE_Z) to 0.0011f,
    )
