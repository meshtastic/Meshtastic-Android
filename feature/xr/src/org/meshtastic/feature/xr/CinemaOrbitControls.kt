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

import android.content.ContentResolver
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_room_orbit_night
import org.meshtastic.core.resources.xr_room_orbit_speed
import org.meshtastic.feature.map.terrain.cinema.CinemaEarthSide
import org.meshtastic.feature.map.terrain.cinema.CinemaOrbit
import org.meshtastic.feature.map.terrain.cinema.CinemaOrbitSettings
import org.meshtastic.feature.xr.di.rememberXrAccessors
import kotlin.math.roundToInt

/** The orbit settings for the space station: the panel's side and speed, still with the system's Reduce Motion. */
@Composable
internal fun rememberCinemaOrbitSettings(): CinemaOrbitSettings {
    val choice = rememberXrAccessors().cinemaOrbitChoice
    val side by choice.side.collectAsStateWithLifecycle()
    val speed by choice.speed.collectAsStateWithLifecycle()
    val reduceMotion = rememberReduceMotion()
    return remember(side, speed, reduceMotion) {
        CinemaOrbitSettings(side, CinemaOrbit.speed(speed), reduceMotion)
    }
}

/** Whether the system's Remove animations is on, which Android XR's Reduce Motion follows. */
@Composable
internal fun rememberReduceMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    var off by remember(resolver) { mutableStateOf(animationsOff(resolver)) }
    DisposableEffect(resolver) {
        val observer =
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    off = animationsOff(resolver)
                }
            }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            observer,
        )
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return off
}

private fun animationsOff(resolver: ContentResolver): Boolean =
    Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/** Night side on or off and the orbit's speed, for the orbiter while the space station is shown. */
@Composable
internal fun CinemaOrbitControls() {
    val choice = rememberXrAccessors().cinemaOrbitChoice
    val side by choice.side.collectAsStateWithLifecycle()
    val speed by choice.speed.collectAsStateWithLifecycle()
    val speedLabel = stringResource(Res.string.xr_room_orbit_speed)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = side == CinemaEarthSide.NIGHT,
            onClick = {
                choice.side.value = if (side == CinemaEarthSide.NIGHT) CinemaEarthSide.DAY else CinemaEarthSide.NIGHT
            },
            label = { Text(stringResource(Res.string.xr_room_orbit_night)) },
            modifier = Modifier.heightIn(min = XrTargetSize),
        )
        val state =
            rememberFollowingSliderState(
                value = speed.toFloat(),
                valueRange = 1f..CinemaOrbit.MAXIMUM_SPEED.toFloat(),
                steps = CinemaOrbit.MAXIMUM_SPEED - 2,
            )
        Slider(
            state = state,
            onValueChange = { choice.speed.value = CinemaOrbit.speed(it.roundToInt()) },
            modifier = Modifier.width(SLIDER_WIDTH).semantics { contentDescription = speedLabel },
        )
    }
}

private val SLIDER_WIDTH = 200.dp

/** The space station panel's orbit choices: which side of Earth is under the cupola, and how fast it turns. */
@SingleIn(AppScope::class)
@Inject
class CinemaOrbitChoice {
    val side = MutableStateFlow(CinemaEarthSide.DAY)
    val speed = MutableStateFlow(1)
}
