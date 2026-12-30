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
package org.meshtastic.core.testing.admin

import org.meshtastic.core.model.Position
import org.meshtastic.core.repository.AdminController
import org.meshtastic.core.repository.AdminEditScope
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.proto.Channel
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceConnectionStatus
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.HamParameters
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.SharedContact
import org.meshtastic.proto.User
import org.meshtastic.sdk.AdminResult
import kotlin.reflect.KFunction

/**
 * A test double for [AdminController]. Every call is recorded in [calls] before it is answered; the `on*` hooks answer
 * the requests tests care about, and every other request-and-reply answers [AdminResult.Timeout] so only a caller's own
 * deadline ends it.
 */
@Suppress("TooManyFunctions")
class FakeAdminController : AdminController {
    /** One call: the [AdminController] member's name and its arguments in declaration order. */
    data class Call(val name: String, val args: List<Any?>)

    val calls = mutableListOf<Call>()

    /** The arguments of every call to [function], in call order: `callsTo(AdminController::setOwner)`. */
    fun callsTo(function: KFunction<*>): List<List<Any?>> = calls.filter { it.name == function.name }.map { it.args }

    var onSetLocalConfigOn: suspend (RadioSessionContext, Config) -> AdminResult<Unit> = { _, _ -> AdminResult.Timeout }
    var onSetOwner: suspend (Int, User) -> AdminResult<Unit> = { _, _ -> AdminResult.Timeout }
    var onSetHamMode: suspend (Int, HamParameters) -> AdminResult<Unit> = { _, _ -> AdminResult.Timeout }
    var onSetConfig: suspend (Int, Config) -> AdminResult<Unit> = { _, _ -> AdminResult.Timeout }
    var onSetModuleConfig: suspend (Int, ModuleConfig) -> AdminResult<Unit> = { _, _ -> AdminResult.Timeout }
    var onSetRemoteChannel: suspend (Int, Channel) -> AdminResult<Unit> = { _, _ -> AdminResult.Timeout }
    var onGetDeviceMetadata: suspend (Int) -> AdminResult<DeviceMetadata> = { AdminResult.Timeout }
    var onGetOwner: suspend (Int) -> AdminResult<User> = { AdminResult.Timeout }
    var onGetConfig: suspend (Int, Int) -> AdminResult<Config> = { _, _ -> AdminResult.Timeout }
    var onGetModuleConfig: suspend (Int, Int) -> AdminResult<ModuleConfig> = { _, _ -> AdminResult.Timeout }
    var onGetChannel: suspend (Int, Int) -> AdminResult<Channel> = { _, _ -> AdminResult.Timeout }
    var onGetRingtone: suspend (Int) -> AdminResult<String> = { AdminResult.Timeout }
    var onGetCannedMessages: suspend (Int) -> AdminResult<String> = { AdminResult.Timeout }
    var onGetDeviceConnectionStatus: suspend (Int) -> AdminResult<DeviceConnectionStatus> = { AdminResult.Timeout }

    private fun record(name: String, vararg args: Any?) {
        calls += Call(name, args.toList())
    }

    override suspend fun setLocalConfig(config: Config) = record("setLocalConfig", config)

    override suspend fun setLocalConfigOn(session: RadioSessionContext, config: Config): AdminResult<Unit> {
        record("setLocalConfigOn", session, config)
        return onSetLocalConfigOn(session, config)
    }

    override suspend fun setLocalChannel(channel: Channel) = record("setLocalChannel", channel)

    override fun setDisplayMirror(enabled: Boolean) = record("setDisplayMirror", enabled)

    override fun requestDisplayFrame() = record("requestDisplayFrame")

    override fun sendInputEvent(eventCode: Int, kbChar: Int, touchX: Int, touchY: Int) =
        record("sendInputEvent", eventCode, kbChar, touchX, touchY)

    override suspend fun setOwner(destNum: Int, user: User): AdminResult<Unit> {
        record("setOwner", destNum, user)
        return onSetOwner(destNum, user)
    }

    override suspend fun setHamMode(destNum: Int, hamParameters: HamParameters): AdminResult<Unit> {
        record("setHamMode", destNum, hamParameters)
        return onSetHamMode(destNum, hamParameters)
    }

    override suspend fun setConfig(destNum: Int, config: Config): AdminResult<Unit> {
        record("setConfig", destNum, config)
        return onSetConfig(destNum, config)
    }

    override suspend fun setModuleConfig(destNum: Int, config: ModuleConfig): AdminResult<Unit> {
        record("setModuleConfig", destNum, config)
        return onSetModuleConfig(destNum, config)
    }

