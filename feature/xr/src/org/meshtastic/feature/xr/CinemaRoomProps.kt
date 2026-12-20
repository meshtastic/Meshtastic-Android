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

import android.animation.ValueAnimator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.scenecore.ExperimentalGltfAnimationApi
import androidx.xr.scenecore.GltfModel
import androidx.xr.scenecore.GltfModelEntity
import androidx.xr.scenecore.scene
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import java.io.File
import org.meshtastic.core.common.util.ioDispatcher

/** The `<room>_props.glb` beside [room]'s geometry, or null when the room has none. */
internal fun roomProps(room: CinemaRoom): File? =
    File(room.geometry.parentFile, "${room.name}$PROPS_SUFFIX").takeIf { it.isFile }

/** Shows [room]'s animated props at the environment origin, looping unless the system removes animations. */
@OptIn(ExperimentalGltfAnimationApi::class)
@Composable
internal fun CinemaRoomProps(session: Session, room: CinemaRoom?) {
    LaunchedEffect(session, room) {
        val file = room?.let(::roomProps) ?: return@LaunchedEffect
        val model = loadProps(session, room.name, file) ?: return@LaunchedEffect
        var entity: GltfModelEntity? = null
        try {
            entity = GltfModelEntity.create(session, model, Pose.Identity, session.scene.activitySpace)
            if (ValueAnimator.areAnimatorsEnabled()) {
                entity.getAnimations().forEach {
                    it.loop = true
                    it.start()
                }
            }
            awaitCancellation()
        } finally {
            entity?.dispose()
            model.close()
        }
    }
}

private suspend fun loadProps(session: Session, name: String, file: File): GltfModel? = runCatching {
    GltfModel.create(session, withContext(ioDispatcher) { file.readBytes() }, file.name)
}
    .onFailure { e ->
        if (e is CancellationException) throw e
        Logger.w(e) { "Cinema room $name props failed to load" }
    }
    .getOrNull()

private const val PROPS_SUFFIX = "_props.glb"
