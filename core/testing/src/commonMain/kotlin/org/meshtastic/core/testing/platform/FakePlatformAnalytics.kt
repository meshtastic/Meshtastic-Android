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
package org.meshtastic.core.testing.platform

import org.meshtastic.core.repository.DataPair
import org.meshtastic.core.repository.PlatformAnalytics
import org.meshtastic.core.testing.support.BaseFake

/** Recording [PlatformAnalytics] for tests: every call is kept in order; nothing is sent anywhere. */
class FakePlatformAnalytics :
    BaseFake(),
    PlatformAnalytics {

    /** One [trackConnect] call. */
    data class Connect(
        val firmwareVersion: String?,
        val transportType: String?,
        val hardwareModel: String?,
        val nodes: Int,
        val connectionRestored: Boolean,
    )

    /** One [trackLog] call. */
    data class Log(val message: String, val warning: Boolean, val attributes: Map<String, Any>)

    /** Every [track] call as the event name and its properties by name. */
    val events = mutableListOf<Pair<String, Map<String, Any>>>()

    /** Every [trackAction] call as the action name and its attributes. */
    val actions = mutableListOf<Pair<String, Map<String, Any>>>()

    /** Every [setDeviceAttributes] call as the firmware version and model. */
    val deviceAttributes = mutableListOf<Pair<String, String>>()

    /** Every [trackConnect] call, in order. */
    val connects = mutableListOf<Connect>()

    /** Every [trackLog] call, in order. */
    val logs = mutableListOf<Log>()

    /** Every [startScreenView] call as the key and view name. */
    val startedScreenViews = mutableListOf<Pair<String, String>>()

    /** Every key passed to [stopScreenView]. */
    val stoppedScreenViews = mutableListOf<String>()

    /** The attributes of the one [trackAction] call named [name]; fails when there are none or several. */
    fun action(name: String): Map<String, Any> = actions.single { it.first == name }.second

    /** The names of the [trackAction] calls whose name is in [names], in call order. */
    fun named(vararg names: String): List<String> = actions.map { it.first }.filter { it in names }

    override var isPlatformServicesAvailable: Boolean = false

    init {
        registerResetAction {
            events.clear()
            actions.clear()
            deviceAttributes.clear()
            connects.clear()
            logs.clear()
            startedScreenViews.clear()
            stoppedScreenViews.clear()
            isPlatformServicesAvailable = false
        }
    }

    override fun track(event: String, vararg properties: DataPair) {
        events += event to properties.associate { it.name to it.value }
    }

    override fun setDeviceAttributes(firmwareVersion: String, model: String) {
        deviceAttributes += firmwareVersion to model
    }

    override fun trackConnect(
        firmwareVersion: String?,
        transportType: String?,
        hardwareModel: String?,
        nodes: Int,
        connectionRestored: Boolean,
    ) {
        connects += Connect(firmwareVersion, transportType, hardwareModel, nodes, connectionRestored)
    }

    override fun trackAction(name: String, attributes: Map<String, Any>) {
        actions += name to attributes
    }

    override fun trackLog(message: String, warning: Boolean, attributes: Map<String, Any>) {
        logs += Log(message, warning, attributes)
    }

    override fun startScreenView(key: String, name: String) {
        startedScreenViews += key to name
    }

    override fun stopScreenView(key: String) {
        stoppedScreenViews += key
    }
}
