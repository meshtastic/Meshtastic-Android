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
package org.meshtastic.core.repository

import kotlinx.coroutines.flow.StateFlow
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ClientNotification
import org.meshtastic.proto.Config
import kotlin.jvm.JvmInline

/**
 * Unique, single-flash authorization to restore a radio after the flash's own temporary release settles.
 *
 * The controller issues it in [RadioController.beginFirmwareUpdate]. A stale release retains the grant marked released,
 * which cannot restore over a deselection but can replace the untouched pre-flash selection; an ordinary user
 * selection, including an explicit disconnect, invalidates the grant.
 */
@JvmInline value class FirmwareUpdateAuthorization(val generation: Long)

/**
 * Exclusive device-switch ownership acquired for a verified firmware session. The holder owns the same mutex that
 * serializes device selection, database activation and service startup, so a switch waits for the completion that runs
 * under this lease. Call [release] exactly once, in a `finally` block.
 */
interface RadioOwnership {
    /** Releases the device-switch mutex once; repeated or concurrent calls are no-ops. */
    fun release()
}

/** Device selection, GATT refresh and firmware-restore ownership operations. */
interface DeviceSelectionOperations {
    /**
     * Changes the device address (e.g., BLE MAC, IP address) we are communicating with.
     *
     * Suspends until the database has been switched, the in-memory node DB cleared, and the transport reconfigured.
     * Callers that depend on the device switch being effective before their next call (e.g. OTA disconnect-then-delay
     * sequences) can rely on this ordering.
     *
     * @param address The new device identifier.
     */
    suspend fun setDeviceAddress(address: String)

    /**
     * Requests that the next BLE connection to [address] invalidates Android's GATT service cache. Call with the
     * explicit firmware target address before [setDeviceAddress] when reconnecting after a firmware update.
     */
    suspend fun requestGattCacheInvalidationOnNextConnect(address: String)

    /**
     * Arms a unique restore authorization for a flash of [address], invalidating any earlier flash's authorization. The
     * returned value belongs to this flash only and must be presented to [restoreAfterFirmwareUpdate]. Arming also
     * snapshots the live selection, so the restore can tell a selection untouched since the flash began from one the
     * user moved during it.
     */
    suspend fun beginFirmwareUpdate(address: String): FirmwareUpdateAuthorization

    /**
     * Performs the flash's temporary deselection under its originating [beginFirmwareUpdate] [authorization]. A release
     * whose authorization no longer owns the active grant is a stale release from a superseded flash and does nothing:
     * it neither changes the live selection nor modifies the newer grant. It only deselects when the live selection is
     * still the authorized target or is already deselected; a release that finds another radio selected leaves that
     * radio alone and retains its own grant marked released, which cannot restore over a deselection but can replace
     * the untouched pre-flash selection while no later ordinary selection write has happened. An ordinary
     * [setDeviceAddress], including a repeated disconnect already on the no-device sentinel, clears the grant and
     * invalidates the authorization.
     */
    suspend fun releaseForFirmwareUpdate(authorization: FirmwareUpdateAuthorization)

    /**
     * Restores [address] after a firmware flash only while the live transport selection is [address], is deselected by
     * this flash's own [releaseForFirmwareUpdate] under the exact [authorization], or is exactly the selection this
     * flash began under with no ordinary selection write since — a disconnected recovery screen offers a saved target
     * while another address stays selected, and the user's explicit choice of that target then reselects it. A restore
     * replacing a different live selection refuses once any ordinary selection write happened during the flash (a
     * different address or a disconnect); reselecting [address] itself during the flash keeps the ordinary
     * live-selection restore. A deselected wireless target never inherits permission from null or the no-device
     * sentinel, and a missing, revoked or stale authorization returns false before any switch, refresh arm or
     * preference write. A serial target keeps its legacy deselected-restore behavior. The check, optional GATT cache
     * refresh arm, reselect and authorization consumption run under the device-switch mutex. Returns true when
     * [address] is the live selection after the call.
     */
    suspend fun restoreAfterFirmwareUpdate(
        address: String,
        authorization: FirmwareUpdateAuthorization?,
        refreshGattCache: Boolean,
    ): Boolean

    /**
     * Acquires exclusive device-switch ownership when [expectedAddress] is the live transport selection and, when
     * [expectedSessionGeneration] is non-null, the active session matches [expectedAddress] and that generation and
     * still owns admission. Returns null without holding the mutex when ownership does not hold. The session check is
     * entry-only: transport-side revocation or a same-address session replacement can still land while the caller runs
     * its completion under the lease, so operations that target the verified session must validate it themselves.
     */
    suspend fun admitRadioOwnership(expectedAddress: String, expectedSessionGeneration: Long?): RadioOwnership?
}

