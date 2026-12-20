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

import android.content.Context
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.xr.runtime.Session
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
import org.meshtastic.feature.xr.scene.loadGltfOrNull
import org.meshtastic.feature.xr.scene.mainExecutor
import java.io.File
import java.util.function.Consumer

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
 * Shows [room] as the environment while [fullSpace], lit by its own IBL; null, or Home Space, where app environments do
 * not apply, restores the system's. [onApply] is told the room once its geometry and lighting are up, or null.
 */
@Composable
internal fun CinemaEnvironment(
    session: Session,
    room: CinemaRoom?,
    fullSpace: Boolean,
    onApply: (CinemaRoom?) -> Unit = {},
) {
    val applied by rememberUpdatedState(onApply)
    // The environment holds its geometry natively and a model closed under it can abort the process, so a room
    // stays loaded for the session once shown.
    val loaded = remember(session) { mutableMapOf<CinemaRoom, SpatialEnvironmentPreference>() }
    // Setting the preference does not activate it, so the room is reported only while the system shows it.
    val chosen = remember(session) { mutableStateOf<CinemaRoom?>(null) }
    LaunchedEffect(session, room, fullSpace) {
        val environment = session.scene.spatialEnvironment
        val shown = room?.takeIf { fullSpace }
        val preference = shown?.let { loaded[it] ?: loadRoom(session, it)?.also { made -> loaded[it] = made } }
        environment.preferredSpatialEnvironment = preference
        chosen.value = shown?.takeIf { preference != null }
        applied(chosen.value?.takeIf { environment.isPreferredSpatialEnvironmentActive })
    }
    DisposableEffect(session) {
        val environment = session.scene.spatialEnvironment
        val listener = Consumer<Boolean> { active -> applied(chosen.value?.takeIf { active }) }
        environment.addSpatialEnvironmentChangedListener(mainExecutor, listener)
        onDispose {
            environment.removeSpatialEnvironmentChangedListener(listener)
            environment.preferredSpatialEnvironment = null
        }
    }
}

private suspend fun loadRoom(session: Session, room: CinemaRoom): SpatialEnvironmentPreference? {
    val geometry =
        load(room.name) { room.geometry.bytes() }?.let { loadGltfOrNull(session, it, room.geometry.name) }
            ?: return null
    val lighting =
        try {
            load(room.name) {
                ImageBasedLightingAsset.createFromZip(session, room.lighting.bytes(), room.lighting.name)
            }
        } catch (e: CancellationException) {
            geometry.close()
            throw e
        }
    if (lighting == null) geometry.close()
    return lighting?.let { SpatialEnvironmentPreference(it, geometry) }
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

/** A cinema room: its near-field glb and the cmgen IBL zip made from its seat. */
internal data class CinemaRoom(val name: String, val geometry: File, val lighting: File)
