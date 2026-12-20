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
package org.meshtastic.core.takserver

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.TakCertificateMaterial
import org.meshtastic.core.repository.TakCertificateStore
import org.meshtastic.core.testing.support.runRealTimeTest
import java.net.BindException
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

class TAKServerCoordinatorTest {
    private companion object {
        val initial by lazy { TakCertificateGenerator.generate() }
        val replacement by lazy { TakCertificateGenerator.generate() }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dispatchers = CoroutineDispatchers(io = Dispatchers.IO, main = Dispatchers.IO, default = Dispatchers.IO)
    private var onSave: () -> Unit = {}
    private val manager =
        TakCertificateManager(
            object : TakCertificateStore {
                // Prepare the stored identity before the startup timeout, as on a provisioned install.
                private val saved = initial

                override fun load() = saved

                override fun save(material: TakCertificateMaterial) = onSave()

                override fun clear() = Unit
            },
            generate = { replacement },
        )
    private val cot = TAKServerJvm(dispatchers, manager, 0)
    private val marti = FakeMarti()
    private val server = TAKServerCoordinator(cot, dispatchers, manager, marti)
    private val app = TAKServerManagerImpl(server)

    private class FakeMarti : MartiTransport {
        var fail = false
        var throwOnClose = false
        var identity: TakCertificateManager.Loaded? = null
        var lost: () -> Unit = {}
        var starts = 0

        override fun start(
            identity: TakCertificateManager.Loaded,
            enabled: () -> Boolean,
            unavailable: () -> Unit,
        ): AutoCloseable {
            check(enabled())
            check(this.identity == null)
            if (fail) throw BindException()
            this.identity = identity
            starts++
            lost = unavailable
            return AutoCloseable {
                this.identity = null
                if (throwOnClose) throw java.io.IOException("close failed")
            }
        }
    }

    @AfterTest
    fun cleanup() {
        app.stop()
        scope.cancel()
    }

    private suspend fun awaitStartup() {
        app.start(scope)
        withTimeout(15000) { while (app.isStarting.value) delay(10) }
    }

    @Test
    fun managerTracksDegradationAndIgnoresRetiredCallbacks() = runRealTimeTest(2.minutes) {
        awaitStartup()
        assertTrue(app.isRunning.value)
        assertFalse(app.hasStartError.value)
        assertFalse(app.martiDegraded.value)
        val old = marti.lost
        assertTrue(marti.identity === manager.getOrCreate())
        server.certificates.regenerate().getOrThrow()
        assertTrue(marti.identity?.material === replacement)
        old()
        assertFalse(app.hasStartError.value)
        assertFalse(app.martiDegraded.value)
        marti.lost()
        assertFalse(app.hasStartError.value)
        assertTrue(app.martiDegraded.value)
        assertTrue(app.isRunning.value)
        server.start(scope).getOrThrow()
        assertFalse(app.hasStartError.value)
        assertFalse(app.martiDegraded.value)
        assertEquals(3, marti.starts)
        app.stop()
        assertFalse(app.isRunning.value)
        assertFalse(app.hasStartError.value)
        assertFalse(app.martiDegraded.value)
    }

    @Test
    fun failedMartiStartLeavesCotAvailableUntilRetry() = runRealTimeTest(2.minutes) {
        marti.fail = true
        awaitStartup()
        assertTrue(app.isRunning.value)
        assertFalse(app.hasStartError.value)
        assertTrue(app.martiDegraded.value)
        val port = checkNotNull(cot.boundPort)
        marti.fail = false
        server.start(scope).getOrThrow()
        assertEquals(port, cot.boundPort)
        assertEquals(1, marti.starts)
        assertFalse(app.hasStartError.value)
        assertFalse(app.martiDegraded.value)
    }

    @Test
    fun cotOnlyOwnerCanRotateWithoutAnHttpsAdapter() = runRealTimeTest(2.minutes) {
        val owner = TAKServerCoordinator(cot, dispatchers, manager)
        val state = TAKServerManagerImpl(owner)
        owner.start(scope).getOrThrow()
        owner.certificates.regenerate().getOrThrow()
        assertTrue(state.isRunning.value)
        assertFalse(state.hasStartError.value)
        assertTrue(manager.getOrCreate().material === replacement)
        owner.stop()
        assertFalse(state.isRunning.value)
    }

    @Test
    fun failedCotRestartClearsManagerStateAndSkipsMarti() = runRealTimeTest(2.minutes) {
        val loopback = InetAddress.getByName("127.0.0.1")
        val port = ServerSocket(0, 1, loopback).use { it.localPort }
        val fixed = TAKServerJvm(dispatchers, manager, port)
        val owner = TAKServerCoordinator(fixed, dispatchers, manager, marti)
        val state = TAKServerManagerImpl(owner)
        val conflict = ServerSocket()
        try {
            state.start(scope)
            withTimeout(15000) { while (state.isStarting.value) delay(10) }
            assertTrue(state.isRunning.value)
            onSave = {
                fixed.stop()
                conflict.bind(java.net.InetSocketAddress(loopback, port))
            }
            assertTrue(owner.certificates.regenerate().isFailure)
            assertFalse(state.isRunning.value)
            assertTrue(state.hasStartError.value)
            assertEquals(1, marti.starts)
            assertTrue(manager.getOrCreate().material === replacement)
            conflict.close()
            owner.start(scope).getOrThrow()
            assertTrue(state.isRunning.value)
            assertFalse(state.hasStartError.value)
            assertEquals(2, marti.starts)
        } finally {
            conflict.close()
            state.stop()
        }
    }

    @Test
    fun cancelledStartupDoesNotLatchManagerOrPreventReplacement() = runRealTimeTest(2.minutes) {
        val cancelled = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        cancelled.cancel()
        app.start(cancelled)
        withTimeout(5000) { while (app.isStarting.value) delay(10) }
        assertFalse(app.isRunning.value)
        awaitStartup()
        assertTrue(app.isRunning.value)
        assertFalse(app.hasStartError.value)
        assertFalse(app.martiDegraded.value)
    }

    @Test
    fun stopDuringCleanupRegistrationCanRetireBeforeLaunchCompletes() = runRealTimeTest(2.minutes) {
        val parent = SupervisorJob()
        var reads = 0
        val cancellingScope =
            object : CoroutineScope {
                override val coroutineContext: kotlin.coroutines.CoroutineContext
                    get() {
                        // Cancel between the initial activity check and the undispatched launch.
                        if (++reads == 2) {
                            parent.cancel()
                            val stopped = java.util.concurrent.CountDownLatch(1)
                            kotlin.concurrent.thread {
                                server.stop()
                                stopped.countDown()
                            }
                            assertTrue(stopped.await(5, java.util.concurrent.TimeUnit.SECONDS))
                        }
                        return parent + Dispatchers.IO
                    }
            }
        assertTrue(server.start(cancellingScope).isFailure)
        parent.join()
        awaitStartup()
        assertTrue(app.isRunning.value)
        assertEquals(1, marti.starts)
    }

    @Test
    fun restartAfterFailedPersistenceReusesCachedIdentityForMarti() = runRealTimeTest(2.minutes) {
        awaitStartup()
        val original = manager.getOrCreate()
        onSave = { throw java.io.IOException("store unavailable") }
        assertTrue(server.certificates.regenerate().isFailure)
        assertTrue(app.martiDegraded.value)
        app.stop()
        awaitStartup()
        assertTrue(app.isRunning.value)
        assertFalse(app.martiDegraded.value)
        assertTrue(marti.identity === original)
        assertEquals(2, marti.starts)
    }

    @Test
    fun failedPersistenceRetainsCotAndReportsDegradedUntilSuccessfulRotation() = runRealTimeTest(2.minutes) {
        awaitStartup()
        val first = cot.boundPort
        onSave = { throw java.io.IOException("store unavailable") }
        assertTrue(server.certificates.regenerate().isFailure)
        assertEquals(first, cot.boundPort)
        assertTrue(app.isRunning.value)
        assertFalse(app.hasStartError.value)
        assertTrue(app.martiDegraded.value)
        assertEquals(null, marti.identity)
        onSave = {}
        server.certificates.regenerate().getOrThrow()
        assertTrue(app.isRunning.value)
        assertFalse(app.hasStartError.value)
        assertFalse(app.martiDegraded.value)
        assertTrue(marti.identity?.material === replacement)
    }

    @Test
    fun throwingMartiCloseStillReleasesCotAndPermitsRestart() = runRealTimeTest(2.minutes) {
        marti.throwOnClose = true
        awaitStartup()
        val port = checkNotNull(cot.boundPort)
        val retired = marti.lost
        app.stop()
        withTimeout(5000) { while (cot.boundPort != null) delay(10) }
        assertFalse(app.isRunning.value)
        assertEquals(null, marti.identity)
        ServerSocket(port, 1, InetAddress.getByName("127.0.0.1")).use { assertTrue(it.isBound) }
        marti.throwOnClose = false
        awaitStartup()
        retired()
        assertTrue(app.isRunning.value)
        assertFalse(app.martiDegraded.value)
        assertEquals(2, marti.starts)
    }
}
