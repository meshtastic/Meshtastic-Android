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

import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.xr.arcore.Anchor
import androidx.xr.arcore.AnchorCreateSuccess
import androidx.xr.arcore.AnchorInvalidUuidException
import androidx.xr.arcore.AnchorNotAuthorizedException
import androidx.xr.arcore.AnchorRuntimeFailureException
import androidx.xr.arcore.Plane
import androidx.xr.arcore.PlaneLabel
import androidx.xr.arcore.PlaneType
import androidx.xr.arcore.TrackingState
import androidx.xr.runtime.AnchorPersistenceMode
import androidx.xr.runtime.Config
import androidx.xr.runtime.PlaneTrackingMode
import androidx.xr.runtime.Session
import androidx.xr.runtime.SessionConfigureSuccess
import androidx.xr.runtime.manifest.SCENE_UNDERSTANDING_COARSE
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.AnchorSpace
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.Space
import androidx.xr.scenecore.scene
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.core.repository.SpatialAnchorPrefs
import org.meshtastic.core.repository.SpatialAnchorRecord
import java.util.UUID
import kotlin.time.Duration.Companion.seconds

/** Whether the app may see the room's surfaces. Asks once, on first composition; null until answered. */
@Composable
fun rememberSceneUnderstandingGrant(): Boolean? {
    val context = LocalContext.current
    var granted by remember {
        val held =
            ContextCompat.checkSelfPermission(context, SCENE_UNDERSTANDING_COARSE) == PackageManager.PERMISSION_GRANTED
        mutableStateOf(if (held) true else null)
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    @Suppress("UnnecessaryLaunchedEffect") // Permission requests run once per screen entry, never per recomposition.
    LaunchedEffect(Unit) {
        if (granted == null) request.launch(SCENE_UNDERSTANDING_COARSE)
    }
    return granted
}

/**
 * Puts the terrain table on a real table and brings it back there each session.
 *
 * SpatialTerrainMap makes one in `rememberTableStage` for the table's root once the root is in the scene, and calls
 * [start] with [rememberSceneUnderstandingGrant]'s answer once it is not null: on [DeskAnchorAction.RESTORE] the root
 * is already on its anchor. The root's bar drag calls [lift] on DOWN, before it reads the root's pose, and [drop] on
 * UP; while the table is anchored the root's parent is an [AnchorSpace], so the controls must read the root's pose in
 * the main panel's frame (`root.transformPoseTo(Pose.Identity, panel)`) rather than its parent-relative pose. The stage
 * calls [dispose] after it has destroyed the root. With the grant denied, or scene understanding unavailable, every
 * call leaves the table floating where the stage put it.
 *
 * SceneCore's `MovableComponent.createAnchorable` is not used: its system drag snaps only a `PanelEntity`,
 * `GltfModelEntity` or `MeshEntity` and throws for the table's group root, which the bar moves itself. [drop] applies
 * the same plane rule ([deskSpot]) with the same ARCore calls.
 */
class DeskAnchor(
    private val session: Session,
    private val table: Entity,
    private val prefs: SpatialAnchorPrefs,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    /** Whether a [drop] can put the table on a real table this session. */
    var canSnap: Boolean = false
        private set

    /** Whether the table is on a real table now. */
    val isAnchored: Boolean
        get() = space != null

    private var record: SpatialAnchorRecord? = null
    private var space: AnchorSpace? = null
    private var home: Entity? = null
    private var liftedFrom: SpatialAnchorRecord? = null

    /** Brings the table back to its stored anchor, or readies it to be placed or left floating. */
    suspend fun start(permissionGranted: Boolean): DeskAnchorAction {
        val stored = prefs.awaitTableAnchor()
        val first = DeskAnchorPolicy.start(stored, permissionGranted && configureForDesk(session), nowMillis())
        val load = first.record?.takeIf { first.action == DeskAnchorAction.LOAD }
        val step = if (load != null) restore(load) else first
        record = step.record
        if (step.record != stored) prefs.setTableAnchor(step.record)
        canSnap = step.action == DeskAnchorAction.RESTORE || step.action == DeskAnchorAction.PLACE
        return step.action
    }

    /** Takes the table off its real table, back under the entity it was made under and where it is now. */
    fun lift() {
        val made = space ?: return
        val parent = home ?: return
        val pose = table.transformPoseTo(Pose.Identity, parent)
        val scale = table.getScale(Space.REAL_WORLD)
        table.parent = parent
        table.setPose(pose)
        table.setScale(scale, Space.REAL_WORLD)
        space = null
        liftedFrom = record
        release(made)
    }

    /** Puts the table on the real table it was dropped on and persists it there; true when it landed on one. */
    suspend fun drop(): Boolean {
        val anchor = if (canSnap && space == null) anchorUnderTable() else null
        if (anchor != null) attach(anchor)
        val uuid = anchor?.let { persistAnchor(it) }
        // A drop off any table forgets only the anchor the table was lifted from, never one still waiting to load.
        val replaced = if (anchor != null) record else liftedFrom
        liftedFrom = null
        replaced?.let { unpersistAnchor(session, it.uuid) }
        if (anchor != null || replaced != null) {
            record = uuid?.let { SpatialAnchorRecord(it.toString(), nowMillis()) }
            prefs.setTableAnchor(record)
        }
        return anchor != null
    }

    /** Lets go of the anchor once the table is out of the scene; the persisted anchor stays for the next session. */
    fun dispose() {
        space?.let(::release)
        space = null
    }

    private suspend fun restore(stored: SpatialAnchorRecord): DeskAnchorStep {
        val loaded = awaitTracking(loadAnchor(session, stored.uuid))
        val step = DeskAnchorPolicy.loaded(stored, loaded.result, nowMillis())
        val anchor = loaded.anchor
        if (anchor != null && step.action == DeskAnchorAction.RESTORE) attach(anchor) else anchor?.detach()
        if (step.record == null) unpersistAnchor(session, stored.uuid)
        return step
    }

    private fun anchorUnderTable(): Anchor? {
        val tablePose = table.transformPoseTo(Pose.Identity, session.scene.perceptionSpace)
        return Plane.subscribe(session).value.firstNotNullOfOrNull { anchorOn(it, tablePose) }
    }

    private fun attach(anchor: Anchor) {
        val made = AnchorSpace.create(session, anchor)
        val scale = table.getScale(Space.REAL_WORLD)
        home = home ?: table.parent
        table.parent = made
        table.setPose(Pose.Identity)
        table.setScale(scale, Space.REAL_WORLD)
        space = made
    }

    private fun release(made: AnchorSpace) {
        val anchor = made.anchor
        made.dispose()
        anchor?.detach()
    }
}

private class Loaded(val result: DeskAnchorLoad, val anchor: Anchor? = null)

private val TRACKING_TIMEOUT = 10.seconds
private val PERSIST_TIMEOUT = 10.seconds

private fun configureForDesk(session: Session): Boolean = try {
    val config =
        Config.Builder(session.config)
            .setPlaneTracking(PlaneTrackingMode.HORIZONTAL_AND_VERTICAL)
            .setAnchorPersistence(AnchorPersistenceMode.LOCAL)
            .build()
    session.configure(config) is SessionConfigureSuccess
} catch (_: SecurityException) {
    false
} catch (_: IllegalStateException) {
    false
} catch (_: UnsupportedOperationException) {
    false
}

private fun loadAnchor(session: Session, uuid: String): Loaded = try {
    when (val result = Anchor.load(session, UUID.fromString(uuid))) {
        is AnchorCreateSuccess -> Loaded(DeskAnchorLoad.LOADED, result.anchor)
        else -> Loaded(DeskAnchorLoad.FAILED)
    }
} catch (_: IllegalArgumentException) {
    Loaded(DeskAnchorLoad.NOT_FOUND)
} catch (_: AnchorInvalidUuidException) {
    Loaded(DeskAnchorLoad.NOT_FOUND)
} catch (_: AnchorNotAuthorizedException) {
    Loaded(DeskAnchorLoad.NOT_AUTHORIZED)
} catch (_: AnchorRuntimeFailureException) {
    Loaded(DeskAnchorLoad.FAILED)
}

/** A loaded anchor counts only once the headset has found it in the room. */
private suspend fun awaitTracking(loaded: Loaded): Loaded {
    val anchor = loaded.anchor ?: return loaded
    val found =
        withTimeoutOrNull(TRACKING_TIMEOUT) { anchor.state.first { it.trackingState == TrackingState.TRACKING } }
    if (found == null) anchor.detach()
    return if (found != null) loaded else Loaded(DeskAnchorLoad.NOT_TRACKING)
}

/** A level anchor on [plane] where the table at [tablePose] settles, or null when it is not a table under it. */
private fun anchorOn(plane: Plane, tablePose: Pose): Anchor? {
    val state = plane.state.value
    val isTable =
        plane.type == PlaneType.HORIZONTAL_UPWARD_FACING &&
            state.label == PlaneLabel.TABLE &&
            state.trackingState == TrackingState.TRACKING &&
            state.subsumedBy == null
    val local = state.centerPose.inverse.compose(tablePose)
    val at = local.translation
    val spot = if (isTable) deskSpot(at.x, at.y, at.z, state.extents.width, state.extents.height) else null
    val forward = local.rotation * Vector3.Forward
    val level = Quaternion.fromAxisAngle(Vector3.Up, levelYawDegrees(forward.x, forward.z))
    return spot?.let { (plane.createAnchor(Pose(Vector3(it.x, 0f, it.z), level)) as? AnchorCreateSuccess)?.anchor }
}

private suspend fun persistAnchor(anchor: Anchor): UUID? = try {
    withTimeoutOrNull(PERSIST_TIMEOUT) { anchor.persist() }
} catch (_: IllegalStateException) {
    null
} catch (_: AnchorRuntimeFailureException) {
    null
}

private fun unpersistAnchor(session: Session, uuid: String) {
    // Teardown: an anchor the system no longer has is already gone.
    runCatching { Anchor.unpersist(session, UUID.fromString(uuid)) }
}
