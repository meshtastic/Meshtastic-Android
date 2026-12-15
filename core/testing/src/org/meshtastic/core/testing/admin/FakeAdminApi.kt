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

import org.meshtastic.proto.AdminMessage
import org.meshtastic.proto.Channel
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceConnectionStatus
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.DeviceUIConfig
import org.meshtastic.proto.HamParameters
import org.meshtastic.proto.KeyVerificationAdmin
import org.meshtastic.proto.LockdownAuth
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.NodeRemoteHardwarePinsResponse
import org.meshtastic.proto.Position
import org.meshtastic.proto.SensorConfig
import org.meshtastic.proto.SharedContact
import org.meshtastic.proto.User
import org.meshtastic.sdk.AdminApi
import org.meshtastic.sdk.AdminBatchScope
import org.meshtastic.sdk.AdminEdit
import org.meshtastic.sdk.AdminResult
import org.meshtastic.sdk.ChannelIndex
import org.meshtastic.sdk.NodeId
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * An [AdminApi] that records each call by name in [calls] and answers every write with [writeResult]. Reads other than
 * [getDeviceMetadata] answer [AdminResult.Timeout]. [forNode] returns this fake and records the node in
 * [forNodeRequests]; subclasses override the calls they need to observe or hold open.
 */
@Suppress("TooManyFunctions")
open class FakeAdminApi : AdminApi {
    val calls = mutableListOf<String>()
    val forNodeRequests = mutableListOf<NodeId>()

    var writeResult: AdminResult<Unit> = AdminResult.Success(Unit)
    var deviceMetadataAnswer: suspend () -> AdminResult<DeviceMetadata> = { AdminResult.Timeout }

    fun callCount(name: String): Int = calls.count { it == name }

    private fun write(name: String): AdminResult<Unit> {
        calls += name
        return writeResult
    }

    private fun <T> read(name: String): AdminResult<T> {
        calls += name
        return AdminResult.Timeout
    }

    override fun forNode(dest: NodeId): AdminApi {
        forNodeRequests += dest
        return this
    }

    override fun withRpcTimeout(timeout: Duration): AdminApi = this

    override suspend fun getDeviceMetadata(): AdminResult<DeviceMetadata> {
        calls += "getDeviceMetadata"
        return deviceMetadataAnswer()
    }

    override suspend fun getConfig(type: AdminMessage.ConfigType): AdminResult<Config> = read("getConfig")

    override suspend fun setConfig(config: Config): AdminResult<Unit> = write("setConfig")

    override suspend fun getModuleConfig(type: AdminMessage.ModuleConfigType): AdminResult<ModuleConfig> =
        read("getModuleConfig")

    override suspend fun setModuleConfig(config: ModuleConfig): AdminResult<Unit> = write("setModuleConfig")

    override suspend fun getOwner(): AdminResult<User> = read("getOwner")

    override suspend fun setOwner(user: User): AdminResult<Unit> = write("setOwner")

    override suspend fun getChannel(index: ChannelIndex): AdminResult<Channel> = read("getChannel")

    override suspend fun setChannel(channel: Channel): AdminResult<Unit> = write("setChannel")

    override suspend fun listChannels(): AdminResult<List<Channel>> = read("listChannels")

    override suspend fun setFavorite(node: NodeId, favorite: Boolean): AdminResult<Unit> = write("setFavorite")

    override suspend fun setIgnored(node: NodeId, ignored: Boolean): AdminResult<Unit> = write("setIgnored")

    override suspend fun toggleMuted(node: NodeId): AdminResult<Unit> = write("toggleMuted")

    override suspend fun setFixedPosition(position: Position): AdminResult<Unit> = write("setFixedPosition")

    override suspend fun removeFixedPosition(): AdminResult<Unit> = write("removeFixedPosition")

    override suspend fun getUIConfig(): AdminResult<DeviceUIConfig> = read("getUIConfig")

    override suspend fun storeUIConfig(config: DeviceUIConfig): AdminResult<Unit> = write("storeUIConfig")

    override suspend fun getCannedMessages(): AdminResult<String> = read("getCannedMessages")

    override suspend fun setCannedMessages(messages: String): AdminResult<Unit> = write("setCannedMessages")

    override suspend fun getRingtone(): AdminResult<String> = read("getRingtone")

    override suspend fun setRingtone(rtttl: String): AdminResult<Unit> = write("setRingtone")

    override suspend fun playRingtone(): AdminResult<Unit> = write("playRingtone")

    override suspend fun getDeviceConnectionStatus(): AdminResult<DeviceConnectionStatus> =
        read("getDeviceConnectionStatus")

    override suspend fun getRemoteHardwarePins(): AdminResult<NodeRemoteHardwarePinsResponse> =
        read("getRemoteHardwarePins")

    override suspend fun setHamMode(params: HamParameters): AdminResult<Unit> = write("setHamMode")

    override suspend fun enterDfuMode(): AdminResult<Unit> = write("enterDfuMode")

    override suspend fun deleteFile(path: String): AdminResult<Unit> = write("deleteFile")

    override suspend fun backupPreferences(location: AdminMessage.BackupLocation): AdminResult<Unit> =
        write("backupPreferences")

    override suspend fun restorePreferences(location: AdminMessage.BackupLocation): AdminResult<Unit> =
        write("restorePreferences")

    override suspend fun removeBackupPreferences(location: AdminMessage.BackupLocation): AdminResult<Unit> =
        write("removeBackupPreferences")

    override suspend fun removeNode(node: NodeId): AdminResult<Unit> = write("removeNode")

    override suspend fun setScale(scale: Int): AdminResult<Unit> = write("setScale")

    override suspend fun sendInputEvent(event: AdminMessage.InputEvent): AdminResult<Unit> = write("sendInputEvent")

    override suspend fun setDisplayMirror(enabled: Boolean): AdminResult<Unit> = write("setDisplayMirror")

    override suspend fun requestDisplayFrame(): AdminResult<Unit> = write("requestDisplayFrame")

    override suspend fun addContact(contact: SharedContact): AdminResult<Unit> = write("addContact")

    override suspend fun keyVerification(verification: KeyVerificationAdmin): AdminResult<Unit> =
        write("keyVerification")

    override suspend fun lockdown(auth: LockdownAuth): AdminResult<Unit> = write("lockdown")

    override suspend fun rebootOta(after: Duration): AdminResult<Unit> = write("rebootOta")

    override suspend fun otaRequest(event: AdminMessage.OTAEvent): AdminResult<Unit> = write("otaRequest")

    override suspend fun setSensorConfig(config: SensorConfig): AdminResult<Unit> = write("setSensorConfig")

    override suspend fun exitSimulator(): AdminResult<Unit> = write("exitSimulator")

    override suspend fun reboot(after: Duration): AdminResult<Unit> = write("reboot")

    override suspend fun shutdown(after: Duration): AdminResult<Unit> = write("shutdown")

    override suspend fun factoryReset(preserveBleBonds: Boolean): AdminResult<Unit> = write("factoryReset")

    override suspend fun nodeDbReset(preserveFavorites: Boolean): AdminResult<Unit> = write("nodeDbReset")

    override suspend fun setTimeOnly(unixTime: Int): AdminResult<Unit> = write("setTimeOnly")

    override suspend fun setTime(at: Instant?): AdminResult<Unit> = write("setTime")

    override suspend fun <T> editSettings(block: suspend AdminEdit.() -> T): AdminResult<T> = read("editSettings")

    override suspend fun <T> batch(block: suspend AdminBatchScope.() -> T): T =
        error("FakeAdminApi does not run batch blocks")
}
