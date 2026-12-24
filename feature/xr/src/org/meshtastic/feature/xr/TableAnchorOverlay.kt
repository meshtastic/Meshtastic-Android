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

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.xr.compose.platform.LocalSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.di.graphAccessor
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_audit_desk_refused
import org.meshtastic.core.resources.xr_table_anchor_desk
import org.meshtastic.feature.xr.di.FeatureXrAccessors

/** A chip that puts the table on the nearest real desk or lets it go, and brings it back to its desk each session. */
internal object TableAnchorOverlay : TableOverlay {
    @Composable
    override fun parts(): TableOverlayParts {
        val grant = rememberSceneUnderstandingGrant()
        val desk = remember { DeskState() }
        val scope = rememberCoroutineScope()
        return TableOverlayParts(
            chip = {
                if (deskChipShown(desk.started, desk.anchored, desk.canSnap, !grant.granted && !desk.tried)) {
                    ToggleChip(stringResource(Res.string.xr_table_anchor_desk), desk.anchored) {
                        desk.press(scope)
                    }
                } else if (desk.started && desk.tried && !grant.granted) {
                    Text(
                        stringResource(Res.string.xr_audit_desk_refused),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            },
            entities = { stage, _ -> if (stage != null) DeskBinding(stage, desk, grant, scope) },
        )
    }
}

/** What the chip and the binding share: the table's [DeskAnchor] while the stage is up, and what it last said. */
@Stable
private class DeskState {
    var anchor: DeskAnchor? = null
    var started by mutableStateOf(false)
    var anchored by mutableStateOf(false)
    var canSnap by mutableStateOf(false)
    var tried by mutableStateOf(false)

    /** A release of the bar while the anchor was still starting, dropped once it has. */
    var pendingDrop = false
    private var busy = false

    fun refresh() {
        anchored = anchor?.isAnchored == true
        canSnap = anchor?.canSnap == true
    }

    fun press(scope: CoroutineScope) {
        val desk = anchor?.takeUnless { busy } ?: return
        if (desk.isAnchored) {
            desk.letGo()
            refresh()
        } else {
            launchDrop(scope) { desk.drop(nearest = true) }
        }
    }

    fun drop(scope: CoroutineScope) {
        val desk = anchor ?: return
        launchDrop(scope) { desk.drop() }
    }

    private fun launchDrop(scope: CoroutineScope, drop: suspend () -> Unit) {
        busy = true
        tried = true
        scope.launch {
            try {
                drop()
            } finally {
                busy = false
                refresh()
            }
        }
    }
}

@Composable
private fun DeskBinding(stage: TableStage, desk: DeskState, grant: SceneUnderstandingGrant, scope: CoroutineScope) {
    val session = LocalSession.current ?: return
    val prefs = remember { graphAccessor<FeatureXrAccessors>().spatialAnchorPrefs }
    DisposableEffect(stage, session) {
        val anchor = DeskAnchor(session, stage.root, prefs, grant)
        desk.anchor = anchor
        val start = scope.launch {
            anchor.start()
            desk.started = true
            desk.refresh()
            if (desk.pendingDrop && !anchor.held) desk.drop(scope)
            desk.pendingDrop = false
        }
        stage.grab.onDown = {
            anchor.held = true
            desk.pendingDrop = false
            anchor.lift()
            desk.refresh()
        }
        stage.grab.onUp = {
            anchor.held = false
            if (desk.started) desk.drop(scope) else desk.pendingDrop = true
        }
        onDispose {
            start.cancel()
            stage.grab.onDown = null
            stage.grab.onUp = null
            // A live root goes back under the panel first: disposing its anchor space would take the root with it.
            if (!stage.isGone && !stage.root.isDisposed) anchor.lift()
            anchor.dispose()
            desk.anchor = null
            desk.started = false
            desk.pendingDrop = false
            desk.refresh()
        }
    }
}
