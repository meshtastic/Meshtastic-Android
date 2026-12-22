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

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.GltfModel
import androidx.xr.scenecore.GltfModelEntity
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.meshtastic.core.common.util.ioDispatcher
import org.meshtastic.feature.map.terrain.cinema.CinemaAnchors.Companion.SEATED_EYE_HEIGHT
import org.meshtastic.feature.map.terrain.cinema.CinemaEarthSide
import org.meshtastic.feature.map.terrain.cinema.CinemaGlobe
import org.meshtastic.feature.map.terrain.cinema.CinemaOrbit
import org.meshtastic.feature.map.terrain.cinema.CinemaOrbitSettings
import org.meshtastic.feature.map.terrain.spatial.SpatialUnits.NANOS_PER_SECOND
import org.meshtastic.feature.map.terrain.spatial.SpatialUnits.XYZ
import org.meshtastic.feature.xr.scene.loadGltfOrNull
import org.meshtastic.feature.xr.scene.releaseEntity
import org.meshtastic.feature.xr.scene.toQuaternion
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.sqrt

/**
 * Earth outside the space station's cupola, to scale: the ground lit by the room's light, city lights glowing on the
 * night side, clouds drifting a little faster than the ground turns, and the air's glow at the edge. It turns at
 * [settings]' speed and holds still under Reduce Motion. The textures are the `space_cupola_earth_*.png` files
 * 3d-assets builds, in [dir]; without the ground nothing shows.
 */
@Composable
internal fun CinemaEarth(session: Session, dir: File, settings: CinemaOrbitSettings) {
    val current by rememberUpdatedState(settings)
    LaunchedEffect(session, dir, settings.side) {
        val side = settings.side
        val parts = withContext(ioDispatcher) { earthParts(dir, side) }
        if (parts == null) {
            roomLog.w { "No space_cupola_earth_$GROUND.png in the cinema rooms, so no Earth turns outside the cupola" }
            return@LaunchedEffect
        }
        roomLog.i { "Earth outside the cupola: $side side, scale $EARTH_SCALE" }
        val center =
            CinemaOrbit.earthDirection.let { Vector3(it.x, it.y, it.z) } * (CinemaOrbit.GLOBE_DISTANCE * EARTH_SCALE) +
                Vector3(0f, SEATED_EYE_HEIGHT, 0f)
        val loaded = ArrayList<Pair<GltfModelEntity, GltfModel>>()
        try {
            val ground = place(session, parts.ground, "earth", center, loaded) ?: return@LaunchedEffect
            val clouds = parts.clouds?.let { place(session, it, "clouds", center, loaded) }
            parts.air?.let { place(session, it, "air", center, loaded) }
            var angle = 0.0
            var last = withFrameNanos { it }
            while (currentCoroutineContext().isActive) {
                val now = withFrameNanos { it }
                angle = CinemaOrbit.advance(angle, (now - last) / NANOS_PER_SECOND, current)
                last = now
                ground.setPose(Pose(center, CinemaOrbit.groundOrientation(angle).toQuaternion()))
                clouds?.setPose(Pose(center, CinemaOrbit.cloudOrientation(angle).toQuaternion()))
            }
        } finally {
            loaded.forEach { (entity, model) ->
                releaseEntity(entity)
                model.close()
            }
        }
    }
}

private suspend fun place(
    session: Session,
    glb: ByteArray,
    name: String,
    center: Vector3,
    loaded: MutableList<Pair<GltfModelEntity, GltfModel>>,
): GltfModelEntity? {
    val model = loadGltfOrNull(session, glb, name) ?: return null
    val start = if (name == "air") Quaternion.Identity else CinemaOrbit.groundOrientation(0.0).toQuaternion()
    val entity = GltfModelEntity.create(session, model, Pose(center, start), roomFrame(session))
    entity.setScale(EARTH_SCALE)
    loaded += entity to model
    return entity
}

/**
 * How much smaller than to scale Earth is drawn so all of its visible side, out to the air's edge, stays inside
 * [domeRadius]: the room's sky dome is opaque and would hide anything past it. Shrunk about the seat, it covers the
 * same part of the view.
 */
