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
package org.meshtastic.feature.xr.scene

import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import org.meshtastic.feature.map.terrain.spatial.Quat
import org.meshtastic.feature.map.terrain.spatial.Vec3

/** This rotation as SceneCore takes it. */
internal fun Quat.toQuaternion(): Quaternion = Quaternion(x, y, z, w)

/** A SceneCore rotation as the shared [Quat]. */
internal fun Quaternion.toQuat(): Quat = Quat(x, y, z, w)

/** This point as SceneCore takes it. */
internal fun Vec3.toVector3(): Vector3 = Vector3(x, y, z)

/** A SceneCore point as the shared [Vec3]. */
internal fun Vector3.toVec3(): Vec3 = Vec3(x, y, z)

/** A SceneCore pose at [position] turned by [rotation]. */
internal fun scenePose(position: Vec3, rotation: Quat = Quat.IDENTITY): Pose =
    Pose(position.toVector3(), rotation.toQuaternion())
