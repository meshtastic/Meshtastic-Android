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
import android.content.pm.PackageManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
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
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.core.repository.SpatialAnchorPrefs
import org.meshtastic.core.repository.SpatialAnchorRecord
import java.util.UUID
import kotlin.time.Duration.Companion.seconds

/** Whether the app may see the room's surfaces, and the prompt that asks for it. */
interface SceneUnderstandingGrant {
    /** Whether the permission is held now; reading it never prompts. */
    val granted: Boolean

    /** Whether the app has asked before, so an automatic read need not ask again. */
    val asked: Boolean
        get() = false

    /** Shows the system prompt and returns its answer. */
    suspend fun request(): Boolean
}

/**
 * A [SceneUnderstandingGrant] that prompts only when [SceneUnderstandingGrant.request] is called. With
 * [settingsFallback], a request after the system has stopped prompting opens the app's settings instead, as
 * [handTrackingAsk] does.
 */
@Composable
fun rememberSceneUnderstandingGrant(settingsFallback: Boolean = false): SceneUnderstandingGrant {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val pending = remember { arrayOfNulls<CompletableDeferred<Boolean>>(1) }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { pending[0]?.complete(it) }
    return remember(context, activity, launcher, settingsFallback) {
        object : SceneUnderstandingGrant {
            private val prefs = context.getSharedPreferences(GRANT_PREFS, Context.MODE_PRIVATE)

            override val granted: Boolean
                get() =
                    ContextCompat.checkSelfPermission(context, SCENE_UNDERSTANDING_COARSE) ==
                        PackageManager.PERMISSION_GRANTED

            override val asked: Boolean
                get() = prefs.getBoolean(GRANT_ASKED, false)

            override suspend fun request(): Boolean {
                val refused = asked && !granted
                val rationale =
                    activity?.let {
                        ActivityCompat.shouldShowRequestPermissionRationale(it, SCENE_UNDERSTANDING_COARSE)
                    } == true
                if (settingsFallback && handTrackingAsk(granted, refused, rationale) == HandTrackingAsk.SETTINGS) {
                    context.startActivity(appDetails(context))
                    return false
                }
                val answer = CompletableDeferred<Boolean>()
                pending[0] = answer
                launcher.launch(SCENE_UNDERSTANDING_COARSE)
                prefs.edit().putBoolean(GRANT_ASKED, true).apply()
                return answer.await()
            }
        }
    }
}

private const val GRANT_PREFS = "xr_scene_understanding"
private const val GRANT_ASKED = "asked"

/**
 * Puts the terrain table on a real table and brings it back there each session.
 *
 * [TableAnchorOverlay] makes one for the table's root once the root is in the scene, with
 * [rememberSceneUnderstandingGrant], and calls [start], which never prompts: on [DeskAnchorAction.RESTORE] the root is
 * already on its anchor. Only the first [drop] of a session without the permission asks for it. The root's bar drag
 * calls [lift] on DOWN, before it reads the root's pose, and [drop] on UP; while the table is anchored the root's
 * parent is an [AnchorSpace], so the controls must read the root's pose in the main panel's frame
 * (`root.transformPoseTo(Pose.Identity, panel)`) rather than its parent-relative pose. The stage calls [dispose] after
 * it has destroyed the root. With the grant denied, or scene understanding unavailable, every call leaves the table
 * floating where the stage put it; a denied or revoked grant also forgets the stored anchor.
 *
 * SceneCore's `MovableComponent.createAnchorable` is not used: its system drag snaps only a `PanelEntity`,
 * `GltfModelEntity` or `MeshEntity` and throws for the table's group root, which the bar moves itself. [drop] applies
 * the same plane rule ([deskSpot]) with the same ARCore calls.
 */