internal fun earthScale(domeRadius: Float): Float {
    val air = CinemaOrbit.airRadius / CinemaOrbit.GLOBE_DISTANCE
    return DOME_FILL * domeRadius / (CinemaOrbit.GLOBE_DISTANCE * sqrt(1f - air * air))
}

private class EarthParts(val ground: ByteArray, val clouds: ByteArray?, val air: ByteArray?)

private fun earthParts(dir: File, side: CinemaEarthSide): EarthParts? {
    val ground = CinemaRoomFiles.earth(dir, GROUND).takeIf { it.isFile }?.readBytes() ?: return null
    val lights = CinemaRoomFiles.earth(dir, LIGHTS).takeIf { side == CinemaEarthSide.NIGHT && it.isFile }?.readBytes()
    val cover = CinemaRoomFiles.earth(dir, CLOUDS).takeIf { it.isFile }?.readBytes()
    val globe = sphereMesh(CinemaOrbit.globeRadius)
    val groundGlb =
        roomGlb(globe, RoomMaterial(base = GlbImage(ground, PNG), emissive = lights?.let { GlbImage(it, PNG) }))
    val cloudsGlb =
        cover?.let(::cloudImage)?.let {
            roomGlb(sphereMesh(CinemaOrbit.cloudRadius), RoomMaterial(base = GlbImage(it, PNG), blend = true))
        }
    val glow = CinemaGlobe.airGlow(side)
    val airGlb =
        roomGlb(
            sphereMesh(CinemaOrbit.airRadius),
            RoomMaterial(base = GlbImage(rgbaPng(glow, AIR_WIDTH), PNG), unlit = true, blend = true),
        )
    return EarthParts(groundGlb, cloudsGlb, airGlb)
}

private fun sphereMesh(radius: Float): TerrainMeshData {
    val globe = CinemaGlobe.sphere(radius)
    val white = FloatArray(globe.positions.size / XYZ * RGBA) { 1f }
    // glTF's v runs down from the image top; the shared helper's runs up from the south.
    val flipped =
        FloatArray(globe.coordinates.size) { if (it % 2 == 1) 1f - globe.coordinates[it] else globe.coordinates[it] }
    return TerrainMeshData(globe.positions, globe.normals, white, globe.indices, flipped)
}

/** The gray cloud cover as near-white clouds whose opacity is the cover, for alpha blending. */
private fun cloudImage(cover: ByteArray): ByteArray? {
    val gray = BitmapFactory.decodeByteArray(cover, 0, cover.size) ?: return null
    val pixels = IntArray(gray.width * gray.height)
    gray.getPixels(pixels, 0, gray.width, 0, 0, gray.width, gray.height)
    for (i in pixels.indices) pixels[i] = Color.argb(Color.red(pixels[i]), CLOUD_WHITE, CLOUD_WHITE, CLOUD_WHITE)
    val clouds = Bitmap.createBitmap(pixels, gray.width, gray.height, Bitmap.Config.ARGB_8888)
    gray.recycle()
    return clouds.png()
}

/** RGBA rows [width] wide as a PNG. */
private fun rgbaPng(rgba: ByteArray, width: Int): ByteArray {
    val height = rgba.size / RGBA / width
    val pixels =
        IntArray(width * height) {
            val i = it * RGBA
            fun channel(offset: Int) = rgba[i + offset].toInt() and BYTE
            Color.argb(channel(XYZ), channel(0), channel(1), channel(2))
        }
    return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).png()
}

private fun Bitmap.png(): ByteArray {
    val out = ByteArrayOutputStream()
    compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, out)
    recycle()
    return out.toByteArray()
}

/** The sky dome's radius around the eye that scripts/xr-cinema-bake.py bakes into every room. */
internal const val ROOM_DOME_RADIUS = 150f
private const val DOME_FILL = 0.9f
private val EARTH_SCALE = earthScale(ROOM_DOME_RADIUS)
private const val GROUND = "ground"
private const val LIGHTS = "lights"
private const val CLOUDS = "clouds"
private const val PNG = "image/png"
private const val RGBA = 4
private const val BYTE = 0xFF
private const val CLOUD_WHITE = 245
private const val AIR_WIDTH = 1024
private const val PNG_QUALITY = 100