    override suspend fun setRemoteChannel(destNum: Int, channel: Channel): AdminResult<Unit> {
        record("setRemoteChannel", destNum, channel)
        return onSetRemoteChannel(destNum, channel)
    }

    override suspend fun setFixedPosition(destNum: Int, position: Position) =
        record("setFixedPosition", destNum, position)

    override suspend fun setRingtone(destNum: Int, ringtone: String) = record("setRingtone", destNum, ringtone)

    override suspend fun playRingtone(destNum: Int) = record("playRingtone", destNum)

    override suspend fun setCannedMessages(destNum: Int, messages: String) =
        record("setCannedMessages", destNum, messages)

    override suspend fun setTime(destNum: Int): AdminResult<Unit> {
        record("setTime", destNum)
        return AdminResult.Timeout
    }

    override suspend fun addRemoteContact(destNum: Int, contact: SharedContact): Boolean {
        record("addRemoteContact", destNum, contact)
        return false
    }

    override suspend fun setRemoteFavorite(destNum: Int, nodeNum: Int, favorite: Boolean): Boolean {
        record("setRemoteFavorite", destNum, nodeNum, favorite)
        return false
    }

    override suspend fun setRemoteIgnored(destNum: Int, nodeNum: Int, ignored: Boolean): Boolean {
        record("setRemoteIgnored", destNum, nodeNum, ignored)
        return false
    }

    override suspend fun removeRemoteNode(destNum: Int, nodeNum: Int): Boolean {
        record("removeRemoteNode", destNum, nodeNum)
        return false
    }

    override suspend fun getDeviceMetadata(destNum: Int): AdminResult<DeviceMetadata> {
        record("getDeviceMetadata", destNum)
        return onGetDeviceMetadata(destNum)
    }

    override suspend fun getOwner(destNum: Int): AdminResult<User> {
        record("getOwner", destNum)
        return onGetOwner(destNum)
    }

    override suspend fun getConfig(destNum: Int, configType: Int): AdminResult<Config> {
        record("getConfig", destNum, configType)
        return onGetConfig(destNum, configType)
    }

    override suspend fun getModuleConfig(destNum: Int, moduleConfigType: Int): AdminResult<ModuleConfig> {
        record("getModuleConfig", destNum, moduleConfigType)
        return onGetModuleConfig(destNum, moduleConfigType)
    }

    override suspend fun getChannel(destNum: Int, index: Int): AdminResult<Channel> {
        record("getChannel", destNum, index)
        return onGetChannel(destNum, index)
    }

    override suspend fun getRingtone(destNum: Int): AdminResult<String> {
        record("getRingtone", destNum)
        return onGetRingtone(destNum)
    }

    override suspend fun getCannedMessages(destNum: Int): AdminResult<String> {
        record("getCannedMessages", destNum)
        return onGetCannedMessages(destNum)
    }

    override suspend fun getDeviceConnectionStatus(destNum: Int): AdminResult<DeviceConnectionStatus> {
        record("getDeviceConnectionStatus", destNum)
        return onGetDeviceConnectionStatus(destNum)
    }

    override suspend fun reboot(destNum: Int): AdminResult<Unit> {
        record("reboot", destNum)
        return AdminResult.Timeout
    }

    override suspend fun rebootToDfu(nodeNum: Int): AdminResult<Unit> {
        record("rebootToDfu", nodeNum)
        return AdminResult.Timeout
    }

    override suspend fun requestRebootOta(destNum: Int, mode: Int, hash: ByteArray?) =
        record("requestRebootOta", destNum, mode, hash)

    override suspend fun shutdown(destNum: Int): AdminResult<Unit> {
        record("shutdown", destNum)
        return AdminResult.Timeout
    }

    override suspend fun factoryReset(destNum: Int): AdminResult<Unit> {
        record("factoryReset", destNum)
        return AdminResult.Timeout
    }

    override suspend fun factoryResetOn(session: RadioSessionContext, destNum: Int): AdminResult<Unit> {
        record("factoryResetOn", session, destNum)
        return AdminResult.Timeout
    }

    override suspend fun nodedbReset(destNum: Int, preserveFavorites: Boolean): AdminResult<Unit> {
        record("nodedbReset", destNum, preserveFavorites)
        return AdminResult.Timeout
    }

    override suspend fun editSettings(destNum: Int, block: suspend AdminEditScope.() -> Unit) =
        record("editSettings", destNum)

    override suspend fun editLocalSettings(block: suspend AdminEditScope.() -> Unit) = record("editLocalSettings")
}