class DeskAnchor(
    private val session: Session,
    private val table: Entity,
    private val prefs: SpatialAnchorPrefs,
    private val grant: SceneUnderstandingGrant,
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
    private var asked = false
    private val dropping = Mutex()
    private var drops = 0

    /** Whether the bar is being dragged; a restore that lands meanwhile leaves the table in the hand. */
    var held: Boolean = false

    /** Brings the table back to its stored anchor, or readies it to be placed or left floating; never prompts. */
    suspend fun start(): DeskAnchorAction {
        val stored = prefs.awaitTableAnchor()
        val granted = grant.granted
        val first = DeskAnchorPolicy.start(stored, granted, nowMillis(), granted && configureForDesk(session))
        val load = first.record?.takeIf { first.action == DeskAnchorAction.LOAD }
        val step = if (load != null) restore(load) else first
        keep(stored, step.record)
        canSnap = step.action == DeskAnchorAction.RESTORE || step.action == DeskAnchorAction.PLACE
        return step.action
    }

    /** Takes the table off its real table, back under the entity it was made under and where it is now. */
    fun lift() {
        val made = space ?: return
        val parent = home ?: return
        val pose = table.transformPoseTo(Pose.Identity, parent)
        val scale = table.getScale(Space.ACTIVITY)
        table.parent = parent
        table.setPose(pose)
        table.setScale(scale, Space.ACTIVITY)
        space = null
        liftedFrom = record
        release(made)
    }

    /** Takes the table off its real table and forgets the anchor, so it floats here and next session opens floating. */
    fun letGo() {
        lift()
        val gone = liftedFrom ?: record
        liftedFrom = null
        gone?.let { unpersistAnchor(session, it.uuid) }
        record = null
        prefs.setTableAnchor(null)
    }

    /**
     * Puts the table on the real table it was dropped on and persists it there; true when it landed on one. With
     * [nearest] it goes to the nearest real table within [DESK_REACH_METERS] instead of only one under it.
     */
    suspend fun drop(nearest: Boolean = false): Boolean {
        // One drop at a time, and one superseded while it waited is skipped, so an older drop never forgets the
        // anchor a newer one persisted.
        val mine = ++drops
        return dropping.withLock {
            // Grabbed again while it waited: the next release drops it.
            if (mine != drops || held) return@withLock false
            if (!canSnap) askOnDrop()
            val anchor = if (canSnap && space == null) anchorUnderTable(nearest) else null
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
            // Lifted while it persisted: a later drop off any table forgets the anchor this one just stored.
            if (anchor != null && space == null) liftedFrom = record
            anchor != null
        }
    }

    /** Lets go of the anchor once the table is out of the scene; the persisted anchor stays for the next session. */
    fun dispose() {
        space?.let(::release)
        space = null
    }

    private suspend fun askOnDrop() {
        if (!DeskAnchorPolicy.shouldPrompt(DeskAnchorTrigger.DROP, grant.granted, asked)) return
        asked = true
        val granted = grant.request()
        val step = DeskAnchorPolicy.start(record, granted, nowMillis(), granted && configureForDesk(session))
        keep(record, step.record)
        canSnap = step.action != DeskAnchorAction.FLOAT
    }

    private fun keep(stored: SpatialAnchorRecord?, next: SpatialAnchorRecord?) {
        if (stored != null && next == null) unpersistAnchor(session, stored.uuid)
        if (next != stored) prefs.setTableAnchor(next)
        record = next
    }

    private suspend fun restore(stored: SpatialAnchorRecord): DeskAnchorStep {
        val loaded = awaitTracking(loadAnchor(session, stored.uuid))
        val step = DeskAnchorPolicy.loaded(stored, loaded.result, nowMillis())
        val anchor = loaded.anchor
        // A restore landing mid-drag would pull the table out of the hand.
        if (anchor != null && step.action == DeskAnchorAction.RESTORE && !held) attach(anchor) else anchor?.detach()
        // Held through the restore, the table is in the hand as if lifted, so a drop off a desk forgets the anchor.
        if (held && step.action == DeskAnchorAction.RESTORE) liftedFrom = stored
        return step
    }

    private fun anchorUnderTable(nearest: Boolean): Anchor? {
        val tablePose = table.transformPoseTo(Pose.Identity, session.scene.perceptionSpace)
        val planes = Plane.subscribe(session).value.toList()
        if (!nearest) return planes.firstNotNullOfOrNull { anchorOn(it, tablePose) }
        val radius = table.getScale(Space.ACTIVITY) * TABLE_DISK_RADIUS
        val reaches = planes.map { reachOf(it, tablePose, radius) }
        return nearestDesk(reaches)?.let { i -> reaches[i]?.let { anchorAt(planes[i], tablePose, it.spot) } }
    }

    private fun attach(anchor: Anchor) {
        val made = AnchorSpace.create(session, anchor)
        val scale = table.getScale(Space.ACTIVITY)
        home = home ?: table.parent
        table.parent = made
        table.setPose(Pose.Identity)
        table.setScale(scale, Space.ACTIVITY)
        space = made
    }

    /** A destroyed activity's scene has disposed the anchor space already, and it throws from then on. */
    private fun release(made: AnchorSpace) {
        if (!made.isDisposed) made.anchor?.detach()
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
} catch (e: SecurityException) {
    Logger.w(e) { "Desk anchoring could not be configured" }
    false
} catch (e: IllegalStateException) {
    Logger.w(e) { "Desk anchoring could not be configured" }
    false
} catch (e: UnsupportedOperationException) {
    Logger.w(e) { "Desk anchoring could not be configured" }
    false
}

private fun loadAnchor(session: Session, uuid: String): Loaded = try {
    when (val result = Anchor.load(session, UUID.fromString(uuid))) {
        is AnchorCreateSuccess -> Loaded(DeskAnchorLoad.LOADED, result.anchor)
        else -> Loaded(DeskAnchorLoad.FAILED)
    }
} catch (e: IllegalArgumentException) {
    Logger.w(e) { "Stored desk anchor failed to load" }
    Loaded(DeskAnchorLoad.NOT_FOUND)
} catch (e: AnchorInvalidUuidException) {
    Logger.w(e) { "Stored desk anchor failed to load" }
    Loaded(DeskAnchorLoad.NOT_FOUND)
} catch (e: AnchorNotAuthorizedException) {
    Logger.w(e) { "Stored desk anchor failed to load" }
    Loaded(DeskAnchorLoad.NOT_AUTHORIZED)
} catch (e: AnchorRuntimeFailureException) {
    Logger.w(e) { "Stored desk anchor failed to load" }
    Loaded(DeskAnchorLoad.FAILED)
}

/** A loaded anchor counts only once the headset has found it in the room. */
private suspend fun awaitTracking(loaded: Loaded): Loaded {
    val anchor = loaded.anchor ?: return loaded
    val found =
        try {
            withTimeoutOrNull(TRACKING_TIMEOUT) { anchor.state.first { it.trackingState == TrackingState.TRACKING } }
        } catch (e: CancellationException) {
            anchor.detach()
            throw e
        }
    if (found == null) anchor.detach()
    return if (found != null) loaded else Loaded(DeskAnchorLoad.NOT_TRACKING)
}

/** A level anchor on [plane] where the table at [tablePose] settles, or null when it is not a table under it. */
private fun anchorOn(plane: Plane, tablePose: Pose): Anchor? {
    val state = plane.state.value
    val at = state.centerPose.inverse.compose(tablePose).translation
    val spot = if (isDesk(plane)) deskSpot(at.x, at.y, at.z, state.extents.width, state.extents.height) else null
    return spot?.let { anchorAt(plane, tablePose, it) }
}

private fun isDesk(plane: Plane): Boolean {
    val state = plane.state.value
    return plane.type == PlaneType.HORIZONTAL_UPWARD_FACING &&
        state.label == PlaneLabel.TABLE &&
        state.trackingState == TrackingState.TRACKING &&
        state.subsumedBy == null
}

/** Where on [plane] the table at [tablePose] would land when sent to it, or null when it is not a desk in reach. */
private fun reachOf(plane: Plane, tablePose: Pose, radius: Float): DeskReach? {
    if (!isDesk(plane)) return null
    val state = plane.state.value
    val at = state.centerPose.inverse.compose(tablePose).translation
    val extents = DeskExtents(state.extents.width, state.extents.height)
    return deskReach(at.x, at.y, at.z, extents, radius, DESK_REACH_METERS)
}

/** A level anchor at [spot] on [plane], keeping the heading of the table at [tablePose]. */
private fun anchorAt(plane: Plane, tablePose: Pose, spot: DeskSpot): Anchor? {
    val forward = plane.state.value.centerPose.inverse.compose(tablePose).rotation * Vector3.Forward
    val level = Quaternion.fromAxisAngle(Vector3.Up, levelYawDegrees(forward.x, forward.z))
    return (plane.createAnchor(Pose(Vector3(spot.x, 0f, spot.z), level)) as? AnchorCreateSuccess)?.anchor
}

private suspend fun persistAnchor(anchor: Anchor): UUID? = try {
    withTimeoutOrNull(PERSIST_TIMEOUT) { anchor.persist() }
} catch (e: IllegalStateException) {
    Logger.w(e) { "Desk anchor failed to persist" }
    null
} catch (e: AnchorRuntimeFailureException) {
    Logger.w(e) { "Desk anchor failed to persist" }
    null
}

private fun unpersistAnchor(session: Session, uuid: String) {
    // Teardown: an anchor the system no longer has is already gone.
    runCatching { Anchor.unpersist(session, UUID.fromString(uuid)) }
        .exceptionOrNull()
        ?.let { Logger.w(it) { "Desk anchor was already gone" } }
}
