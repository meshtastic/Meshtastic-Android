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
package org.meshtastic.feature.settings.radio

import androidx.compose.material3.SnackbarDuration
import org.meshtastic.core.domain.usecase.settings.AdminActionsUseCase
import org.meshtastic.core.domain.usecase.settings.ImportSecurityConfigUseCase
import org.meshtastic.core.domain.usecase.settings.InstallProfileUseCase
import org.meshtastic.core.repository.StoredSecurityKeys
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.core.ui.util.SnackbarManager
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceProfile
import org.meshtastic.proto.User
import org.meshtastic.sdk.AdminResult
import kotlin.reflect.KFunction

/** Answers each admin action with [AdminResult.Timeout] unless a test sets its `on*` hook; records every call. */
class FakeAdminActionsUseCase : AdminActionsUseCase(FakeRadioController(), FakeNodeRepository()) {
    data class Call(val name: String, val args: List<Any?>)

    val calls = mutableListOf<Call>()

    fun callsTo(function: KFunction<*>): List<List<Any?>> = calls.filter { it.name == function.name }.map { it.args }

    var onReboot: suspend (Int) -> AdminResult<Unit> = { AdminResult.Timeout }
    var onRebootToDfu: suspend (Int) -> AdminResult<Unit> = { AdminResult.Timeout }
    var onShutdown: suspend (Int) -> AdminResult<Unit> = { AdminResult.Timeout }
    var onFactoryReset: suspend (Int, Boolean) -> AdminResult<Unit> = { _, _ -> AdminResult.Timeout }
    var onSetTime: suspend (Int) -> AdminResult<Unit> = { AdminResult.Timeout }
    var onNodedbReset: suspend (Int, Boolean, Boolean) -> AdminResult<Unit> = { _, _, _ -> AdminResult.Timeout }

    override suspend fun reboot(destNum: Int): AdminResult<Unit> {
        calls += Call("reboot", listOf(destNum))
        return onReboot(destNum)
    }

    override suspend fun rebootToDfu(destNum: Int): AdminResult<Unit> {
        calls += Call("rebootToDfu", listOf(destNum))
        return onRebootToDfu(destNum)
    }

    override suspend fun shutdown(destNum: Int): AdminResult<Unit> {
        calls += Call("shutdown", listOf(destNum))
        return onShutdown(destNum)
    }

    override suspend fun factoryReset(destNum: Int, isLocal: Boolean): AdminResult<Unit> {
        calls += Call("factoryReset", listOf(destNum, isLocal))
        return onFactoryReset(destNum, isLocal)
    }

    override suspend fun setTime(destNum: Int): AdminResult<Unit> {
        calls += Call("setTime", listOf(destNum))
        return onSetTime(destNum)
    }

    override suspend fun nodedbReset(destNum: Int, preserveFavorites: Boolean, isLocal: Boolean): AdminResult<Unit> {
        calls += Call("nodedbReset", listOf(destNum, preserveFavorites, isLocal))
        return onNodedbReset(destNum, preserveFavorites, isLocal)
    }
}

/** Decodes only the keys a test seeded with [answers]; anything else is a failure. */
class FakeImportSecurityConfigUseCase : ImportSecurityConfigUseCase() {
    val answers = mutableMapOf<StoredSecurityKeys, Result<Config.SecurityConfig>>()

    override fun invoke(stored: StoredSecurityKeys): Result<Config.SecurityConfig> =
        answers[stored] ?: Result.failure(IllegalStateException("no answer seeded for $stored"))
}

/** Records each install; [onInvoke] may suspend or throw. */
class FakeInstallProfileUseCase : InstallProfileUseCase(FakeRadioController(), FakeRadioConfigRepository()) {
    data class Install(
        val destNum: Int,
        val profile: DeviceProfile,
        val currentUser: User?,
        val currentLoraConfig: Config.LoRaConfig?,
        val isLocal: Boolean,
    )

    val installs = mutableListOf<Install>()
    var onInvoke: suspend () -> Unit = {}

    override suspend fun invoke(
        destNum: Int,
        profile: DeviceProfile,
        currentUser: User?,
        currentLoraConfig: Config.LoRaConfig?,
        isLocal: Boolean,
    ) {
        installs += Install(destNum, profile, currentUser, currentLoraConfig, isLocal)
        onInvoke()
    }
}

/** Keeps each snackbar in [shown] instead of queueing it for a host; [onShown] runs after each is recorded. */
class RecordingSnackbarManager : SnackbarManager() {
    val shown = mutableListOf<SnackbarEvent>()
    var onShown: () -> Unit = {}

    override fun showSnackbar(
        message: String,
        actionLabel: String?,
        withDismissAction: Boolean,
        duration: SnackbarDuration,
        onAction: (() -> Unit)?,
    ) {
        shown += SnackbarEvent(message, actionLabel, withDismissAction, duration, onAction)
        onShown()
    }
}
