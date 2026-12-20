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

import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.xr.compose.platform.LocalSession
import androidx.xr.compose.platform.LocalSpatialCapabilities
import androidx.xr.scenecore.SpatialEnvironment
import androidx.xr.scenecore.scene
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_audit_passthrough
import org.meshtastic.core.resources.xr_audit_passthrough_dim
import org.meshtastic.core.resources.xr_audit_passthrough_off
import org.meshtastic.core.resources.xr_audit_passthrough_system
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Visibility
import org.meshtastic.feature.xr.di.rememberXrAccessors

/**
 * Steps passthrough from the system's choice to dimmed to hidden and back, for the orbiter. Draws nothing where the
 * system does not let the app control passthrough, and hands control back to the system when it leaves. While
 * [showcaseOpen] the Showcase owns passthrough and the button's step waits until it closes.
 */
@Composable
internal fun PassthroughButton(showcaseOpen: Boolean) {
    val session = LocalSession.current ?: return
    if (!LocalSpatialCapabilities.current.isPassthroughControlEnabled) return
    val passthrough = rememberXrAccessors().passthroughStep.step
    val step by passthrough.collectAsStateWithLifecycle()
    LaunchedEffect(session, step, showcaseOpen) {
        if (showcaseOpen) return@LaunchedEffect
        session.scene.spatialEnvironment.preferredPassthroughOpacity = passthroughOpacity(step)
    }
    DisposableEffect(session) {
        onDispose {
            session.scene.spatialEnvironment.preferredPassthroughOpacity =
                SpatialEnvironment.NO_PASSTHROUGH_OPACITY_PREFERENCE
        }
    }
    val state =
        stringResource(
            when (step) {
                PASSTHROUGH_DIM -> Res.string.xr_audit_passthrough_dim
                PASSTHROUGH_OFF -> Res.string.xr_audit_passthrough_off
                else -> Res.string.xr_audit_passthrough_system
            },
        )
    FilledTonalIconButton(
        onClick = { passthrough.value = nextPassthroughStep(step) },
        modifier = Modifier.size(XrTargetSize).semantics { stateDescription = state },
    ) {
        Icon(MeshtasticIcons.Visibility, contentDescription = stringResource(Res.string.xr_audit_passthrough))
    }
}

/** The orbiter button's passthrough step, the one owner: the Showcase dims over it and hands it back on closing. */
@SingleIn(AppScope::class)
@Inject
class PassthroughStep {
    val step = MutableStateFlow(0)
}

/** The step after [step], wrapping from hidden back to the system's own choice. */
internal fun nextPassthroughStep(step: Int): Int = (step + 1) % PASSTHROUGH_STEPS

/** The opacity the app asks for at [step]; the first step leaves it to the system. */
internal fun passthroughOpacity(step: Int): Float = when (step) {
    PASSTHROUGH_DIM -> DIM_OPACITY
    PASSTHROUGH_OFF -> 0f
    else -> SpatialEnvironment.NO_PASSTHROUGH_OPACITY_PREFERENCE
}

private const val PASSTHROUGH_DIM = 1
private const val PASSTHROUGH_OFF = 2
private const val PASSTHROUGH_STEPS = 3
private const val DIM_OPACITY = 0.3f
