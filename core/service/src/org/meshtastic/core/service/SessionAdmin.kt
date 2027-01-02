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
package org.meshtastic.core.service

import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.isActive
import org.meshtastic.core.common.di.ServiceScope
import org.meshtastic.core.common.util.handledLaunch
import org.meshtastic.core.repository.RadioInterfaceService
import org.meshtastic.core.repository.RadioRequestRejectedException
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.repository.runInSession
import org.meshtastic.sdk.AdminApi
import org.meshtastic.sdk.AdminResult
import org.meshtastic.sdk.MeshtasticException
import org.meshtastic.sdk.RadioClient

/** Runs admin commands on the local node through the active radio session's SDK admin API. */
@SingleIn(AppScope::class)
@Inject
class SessionAdmin(private val radio: RadioInterfaceService, private val scope: ServiceScope) {

    /**
     * Starts [command] without waiting for the device's answer and logs a failure. The SDK enqueues the packet before
     * [command] first suspends, so commands started in order reach the radio in order.
     *
     * @throws RadioRequestRejectedException when no radio session is active.
     */
    fun launch(
        operation: String,
        onResult: suspend (AdminResult<*>) -> Unit = {},
        command: suspend AdminApi.() -> AdminResult<*>,
    ) {
        val admin = requireAdmin(operation)
        scope.handledLaunch(start = CoroutineStart.UNDISPATCHED) {
            val result = runCommand(admin, command)
            if (result !is AdminResult.Success) Logger.w { "$operation was not applied: $result" }
            onResult(result)
        }
    }

    /** Runs [command] and returns the device's answer, or [AdminResult.NodeUnreachable] without a radio session. */
    suspend fun <T> run(command: suspend AdminApi.() -> AdminResult<T>): AdminResult<T> {
        val admin = radio.activeSession.value?.let(radio::adminForSession) ?: return AdminResult.NodeUnreachable
        return runCommand(admin, command)
    }

    /**
     * Runs [command] and returns the device's answer, or [AdminResult.NodeUnreachable] when the session ends first.
     *
     * @throws RadioRequestRejectedException when no radio session is active.
     */
    suspend fun <T> await(operation: String, command: suspend AdminApi.() -> AdminResult<T>): AdminResult<T> =
        runCommand(requireAdmin(operation), command)

    /**
     * Runs [block] as work of [session]'s scope while [session] still owns admission, returning its result, or null
     * when the session is not active or closes before [block] completes. Teardown cancels and joins the work before a
     * replacement session or database is admitted; caller cancellation propagates.
     */
    suspend fun <T : Any> onSession(session: RadioSessionContext, block: suspend () -> T): T? {
        var result: T? = null
        radio.runInSession(session) { result = block() }
        return result
    }

    /**
     * Runs [command] on [session]'s own SDK admin API, resolved for [session] at the handoff, and returns its answer,
     * or [AdminResult.NodeUnreachable] when [session] no longer owns admission. A switch or a same-address replacement
     * never redirects the command to the replacement session.
     */
    suspend fun <T> awaitOn(
        operation: String,
        session: RadioSessionContext,
        command: suspend AdminApi.() -> AdminResult<T>,
    ): AdminResult<T> {
        var result: AdminResult<T>? = null
        radio.runInSession(session) {
            val admin = radio.adminForSession(session) ?: return@runInSession
            result = runCommand(admin, command)
        }
        val outcome = result ?: return AdminResult.NodeUnreachable
        if (outcome !is AdminResult.Success) Logger.w { "$operation was not applied: $outcome" }
        return outcome
    }

    /**
     * Starts [command] on [session]'s own SDK admin API, resolved for [session] at the handoff, without waiting for the
     * device's answer. Returns false without admitting when [session] no longer owns admission, when the admin cannot
     * be resolved, when the session expired before the undispatched start, or when the command is rejected before its
     * first suspension: the caller then records no local effect for the command.
     */
    fun launchOn(
        operation: String,
        session: RadioSessionContext,
        command: suspend AdminApi.() -> AdminResult<*>,
    ): Boolean {
        val scope = radio.sessionScope(session)
        val admin = scope?.let { radio.adminForSession(session) }
        if (scope == null || admin == null) return false
        var succeeded = false
        val job =
            scope.handledLaunch(start = CoroutineStart.UNDISPATCHED) {
                if (!isActive || !radio.isSessionActive(session)) return@handledLaunch
                val result = runCommand(admin, command)
                succeeded = result is AdminResult.Success
                if (!succeeded) Logger.w { "$operation was not applied: $result" }
            }
        // The SDK enqueues before suspending. Consult the result only for an already completed command.
        return !job.isCompleted || succeeded
    }

    /** Whether [session] still owns radio admission. */
    fun isSessionActive(session: RadioSessionContext): Boolean = radio.isSessionActive(session)

    /** The active session's SDK client, or null when no radio session is active. */
    fun activeClient(): RadioClient? = radio.activeSession.value?.let(radio::clientForSession)

    private fun requireAdmin(operation: String): AdminApi =
        radio.activeSession.value?.let(radio::adminForSession) ?: throw RadioRequestRejectedException(operation)

    private suspend fun <T> runCommand(admin: AdminApi, command: suspend AdminApi.() -> AdminResult<T>) = try {
        admin.command()
    } catch (e: MeshtasticException) {
        Logger.w(e) { "Admin command ended with the radio session" }
        AdminResult.NodeUnreachable
    }
}
