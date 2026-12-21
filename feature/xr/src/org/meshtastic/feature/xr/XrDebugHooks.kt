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
import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.core.util.Consumer
import androidx.xr.runtime.Session
import androidx.xr.scenecore.scene
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Debuggable builds only: `adb shell am start` extras that drive the cinema without anyone wearing the headset.
 * `xr_room <name>` enters Full Space and shows that room, `xr_full_space`, `xr_leave_room` and `xr_recenter` do what
 * they say. Each is handled once, on a cold start or by a running app.
 */
internal object XrDebugHooks {
    /** The room asked for, by its file name or the start of it, until Full Space shows it. */
    val room = MutableStateFlow<String?>(null)

    /** Full Space asked for, until it is entered. */
    val fullSpace = MutableStateFlow(false)

    /** Leaving the room asked for, until Full Space has left it. */
    val leaveRoom = MutableStateFlow(false)

    /** How many recenters were asked for; the room frame re-seats under the head on each. */
    val recenters = MutableStateFlow(0)

    /** Takes the hook extras off [intent] and queues them; does nothing in a build that is not debuggable. */
    fun handle(context: Context, intent: Intent?) {
        if (intent == null || context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        intent.getStringExtra(ROOM)?.let {
            roomLog.i { "Debug hook: room $it" }
            room.value = it
        }
        if (intent.takeFlag(FULL_SPACE)) fullSpace.value = true
        if (intent.takeFlag(LEAVE_ROOM)) leaveRoom.value = true
        if (intent.takeFlag(RECENTER)) recenters.update { it + 1 }
        intent.removeExtra(ROOM)
    }

    private fun Intent.takeFlag(name: String): Boolean {
        val set = getBooleanExtra(name, false)
        removeExtra(name)
        if (set) roomLog.i { "Debug hook: $name" }
        return set
    }

    private const val ROOM = "xr_room"
    private const val FULL_SPACE = "xr_full_space"
    private const val LEAVE_ROOM = "xr_leave_room"
    private const val RECENTER = "xr_recenter"
}

/** Feeds the launch intent and every new one to [XrDebugHooks]. */
@Composable
internal fun XrDebugIntents() {
    val activity = LocalActivity.current as? ComponentActivity ?: return
    DisposableEffect(activity) {
        XrDebugHooks.handle(activity, activity.intent)
        val listener = Consumer<Intent> { XrDebugHooks.handle(activity, it) }
        activity.addOnNewIntentListener(listener)
        onDispose { activity.removeOnNewIntentListener(listener) }
    }
}

/** In Home Space: enters Full Space when a hook asks for it or for a room. */
@Composable
internal fun XrDebugHomeSpace(session: Session) {
    XrDebugIntents()
    LaunchedEffect(session) {
        XrDebugHooks.fullSpace.collect { if (it) session.scene.requestFullSpace() }
    }
    LaunchedEffect(session) {
        XrDebugHooks.room.collect { if (it != null) session.scene.requestFullSpace() }
    }
    LaunchedEffect(session) {
        XrDebugHooks.leaveRoom.collect { if (it) XrDebugHooks.leaveRoom.value = false }
    }
}

/** In Full Space: shows or leaves the room a hook asked for. */
@Composable
internal fun XrDebugFullSpace(state: FullSpaceState) {
    XrDebugIntents()
    LaunchedEffect(state) {
        XrDebugHooks.fullSpace.collect { if (it) XrDebugHooks.fullSpace.value = false }
    }
    LaunchedEffect(state) {
        XrDebugHooks.room.collect { name ->
            name ?: return@collect
            val index = debugRoomIndex(state.rooms.map { it.name }, name)
            roomLog.i { "Debug hook: room $name is ${state.rooms.getOrNull(index)?.name ?: "not installed"}" }
            if (index != NO_ROOM) state.roomIndex = index
            XrDebugHooks.room.value = null
        }
    }
    LaunchedEffect(state) {
        XrDebugHooks.leaveRoom.collect { leave ->
            if (!leave) return@collect
            state.roomIndex = NO_ROOM
            XrDebugHooks.leaveRoom.value = false
        }
    }
}

/** The index in [names] of the room called [asked], or else the first whose name starts with it; [NO_ROOM] if none. */
internal fun debugRoomIndex(names: List<String>, asked: String): Int =
    names.indexOf(asked).takeIf { it >= 0 } ?: names.indexOfFirst { it.startsWith(asked) }
