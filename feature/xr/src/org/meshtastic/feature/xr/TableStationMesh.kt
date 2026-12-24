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

/**
 * The space station that floats over the table's mesh, laid out like the real one at about its real proportions: the
 * integrated truss with its rotary joints and payload carriers, Canadarm2 on its mobile base, eight solar wings in cell
 * panels with the newer roll-out arrays over six of them, the big radiators hanging down and aft inboard and the
 * smaller ones by the wings, and the modules from a docked Crew Dragon at the front, through Harmony with Columbus and
 * Kibo, Destiny under the truss, Unity with Quest and Tranquility, the cupola under it, to Zarya, Zvezda with its blue
 * wings, Poisk with a Soyuz, Nauka, and a Progress at the back.
 *
 * It is one mesh centered on the truss's middle: the truss along x, forward along +z, the cupola down, in room meters,
 * about 12 cm across the truss.
 */
internal fun stationMeshData(): TerrainMeshData {
    val acc = MeshAccumulator()
    acc.stationTruss()
    acc.stationWingMasts()
    acc.stationSolarWings()
    acc.stationRolloutWings()
    acc.stationRadiators()
    acc.stationModules()
    acc.stationWindows()
    acc.stationArms()
    acc.stationCarriers()
    acc.stationLogo()
    return acc.build()
}

/** The beam, the center segment, the rotary joints, the logo's plate and the arm's base. */
private fun MeshAccumulator.stationTruss() {
    val tw = STATION_TRUSS_HALF_WIDTH
    stationBeam()
    // The center segment over Destiny, and its struts down to the lab.
    stationBlock(StationBlock(Vec3(0f, 0f, 0f), Vec3(CENTER_HALF_LENGTH, tw * CENTER_SCALE, tw * CENTER_SCALE)), TRUSS)
    for (side in STATION_SIDES) {
        val x = side * LAB_STRUT_X
        val foot = STATION_MODULE_Y + STATION_MODULE_RADIUS * LAB_STRUT_REACH
        stationStrut(Vec3(x, -tw, 0f), Vec3(x, foot, 0f), LAB_STRUT_WIDTH, TRUSS)
    }
    // The rotary joints, turning the outboard truss and its wings.
    for (side in STATION_SIDES) {
        val from = Vec3(side * (JOINT_STATION - JOINT_HALF_LENGTH), 0f, 0f)
        val to = Vec3(side * (JOINT_STATION + JOINT_HALF_LENGTH), 0f, 0f)
        stationTube(StationRun(from, to, tw * JOINT_SCALE, sides = JOINT_SIDES), TRUSS)
    }
    // The plate over the middle the Meshtastic mark stands on.
    val plateCenter = Vec3(0f, tw * CENTER_SCALE + PLATE_HALF_THICKNESS, 0f)
    val plateHalf = Vec3(STATION_LOGO_WIDTH * PLATE_HALF_X, PLATE_HALF_THICKNESS, STATION_LOGO_WIDTH * PLATE_HALF_Z)
    stationBlock(StationBlock(plateCenter, plateHalf), TRUSS)
    // Canadarm2's mobile base on the truss's front face.
    val base = Vec3(STATION_ARM_X, tw + BASE_HALF_HEIGHT, tw * STATION_ARM_Z_SHARE)
    stationBlock(StationBlock(base, Vec3(BASE_HALF_SIZE, BASE_HALF_HEIGHT, BASE_HALF_SIZE)), TRUSS)
}

/** The beam, open framework: four longerons with a lattice along three faces. */
private fun MeshAccumulator.stationBeam() {
    val tw = STATION_TRUSS_HALF_WIDTH
    val half = STATION_TRUSS_LENGTH / 2
    stationBlock(StationBlock(Vec3(0f, 0f, 0f), Vec3(half, tw * BEAM_SCALE, tw * BEAM_SCALE)), TRUSS)
    for (py in listOf(tw, -tw)) {
        for (pz in listOf(tw, -tw)) {
            stationStrut(Vec3(-half, py, pz), Vec3(half, py, pz), LONGERON_WIDTH, TRUSS)
        }
    }
    for (bay in 0 until BAYS) {
        val x0 = -half + STATION_TRUSS_LENGTH * bay / BAYS
        val x1 = -half + STATION_TRUSS_LENGTH * (bay + 1) / BAYS
        stationStrut(Vec3(x0, tw, tw), Vec3(x1, -tw, tw), LATTICE_WIDTH, TRUSS)
        stationStrut(Vec3(x0, tw, -tw), Vec3(x1, -tw, -tw), LATTICE_WIDTH, TRUSS)
        stationStrut(Vec3(x0, tw, tw), Vec3(x1, tw, -tw), LATTICE_WIDTH, TRUSS)
    }
}

