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
package org.meshtastic.feature.settings.tak

import androidx.lifecycle.ViewModel
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.StateFlow
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.repository.TakPrefs
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.getStringSuspend
import org.meshtastic.core.resources.tak_server_export_failed
import org.meshtastic.core.resources.tak_server_regenerate_certs_done
import org.meshtastic.core.resources.tak_server_regenerate_certs_failed
import org.meshtastic.core.takserver.TAKDataPackageGenerator
import org.meshtastic.core.takserver.TAKServerManager
import org.meshtastic.core.takserver.TakCertificateProvider
import org.meshtastic.core.takserver.TakTestResult
import org.meshtastic.core.ui.util.SnackbarManager
import org.meshtastic.core.ui.viewmodel.safeLaunch
import org.meshtastic.core.ui.viewmodel.stateInWhileSubscribed
import org.meshtastic.feature.settings.radio.component.handleTakPermissionResult
import org.meshtastic.proto.ChannelSet

/** State and actions behind the Settings → Advanced TAK server screen. */
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
@Inject
class TakServerViewModel(
    private val takPrefs: TakPrefs,
    private val takServerManager: TAKServerManager,
    private val takCertificates: TakCertificateProvider,
    private val snackbarManager: SnackbarManager,
    nodeRepository: NodeRepository,
    radioConfigRepository: RadioConfigRepository,
    private val testHarness: TakMeshTestHarness,
) : ViewModel() {

    val isTakServerEnabled: StateFlow<Boolean> = takPrefs.isTakServerEnabled
    val isMeshToCotEnabled: StateFlow<Boolean> = takPrefs.isMeshToCotEnabled
    val takServerChannel: StateFlow<Int> = takPrefs.takServerChannel

    val isSupported: Boolean
        get() = takServerManager.isSupported

    val isRunning: StateFlow<Boolean> = takServerManager.isRunning
    val isStarting: StateFlow<Boolean> = takServerManager.isStarting
    val connectionCount: StateFlow<Int> = takServerManager.connectionCount
    val rejectedConnectionCount: StateFlow<Int> = takServerManager.rejectedConnectionCount
    val hasStartError: StateFlow<Boolean> = takServerManager.hasStartError

    val myNodeInfo = nodeRepository.myNodeInfo

    val channelSet: StateFlow<ChannelSet> =
        radioConfigRepository.channelSetFlow.stateInWhileSubscribed(initialValue = ChannelSet.Builder().build())

    val isDebug: Boolean
        get() = testHarness.isDebug

    val testResults: StateFlow<List<TakTestResult>>
        get() = testHarness.runner.results

    val isTestRunning: StateFlow<Boolean>
        get() = testHarness.runner.isRunning

    val currentTestFixture: StateFlow<String?>
        get() = testHarness.runner.currentFixture

    fun setTakServerEnabled(enabled: Boolean) = takPrefs.setTakServerEnabled(enabled)

    fun setMeshToCotEnabled(enabled: Boolean) = takPrefs.setMeshToCotEnabled(enabled)

    fun setTakServerChannel(index: Int) = takPrefs.setTakServerChannel(index)

    fun onPermissionResult(granted: Boolean) =
        handleTakPermissionResult(granted, isTakServerEnabled.value, takPrefs)

    fun regenerateCertificates() {
        safeLaunch(tag = "TakServerViewModel") {
            val result = takCertificates.regenerate()
            snackbarManager.showSnackbar(
                getStringSuspend(
                    if (result.isSuccess) {
                        Res.string.tak_server_regenerate_certs_done
                    } else {
                        Res.string.tak_server_regenerate_certs_failed
                    },
                ),
            )
        }
    }

    /**
     * The data package zip, or null when this install's credentials are unavailable: the server only accepts this
     * install's client certificate, so a package without them could never connect.
     */
    suspend fun dataPackage(): ByteArray? =
        takCertificates.dataPackageCredentials()?.let { TAKDataPackageGenerator.generateDataPackage(it) }

    suspend fun onExportResult(exported: Boolean) {
        if (!exported) snackbarManager.showSnackbar(getStringSuspend(Res.string.tak_server_export_failed))
    }

    fun runMeshTests() {
        safeLaunch(tag = "TakServerViewModel") { testHarness.runner.runAll() }
    }
}
