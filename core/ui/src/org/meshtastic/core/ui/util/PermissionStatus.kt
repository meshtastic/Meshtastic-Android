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
package org.meshtastic.core.ui.util

import androidx.compose.runtime.Stable

/**
 * The UX-relevant state of a runtime permission, as recommended by the Android permissions guidance
 * (https://developer.android.com/training/permissions/requesting). Declared in lifecycle order.
 * - [NOT_REQUESTED] — the user has never been prompted; request directly (no rationale needed yet).
 * - [DENIED_CAN_RETRY] — the user denied once but the system will still show the dialog; show a rationale and offer to
 *   re-request.
 * - [PERMANENTLY_DENIED] — the system will no longer show the dialog ("Don't allow" twice, or "Don't ask again"); the
 *   only recovery is the app's settings screen.
 * - [GRANTED] — the permission is held; proceed.
 */
enum class PermissionStatus {
    NOT_REQUESTED,
    DENIED_CAN_RETRY,
    PERMANENTLY_DENIED,
    GRANTED,
}

/**
 * Pure classifier for a runtime permission's UX state. Kept platform-agnostic and side-effect-free so it can be
 * unit-tested in `commonTest` without an Android `Activity`.
 *
 * **Invariant:** [hasRequested] MUST reflect a *completed* request — it should be persisted from the launcher's result
 * callback, never merely when `launch()` is invoked. On Android, `launch()` does not show a dialog once a permission is
 * permanently denied, and a user can background the app before a dialog resolves; setting the flag pre-emptively would
 * misclassify a first-run user as [PERMANENTLY_DENIED].
 *
 * Note that [shouldShowRationale] is `false` both *before* the first prompt and *after* a permanent denial — which is
 * exactly why [hasRequested] is required to disambiguate the two cases.
 */
fun computePermissionStatus(granted: Boolean, hasRequested: Boolean, shouldShowRationale: Boolean): PermissionStatus =
    when {
        granted -> PermissionStatus.GRANTED
        !hasRequested -> PermissionStatus.NOT_REQUESTED
        shouldShowRationale -> PermissionStatus.DENIED_CAN_RETRY
        else -> PermissionStatus.PERMANENTLY_DENIED
    }

/**
 * The step a feature should take when the user asks for something a runtime permission gates.
 *
 * This is the decision tree from the Android permissions guidance
 * (https://developer.android.com/training/permissions/requesting) expressed as data, so a call site can honour it with
 * an exhaustive `when` instead of an ad-hoc boolean check. The branch that is easiest to miss — and the one this type
 * exists to make unmissable — is [SHOW_RATIONALE]: the guidance requires an educational UI *before* a re-request, and
 * that request is the one that can turn a recoverable denial into a permanent one.
 */
enum class PermissionGateAction {
    /** The permission is held; run the gated action. */
    PROCEED,

    /** Never asked. The guidance says to request directly here — a rationale before the first prompt is noise. */
    REQUEST,

    /**
     * Denied at least once while the system will still prompt. Show an educational UI naming what the feature does and
     * what stays disabled if declined, with a way to back out, and only re-request if the user agrees.
     */
    SHOW_RATIONALE,

    /** The system will no longer show its dialog; requesting is a silent no-op. Offer the app's settings page. */
    OPEN_SETTINGS,
}

/**
 * Maps a [PermissionStatus] to the [PermissionGateAction] a caller should take.
 *
 * Pure and platform-agnostic so the mapping can be unit-tested in `commonTest`, and so every gated feature shares one
 * implementation of the guidance rather than each re-deriving it.
 */
fun permissionGateAction(status: PermissionStatus): PermissionGateAction = when (status) {
    PermissionStatus.GRANTED -> PermissionGateAction.PROCEED
    PermissionStatus.NOT_REQUESTED -> PermissionGateAction.REQUEST
    PermissionStatus.DENIED_CAN_RETRY -> PermissionGateAction.SHOW_RATIONALE
    PermissionStatus.PERMANENTLY_DENIED -> PermissionGateAction.OPEN_SETTINGS
}

/**
 * A reactive snapshot of a runtime permission plus the actions a caller can take. Produced by the
 * `rememberXxxPermissionState()` composables and recomputed on `ON_RESUME` so it stays fresh when the user returns from
 * a permission dialog or the system settings screen.
 *
 * Intentionally NOT a `data class`: the lambda members would give `equals`/`hashCode` reference semantics, advertising
 * value equality the type cannot honor. Callers read [status]/[isGranted] and invoke the actions; they do not compare
 * instances.
 */
@Stable
class PermissionUiState(
    val status: PermissionStatus,
    val request: () -> Unit,
    val openAppSettings: () -> Unit,
    /**
     * False where the permission is not gated at runtime on this platform or API level — POST_NOTIFICATIONS before
     * Android 13, ACCESS_LOCAL_NETWORK before Android 17, everything on desktop.
     *
     * Such a state reports [PermissionStatus.GRANTED], which is the right answer for a feature deciding whether it may
     * proceed but the wrong one for a screen listing permissions: "Allowed" implies the user chose to allow it, and
     * offers a control that would do nothing. A permissions list reads this to say "not required here" instead.
     */
    val isRuntimeGated: Boolean = true,
    /**
     * False where the platform lacks the API behind the permission, such as a browser without the Notifications API.
     * The state then reports [PermissionStatus.PERMANENTLY_DENIED] so features stay off, and a permissions list says
     * the capability is missing rather than blocked.
     */
    val isAvailable: Boolean = true,
) {
    val isGranted: Boolean
        get() = status == PermissionStatus.GRANTED
}

/** A constant [PermissionUiState] for platforms / API levels where a permission is not gated at runtime. */
fun grantedPermissionUiState(): PermissionUiState =
    PermissionUiState(status = PermissionStatus.GRANTED, request = {}, openAppSettings = {}, isRuntimeGated = false)

/**
 * Reduces the per-permission grant [results] of a permission group to a single granted flag.
 *
 * @param requireAll when true every permission must be granted (e.g. Bluetooth scan + connect); when false a single
 *   grant suffices (e.g. location, where a coarse-only grant is an accepted degraded mode).
 */
fun isPermissionGroupGranted(results: List<Boolean>, requireAll: Boolean): Boolean =
    if (requireAll) results.all { it } else results.any { it }
