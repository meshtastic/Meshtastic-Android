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

import android.content.Intent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.MeshPrefs
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.boot_reconnect_blocked_title
import org.meshtastic.core.testing.platform.FakeMeshNotificationManager
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BootCompleteHandlerTest {
    private val notifications = FakeMeshNotificationManager()
    private var starts = 0
    private var begun = 0
    private var finished = 0

    @Test
    fun `persisted selected address starts service exactly once after load`() = runTest {
        val persistedAddress = CompletableDeferred<String?>()
        val handler = handler(DeferredMeshPrefs { persistedAddress.await() }, StandardTestDispatcher(testScheduler))

        handler.boot()
        runCurrent()
        assertEquals(0, finished)
        assertEquals(0, starts)

        persistedAddress.complete("xAA:BB:CC:DD:EE:FF")
        runCurrent()

        assertEquals(1, finished)
        assertEquals(1, starts)
    }

    @Test
    fun `an app update restarts the service like a boot`() = runTest {
        val handler = handler(DeferredMeshPrefs { "xAA:BB:CC:DD:EE:FF" }, StandardTestDispatcher(testScheduler))

        handler.boot(Intent.ACTION_MY_PACKAGE_REPLACED)
        runCurrent()

        assertEquals(1, starts)
        assertEquals(1, finished)
    }

    @Test
    fun `a broadcast without a background start exemption is ignored without touching preferences`() = runTest {
        var prefsRead = false
        val handler =
            handler(
                DeferredMeshPrefs {
                    prefsRead = true
                    "xAA:BB:CC:DD:EE:FF"
                },
                StandardTestDispatcher(testScheduler),
            )

        handler.boot("android.intent.action.LOCALE_CHANGED")
        advanceUntilIdle()

        assertEquals(0, begun)
        assertEquals(0, starts)
        assertTrue(!prefsRead)
    }

    @Test
    fun `a BLE device is not reconnected without the Bluetooth permission and the user is told`() = runTest {
        val handler =
            handler(
                DeferredMeshPrefs { "xAA:BB:CC:DD:EE:FF" },
                StandardTestDispatcher(testScheduler),
                hasBluetoothConnect = false,
                resolveString = { if (it.key == Res.string.boot_reconnect_blocked_title.key) "title" else "message" },
            )

        handler.boot()
        advanceUntilIdle()

        assertEquals(0, starts, "must not start a service that cannot connect")
        assertEquals(listOf("title" to "message"), notifications.reconnectBlocked)
        assertEquals(1, finished)
    }

    @Test
    fun `the missing permission notice falls back to untranslated text when strings fail to load`() = runTest {
        val handler =
            handler(
                DeferredMeshPrefs { "xAA:BB:CC:DD:EE:FF" },
                StandardTestDispatcher(testScheduler),
                hasBluetoothConnect = false,
                resolveString = { throw IOException("resources unavailable") },
            )

        handler.boot()
        advanceUntilIdle()

        val (title, message) = notifications.reconnectBlocked.single()
        assertTrue(title.isNotBlank())
        assertTrue(message.contains("Bluetooth"))
    }

    @Test
    fun `the missing permission notice waits at most two seconds for each string`() = runTest {
        val handler =
            handler(
                DeferredMeshPrefs { "xAA:BB:CC:DD:EE:FF" },
                StandardTestDispatcher(testScheduler),
                hasBluetoothConnect = false,
                resolveString = { awaitCancellation() },
            )

        handler.boot()
        runCurrent()
        advanceTimeBy(3_999)
        assertTrue(notifications.reconnectBlocked.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, notifications.reconnectBlocked.size)
        assertEquals(1, finished)
    }

    @Test
    fun `a TCP device still reconnects without the Bluetooth permission`() = runTest {
        val handler =
            handler(
                DeferredMeshPrefs { "t192.168.1.100" },
                StandardTestDispatcher(testScheduler),
                hasBluetoothConnect = false,
            )

        handler.boot()
        advanceUntilIdle()

        assertEquals(1, starts)
        assertTrue(notifications.reconnectBlocked.isEmpty())
    }

    @Test
    fun `persisted no-device sentinel does not start service after load`() = runTest {
        val handler = handler(DeferredMeshPrefs { "n" }, StandardTestDispatcher(testScheduler))

        handler.boot()
        runCurrent()

        assertEquals(1, finished)
        assertEquals(0, starts)
    }

    @Test
    fun `pending result finishes when persistence load times out`() = runTest {
        val handler = handler(DeferredMeshPrefs { awaitCancellation() }, StandardTestDispatcher(testScheduler))

        handler.boot()
        runCurrent()
        advanceUntilIdle()

        assertEquals(1, finished)
        assertEquals(0, starts)
    }

    @Test
    fun `timeout includes time queued for IO dispatcher`() = runTest {
        val ioDispatcher = StallingDispatcher()
        var persistenceReadStarted = false
        val handler =
            handler(
                DeferredMeshPrefs {
                    persistenceReadStarted = true
                    awaitCancellation()
                },
                ioDispatcher,
                StandardTestDispatcher(testScheduler),
            )

        handler.boot()

        assertEquals(1, ioDispatcher.queuedTaskCount)
        assertTrue(!persistenceReadStarted)
        assertEquals(0, finished)

        advanceTimeBy(4_999)
        runCurrent()
        assertEquals(0, finished)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, finished)
        assertTrue(!persistenceReadStarted)
        assertEquals(0, starts)
    }

    @Test
    fun `pending result finishes when persistence load fails`() = runTest {
        val handler =
            handler(DeferredMeshPrefs { throw IOException("read failed") }, StandardTestDispatcher(testScheduler))

        handler.boot()
        runCurrent()

        assertEquals(1, finished)
        assertEquals(0, starts)
    }

    private fun TestScope.handler(
        meshPrefs: MeshPrefs,
        ioDispatcher: CoroutineDispatcher,
        defaultDispatcher: CoroutineDispatcher = ioDispatcher,
        hasBluetoothConnect: Boolean = true,
        resolveString: suspend (StringResource) -> String = { "resolved" },
    ) = BootCompleteHandler(
        meshPrefs = meshPrefs,
        dispatchers =
        CoroutineDispatchers(io = ioDispatcher, main = defaultDispatcher, default = defaultDispatcher),
        serviceNotifications = notifications,
        hasBluetoothConnect = { hasBluetoothConnect },
        startService = { starts++ },
        resolveString = resolveString,
    )

    private fun BootCompleteHandler.boot(action: String = Intent.ACTION_BOOT_COMPLETED) = handle(action) {
        begun++
        { finished++ }
    }

    private class DeferredMeshPrefs(private val loadDeviceAddress: suspend () -> String?) : MeshPrefs {
        override val deviceAddress = MutableStateFlow<String?>(null)

        override fun setDeviceAddress(address: String?) {
            deviceAddress.value = address
        }

        override suspend fun awaitDeviceAddress(): String? = loadDeviceAddress()

        override fun getStoreForwardLastRequest(address: String?): StateFlow<Int> = MutableStateFlow(0)

        override fun setStoreForwardLastRequest(address: String?, timestamp: Int) = Unit
    }

    private class StallingDispatcher : CoroutineDispatcher() {
        private val queuedTasks = mutableListOf<Runnable>()
        val queuedTaskCount: Int
            get() = queuedTasks.size

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            queuedTasks += block
        }
    }
}