/**
 * Central interface for controlling the radio and mesh network.
 *
 * This is a composite interface that extends the focused sub-interfaces below. Feature modules that need the full
 * surface inject [RadioController]; modules that need only a subset can inject the narrower interface for better
 * testability and clearer dependency intent.
 *
 * **Sub-interfaces (mirrors SDK's layered API design):**
 * - [AdminController] — config, channels, owner, device lifecycle (→ SDK `AdminApi`)
 * - [MessagingController] — send packets, reactions, contacts (→ SDK `RadioClient.send*`)
 * - [NodeController] — favorite, ignore, mute, remove nodes (→ SDK `AdminApi` node ops)
 * - [QueryController] — telemetry, traceroute, position queries (→ SDK `TelemetryApi` / `RoutingApi`)
 *
 * When migrating to the SDK, each sub-interface becomes a thin adapter over the corresponding SDK API. The composite
 * [RadioController] can then be deprecated and consumers migrated to the narrower interfaces one at a time.
 */
interface RadioController :
    AdminController,
    MessagingController,
    NodeController,
    QueryController,
    ConnectionStateProvider,
    DeviceSelectionOperations {
    /**
     * Flow of notifications from the radio client.
     *
     * These represent high-level events like "Handshake completed" or "Channel configuration updated."
     */
    val clientNotification: StateFlow<ClientNotification?>

    /** Monotonic radio-session generation used to reject work captured by a replaced connection. */
    val sessionGeneration: StateFlow<Long>

    /**
     * The active database's published ready address, or null while the database is switching, closed, or its last
     * switch failed. Link admission can be Ready while readiness is revoked — a failed switch restores the replaced
     * admission but not the database's ready address — so consumers that admit a link must consult both, and the
     * connections card renders such a selection as pending instead of offering a Connect tap the controller declines.
     */
    val readyAddress: StateFlow<String?>

    /** Live transport selection, or null when no radio is selected. */
    val currentDeviceAddressFlow: StateFlow<String?>

    /** The radio session currently admitted for the selected link, or null. */
    val activeSession: StateFlow<RadioSessionContext?>

    /** Clears the current [clientNotification]. */
    fun clearClientNotification()

    /**
     * A fresh non-zero ID from the active session's SDK client, or a random non-zero one without a session, for an
     * object that needs a mesh-unique id, such as a waypoint.
     */
    fun generatePacketId(): Int

    /**
     * Restores local radio settings only while [expectedDeviceAddress] is still selected.
     *
     * The selection check and the edit-settings transaction are serialized with [setDeviceAddress], so a delayed
     * recovery task cannot apply one device's saved settings to a replacement radio. A concurrent device selection
     * waits for the serialized edit-settings transaction to finish. [primaryChannel] is written before [config] when
     * present, and both writes are idempotent for the same captured device/configuration so a failed attempt can be
     * retried. If the channel write is accepted and the config write then fails, firmware may temporarily retain that
     * staged channel state until the transaction is retried or the connection is replaced; callers must re-check
     * selection ownership before every retry. Returns `false` without writing when [expectedDeviceAddress] is null or
     * selection ownership has changed.
     */
    suspend fun restoreLocalConfiguration(
        expectedDeviceAddress: String?,
        config: Config,
        primaryChannel: Channel? = null,
    ): Boolean

    /** Starts providing the phone's location to the mesh. */
    fun startProvideLocation()

    /** Stops providing the phone's location to the mesh. */
    fun stopProvideLocation()

    /**
     * Retries only the still-selected [expectedDeviceAddress]. A stopped service is asked to start normally; a running
     * service may reopen the link only after link admission and database activation have completed.
     *
     * The selection check, admission check and reopen run under the device-switch lock shared with [setDeviceAddress].
     * A retry that arrives while a switch holds that lock is rejected immediately rather than waiting, so it never
     * switches databases, runs after an in-flight activation, or queues itself to connect later. It also fails closed
     * while startup activation is pending, after it fails, or when link admission or the active database belongs to
     * another selection. The check uses the transport's current selection, not persisted preferences, and leaves
     * selection untouched. The stopped-service start is requested after releasing the lock, and its cold start admits
     * whichever selection is current.
     */
    suspend fun connectSelected(expectedDeviceAddress: String)

    /**
     * Runs [block] only when [expectedAddress] is the live transport selection and, when [expectedSessionGeneration] is
     * non-null, the active session at entry matches [expectedAddress] and that generation and still owns admission. The
     * selection check, session check and [block] run under the device-switch mutex, so a concurrent selection change
     * cannot switch the radio or database while [block] runs. The block must not call operations that acquire that same
     * non-reentrant mutex, such as [setDeviceAddress] or [restoreLocalConfiguration]. The session check is entry-only:
     * transport-side teardown or a same-address session replacement can still revoke the session while [block]
     * suspends, and this function neither cancels nor rolls back [block]'s work. Operations inside [block] that depend
     * on session admission must validate that session themselves rather than relying on this wrapper. Returns null
     * without running [block] when the entry ownership check fails.
     */
    suspend fun <T> runIfRadioOwned(
        expectedAddress: String,
        expectedSessionGeneration: Long?,
        block: suspend () -> T,
    ): T? {
        val ownership = admitRadioOwnership(expectedAddress, expectedSessionGeneration) ?: return null
        return try {
            block()
        } finally {
            ownership.release()
        }
    }
}
