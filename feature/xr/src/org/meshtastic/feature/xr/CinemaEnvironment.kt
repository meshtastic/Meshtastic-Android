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
import android.content.Context
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.scenecore.ExperimentalGltfAnimationApi
import androidx.xr.scenecore.GltfModel
import androidx.xr.scenecore.GltfModelEntity
import androidx.xr.scenecore.ImageBasedLightingAsset
import androidx.xr.scenecore.SpatialEnvironment.SpatialEnvironmentPreference
import androidx.xr.scenecore.scene
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.ioDispatcher
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_cinema_next
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Weekend
import org.meshtastic.feature.xr.scene.holdGltfUntilCancelled
import org.meshtastic.feature.xr.scene.loadGltfOrNull
import java.io.File

/** Where the app keeps its cinema rooms. */
internal fun cinemaDir(context: Context): File = CinemaRoomFiles.dir(context)

/** The rooms in [dir], each a `<name>.glb` beside its `<name>_ibl.zip`, by name. */
internal fun cinemaRooms(dir: File): List<CinemaRoom> = CinemaRoomFiles.rooms(dir)

/** Steps to the next of [count] rooms on each tap; after the last, [NO_ROOM] returns to the system environment. */
@Composable
internal fun CinemaButton(count: Int, index: Int, onIndexChange: (Int) -> Unit) {
    FilledTonalIconButton(
        onClick = { onIndexChange(if (index + 1 < count) index + 1 else NO_ROOM) },
        modifier = Modifier.size(XrTargetSize),
    ) {
        Icon(MeshtasticIcons.Weekend, contentDescription = stringResource(Res.string.xr_cinema_next))
    }
}

/**
 * Shows [room] while [fullSpace]: its glb as a model in the room frame, and its IBL as the environment's sky and
 * lighting. Null, or Home Space, where app environments do not apply, restores the system's. [onApply] is told the room
 * once its model is up, and null when it goes.
 */
@Composable
internal fun CinemaEnvironment(
    session: Session,
    room: CinemaRoom?,
    fullSpace: Boolean,
    onApply: (CinemaRoom?) -> Unit = {},
) {
    val applied by rememberUpdatedState(onApply)
    // The environment holds its lighting natively and an asset closed under it can abort the process, so a room's
    // lighting stays loaded for the session once shown.
    val lit = remember(session) { mutableMapOf<CinemaRoom, SpatialEnvironmentPreference>() }
    LaunchedEffect(session, room, fullSpace) {
        val environment = session.scene.spatialEnvironment
        val shown = room?.takeIf { fullSpace }
        environment.preferredSpatialEnvironment = shown?.let {
            lit[it] ?: loadSky(session, it)?.also { made -> lit[it] = made }
        }
        val model = shown?.let { loadRoomModel(session, it) } ?: return@LaunchedEffect
        holdGltfUntilCancelled(model, onShown = { applied(if (it != null) shown else null) }) {
            GltfModelEntity.create(session, it, Pose.Identity, roomFrame(session)).also(::loopAnimations)
        }
    }
    DisposableEffect(session) {
        onDispose {
            session.scene.spatialEnvironment.preferredSpatialEnvironment = null
            releaseRoomFrame(session)
        }
    }
}

private suspend fun loadRoomModel(session: Session, room: CinemaRoom): GltfModel? =
    load(room.name) { room.geometry.bytes() }?.let { loadGltfOrNull(session, it, room.geometry.name) }

// Geometry stays null: where the system puts an environment's geometry is not defined, so the room is our own model.
private suspend fun loadSky(session: Session, room: CinemaRoom): SpatialEnvironmentPreference? = load(room.name) {
    ImageBasedLightingAsset.createFromZip(session, room.lighting.bytes(), room.lighting.name)
}
    ?.let { SpatialEnvironmentPreference(it, null) }

/** Loops [entity]'s glTF animations, as the room's fire and props flicker, unless the system removes animations. */
@OptIn(ExperimentalGltfAnimationApi::class)
internal fun loopAnimations(entity: GltfModelEntity) {
    if (!ValueAnimator.areAnimatorsEnabled()) return
    entity.getAnimations().forEach {
        it.loop = true
        it.start()
    }
}

// The Path overloads only take paths inside the APK's assets, so files go in as bytes.
private suspend fun File.bytes(): ByteArray = withContext(ioDispatcher) { readBytes() }

private suspend fun <T> load(name: String, create: suspend () -> T): T? = try {
    create()
} catch (e: CancellationException) {
    throw e
} catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
    Logger.w(e) { "Cinema room $name failed to load" }
    null
}

/** A cinema room: its glb in room coordinates and the cmgen IBL zip made from its seat. */
internal data class CinemaRoom(val name: String, val geometry: File, val lighting: File)
