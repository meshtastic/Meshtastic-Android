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
package org.meshtastic.app.ai.appfunctions

import android.content.Context
import androidx.appfunctions.AppFunctionException
import androidx.appfunctions.AppFunctionManager
import androidx.appfunctions.AppFunctionName
import co.touchlab.kermit.Logger

/**
 * Seam over [AppFunctionManager] covering the three operations [AppFunctionStateSync] uses: checking availability,
 * reading current enabled states, and writing an enabled/disabled state.
 */
interface AppFunctionManagerClient {
    /** True when [AppFunctionManager.getInstance] returns a platform manager on this device. */
    val isAvailable: Boolean

    /**
     * Current system enabled state keyed by function identifier, or null when the state cannot be read (signaling that
     * every toggle should be written).
     */
    suspend fun getAppFunctionStates(functionIds: List<String>): Map<String, Boolean>?

    /**
     * Applies [state] ([AppFunctionManager.APP_FUNCTION_STATE_ENABLED] or
     * [AppFunctionManager.APP_FUNCTION_STATE_DISABLED]) for [functionId].
     */
    suspend fun setAppFunctionEnabled(functionId: String, state: Int)
}

internal class PlatformAppFunctionManagerClient(private val context: Context) : AppFunctionManagerClient {
    override val isAvailable: Boolean
        get() = AppFunctionManager.getInstance(context) != null

    override suspend fun getAppFunctionStates(functionIds: List<String>): Map<String, Boolean>? {
        val manager = AppFunctionManager.getInstance(context) ?: return null
        return try {
            manager.getAppFunctionStates(functionIds.map { AppFunctionName(context.packageName, it) }).associate {
                it.functionName.functionIdentifier to it.isEnabled
            }
        } catch (e: AppFunctionException) {
            Logger.d(e) { "AppFunction states unreadable; writing all toggles" }
            null
        }
    }

    override suspend fun setAppFunctionEnabled(functionId: String, state: Int) {
        AppFunctionManager.getInstance(context)?.setAppFunctionEnabled(functionId, state)
    }
}
