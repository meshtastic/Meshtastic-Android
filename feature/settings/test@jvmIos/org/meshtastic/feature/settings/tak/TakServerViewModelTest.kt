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

import androidx.compose.material3.SnackbarDuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.getStringSuspend
import org.meshtastic.core.resources.tak_server_regenerate_certs_done
import org.meshtastic.core.resources.tak_server_regenerate_certs_failed
import org.meshtastic.core.takserver.CoTMessage
import org.meshtastic.core.takserver.InboundCoTMessage
import org.meshtastic.core.takserver.TAKMeshIntegration
import org.meshtastic.core.takserver.TAKServerManager
import org.meshtastic.core.takserver.TakCertificateProvider
import org.meshtastic.core.takserver.TakDataPackageCredentials
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.platform.FakeBuildConfigProvider
import org.meshtastic.core.testing.prefs.FakeTakPrefs
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.ui.util.SnackbarManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private class ScriptedTakCertificateProvider(
    private val regenerateResult: Result<Unit>,
    private val credentials: TakDataPackageCredentials? = null,
) : TakCertificateProvider {
    override suspend fun dataPackageCredentials(): TakDataPackageCredentials? = credentials

    override suspend fun regenerate(): Result<Unit> = regenerateResult
}

private class IdleTakServerManager : TAKServerManager {
    override val isSupported = false
    override val isRunning: StateFlow<Boolean> = MutableStateFlow(false)
    override val isStarting: StateFlow<Boolean> = MutableStateFlow(false)
    override val connectionCount: StateFlow<Int> = MutableStateFlow(0)
    override val rejectedConnectionCount: StateFlow<Int> = MutableStateFlow(0)
    override val martiDegraded: StateFlow<Boolean> = MutableStateFlow(false)
    override val hasStartError: StateFlow<Boolean> = MutableStateFlow(false)
    override val inboundMessages: SharedFlow<InboundCoTMessage> = MutableSharedFlow()
    override val clientConnected: SharedFlow<Unit> = MutableSharedFlow()

    override fun start(scope: CoroutineScope) = Unit

    override fun stop() = Unit

    override fun broadcast(cotMessage: CoTMessage) = Unit

    override fun broadcastRawXml(xml: String) = Unit
}

private class CapturingSnackbarManager : SnackbarManager() {
    val messages = mutableListOf<String>()

    override fun showSnackbar(
        message: String,
        actionLabel: String?,
        withDismissAction: Boolean,
        duration: SnackbarDuration,
        onAction: (() -> Unit)?,
    ) {
        messages += message
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class TakServerViewModelTest {

    private val snackbarManager = CapturingSnackbarManager()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(certificates: TakCertificateProvider): TakServerViewModel = TakServerViewModel(
        takPrefs = FakeTakPrefs(),
        takServerManager = IdleTakServerManager(),
        takCertificates = certificates,
        snackbarManager = snackbarManager,
        nodeRepository = FakeNodeRepository(),
        radioConfigRepository = FakeRadioConfigRepository(),
        testHarness =
        TakMeshTestHarness(
            FakeBuildConfigProvider(),
            lazy<TAKMeshIntegration> { error("mesh self-test unused") },
        ),
    )

    @Test
    fun `failed regeneration shows the failure snackbar and not the done one`() = runTest {
        val viewModel = viewModel(ScriptedTakCertificateProvider(Result.failure(IllegalStateException("no keystore"))))

        viewModel.regenerateCertificates()

        val failed = getStringSuspend(Res.string.tak_server_regenerate_certs_failed)
        assertEquals(listOf(failed), snackbarManager.messages)
        val done = getStringSuspend(Res.string.tak_server_regenerate_certs_done)
        assertNotEquals(done, snackbarManager.messages.single())
    }

    @Test
    fun `missing credentials produce no data package`() = runTest {
        val viewModel = viewModel(ScriptedTakCertificateProvider(Result.success(Unit), credentials = null))

        assertNull(viewModel.dataPackage())
    }

    @Test
    fun `available credentials produce a data package`() = runTest {
        val credentials = TakDataPackageCredentials(byteArrayOf(1), byteArrayOf(2), password = "secret")
        val viewModel = viewModel(ScriptedTakCertificateProvider(Result.success(Unit), credentials))

        assertNotNull(viewModel.dataPackage())
    }
}