/** Each wing's mast out along z, the box at its root, and the blanket boxes at its ends. */
private fun MeshAccumulator.stationWingMasts() {
    val tw = STATION_TRUSS_HALF_WIDTH
    for (wx in STATION_WINGS) {
        val root = Vec3(ROOT_HALF_LENGTH, tw * ROOT_SCALE, tw * ROOT_SCALE)
        stationBlock(StationBlock(Vec3(wx, 0f, 0f), root), TRUSS)
        for (sign in STATION_SIDES) {
            val tip = STATION_WING_GAP + STATION_WING_LENGTH
            stationStrut(Vec3(wx, 0f, sign * tw), Vec3(wx, 0f, sign * tip), MAST_WIDTH, TRUSS)
            for (end in listOf(STATION_WING_GAP, tip)) {
                val half = Vec3(STATION_WING_WIDTH / 2, END_HALF_HEIGHT, END_HALF_DEPTH)
                stationBlock(StationBlock(Vec3(wx, 0f, sign * end), half), TRUSS)
            }
        }
    }
}

/** The truss, along x. */
internal const val STATION_TRUSS_LENGTH = 0.12f
internal const val STATION_TRUSS_HALF_WIDTH = 0.0034f / 2

/** The solar wings: each this wide along the truss and this long out from it. */
internal const val STATION_WING_WIDTH = 0.0105f
internal const val STATION_WING_LENGTH = 0.034f
internal const val STATION_WING_GAP = 0.003f

/** The modules hang this far under the truss's middle. */
internal const val STATION_MODULE_Y = -0.0055f

/** The US modules' radius; the others are sized from it. */
internal const val STATION_MODULE_RADIUS = 0.0023f

/** How wide the Meshtastic mark is on the plate over the truss's middle. */
internal const val STATION_LOGO_WIDTH = 0.014f

/** Where Canadarm2's base stands, along the truss and toward its front face. */
internal const val STATION_ARM_X = 0.0108f
internal const val STATION_ARM_Z_SHARE = 0.4f

/** The top of the center segment, as a share of the truss's half width. */
internal const val STATION_CENTER_TOP_SCALE = 1.15f

private const val CENTER_SCALE = STATION_CENTER_TOP_SCALE
private const val CENTER_HALF_LENGTH = 0.0055f
private const val BEAM_SCALE = 0.55f
private const val LONGERON_WIDTH = 0.0004f
private const val LATTICE_WIDTH = 0.00025f
private const val BAYS = 24
private const val LAB_STRUT_X = 0.0014f
private const val LAB_STRUT_REACH = 0.9f
private const val LAB_STRUT_WIDTH = 0.0005f

/** The rotary joints that turn the outboard truss and its wings. */
private const val JOINT_STATION = 0.034f
private const val JOINT_HALF_LENGTH = 0.0018f
private const val JOINT_SCALE = 1.45f
private const val JOINT_SIDES = 16
private const val PLATE_HALF_THICKNESS = 0.00015f
private const val PLATE_HALF_X = 0.55f
private const val PLATE_HALF_Z = 0.31f
private const val BASE_HALF_SIZE = 0.0022f
private const val BASE_HALF_HEIGHT = 0.0004f
private const val ROOT_HALF_LENGTH = 0.002f
private const val ROOT_SCALE = 1.4f
private const val MAST_WIDTH = 0.0005f
private const val END_HALF_HEIGHT = 0.0003f
private const val END_HALF_DEPTH = 0.0004f

/** The wings stand in pairs out along z from the truss at these points along it. */
internal val STATION_WINGS = listOf(-0.0535f, -0.0415f, 0.0415f, 0.0535f)
internal val STATION_SIDES = listOf(-1f, 1f)

/** The truss, the wings' masts and their boxes. */
private val TRUSS = StationPaint(Rgb(0.72f, 0.72f, 0.72f))
