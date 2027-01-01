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
package org.meshtastic.core.data.radio

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.common.di.asServiceScope
import org.meshtastic.core.data.manager.MeshConfigFlowManagerImpl
import org.meshtastic.core.data.manager.NodeManagerImpl
import org.meshtastic.core.data.manager.radioSessionProjection
import org.meshtastic.core.model.alert.WEATHER_AND_ALERTS_PORT
import org.meshtastic.core.repository.DisplayMirrorManager
import org.meshtastic.core.repository.RadioSessionAuthority
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.repository.RadioSessionHost
import org.meshtastic.core.repository.TransportDisconnectReason
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.packet.FakeMeshDataHandler
import org.meshtastic.core.testing.packet.FakeMeshLogRepository
import org.meshtastic.core.testing.platform.FakeMeshNotificationManager
import org.meshtastic.core.testing.platform.FakePlatformAnalytics
import org.meshtastic.core.testing.prefs.FakeNotificationPrefs
import org.meshtastic.core.testing.radio.FakeLockdownCoordinator
import org.meshtastic.core.testing.radio.FakeMeshConnectionManager
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeRadioInterfaceService
import org.meshtastic.proto.Data
import org.meshtastic.proto.DisplayFrame
import org.meshtastic.proto.DisplayPalette
import org.meshtastic.proto.LockdownStatus
import org.meshtastic.proto.LogRecord
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.MyNodeInfo
import org.meshtastic.proto.PortNum
import org.meshtastic.sdk.DisplayImage
import org.meshtastic.sdk.InMemoryStorageProvider
import org.meshtastic.sdk.MeshtasticException
import org.meshtastic.sdk.NodeId
import org.meshtastic.sdk.RadioClient
import org.meshtastic.sdk.RadioSessionEvent
import org.meshtastic.sdk.SessionScoped
import org.meshtastic.sdk.TransportIdentity
import org.meshtastic.sdk.testing.FakeRadioTransport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Which app session each SDK session event and tagged side-stream item reaches, keyed by SDK session id. */
class SdkRadioLinkSessionRoutingTest {

    private class RecordingHost(private val radio: FakeRadioInterfaceService, private val log: MutableList<String>) :
        RadioSessionHost,
        RadioSessionAuthority by radio {
        var open: RadioSessionContext? = null
        var openFailure: Throwable? = null
        var closeFailure: Throwable? = null

        override fun openSession(): RadioSessionContext {
            openFailure?.let {
                openFailure = null
                throw it
            }
            check(open == null) { "an app session is already open" }
            radio.connect()
            return checkNotNull(radio.activeSession.value).also {
                open = it
                log += "open ${it.generation}"
            }
        }

        override suspend fun closeSession(session: RadioSessionContext) {
            log += "close ${session.generation}"
            open = null
            radio.disconnect()
            closeFailure?.let { throw it }
        }

        override fun onSnapshotInstalled(session: RadioSessionContext) {
            log += "snapshot-installed ${session.generation}"
        }

        override fun onSnapshotInstallFailed(session: RadioSessionContext) {
            log += "install-failed ${session.generation}"
        }
    }

    private class Rig(val scope: TestScope) {
        val log = mutableListOf<String>()
        val radio = FakeRadioInterfaceService(scope.backgroundScope).apply { setDeviceAddress("tfake") }
        val logs = FakeMeshLogRepository()
        val palettes = mutableListOf<DisplayPalette>()
        val images = mutableListOf<DisplayImage>()
        val lockdown =
            FakeLockdownCoordinator().also {
                it.onConnectHook = { log += "lockdown-connect" }
                it.onDisconnectHook = { log += "lockdown-disconnect" }
            }
        val mirror =
            object : DisplayMirrorManager {
                override val frame = MutableStateFlow<DisplayImage?>(null)
                override val palette = MutableStateFlow<DisplayPalette?>(null)

                override fun handleImage(image: DisplayImage) {
                    images += image
                }

                override fun handlePalette(palette: DisplayPalette) {
                    palettes += palette
                }

                override fun reset() = Unit
            }
        val connections = FakeMeshConnectionManager().also { it.onNodeDbReadyHook = { log += "node-db-ready" } }
        val nodeRepository = FakeNodeRepository()
        val nodeManager =
            NodeManagerImpl(
                nodeRepository,
                FakeMeshNotificationManager(),
                radio,
                scope.backgroundScope.asServiceScope(),
            )
                .apply {
                    setMyNodeNum(1)
                    setNodeDbReady(true)
                    setAllowNodeDbWrites(true)
                }
        val configFlowManager =
            MeshConfigFlowManagerImpl(
                nodeManager = nodeManager,
                nodeRepository = nodeRepository,
                radioConfigRepository = FakeRadioConfigRepository(),
                analytics = FakePlatformAnalytics(),
                notificationPrefs = FakeNotificationPrefs(),
                radioInterfaceService = radio,
            )
        val host = RecordingHost(radio, log)
        val transport = FakeRadioTransport(TransportIdentity("fake:a7"), autoHandshake = true, nodeNum = 1)
        val dataHandler = FakeMeshDataHandler()
        val pipeline =
            RadioSessionPipeline(
                lazy {
                    radioSessionProjection(
                        nodeManager = nodeManager,
                        radio = radio,
                        scope = scope.backgroundScope,
                        dataHandler = dataHandler,
                        meshLogRepository = logs,
                        nodeRepository = nodeRepository,
                        configFlowManager = lazy { configFlowManager },
                        displayMirrorManager = mirror,
                    )
                },
                lazy { connections },
                lazy { lockdown },
            )

        fun link(
            reasonOf: (MeshtasticException) -> TransportDisconnectReason? = { null },
            configure: RadioClient.Builder.() -> RadioClient.Builder = { this },
        ) = SdkRadioLink(
            client =
            RadioClient.Builder()
                .transport(transport)
                .storage(InMemoryStorageProvider())
                .coroutineContext(scope.backgroundScope.coroutineContext)
                .autoSyncTimeOnConnect(false)
                .configure()
                .build(),
            pipeline = pipeline,
            gattCache = null,
            reasonOf = reasonOf,
            onClose = {},
        )
    }

    private fun lockdown(id: Long) = RadioSessionEvent.Lockdown(id, 1, LockdownStatus.Builder().build())

    private fun TestScope.pump(rig: Rig, link: SdkRadioLink, events: MutableSharedFlow<RadioSessionEvent>) {
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { link.consume(events, rig.host) }
    }

    private suspend fun TestScope.send(events: MutableSharedFlow<RadioSessionEvent>, vararg sent: RadioSessionEvent) {
        sent.forEach {
            events.emit(it)
            runCurrent()
        }
    }

    // Regression: a Lockdown-only session was closed by inference when the next one opened, not at its own Ended.
    @Test
    fun `a session that stops at Lockdown is closed by its own Ended`() = runTest {
        val rig = Rig(this)
        val events = MutableSharedFlow<RadioSessionEvent>()
        pump(rig, rig.link(), events)

        send(events, lockdown(1), RadioSessionEvent.Ended(1))
        assertEquals(
            listOf("open 1", "lockdown-connect", "close 1", "lockdown-disconnect"),
            rig.log,
            "Ended(1) must close the first session before any later event",
        )

        send(events, lockdown(2))
        assertEquals(
            listOf("open 1", "lockdown-connect", "close 1", "lockdown-disconnect", "open 2", "lockdown-connect"),
            rig.log,
        )
    }

    // Regression: late tagged items were written to whichever app session was open instead of their own.
    @Test
    fun `a side-stream item for a closed session is dropped and never written to the next one`() = runTest {
        val rig = Rig(this)
        val events = MutableSharedFlow<RadioSessionEvent>()
        val link = rig.link()
        pump(rig, link, events)

        send(events, lockdown(1), RadioSessionEvent.Ended(1), lockdown(2))
        val projection = rig.pipeline.sessionProjection
        link.routeTagged(SessionScoped(1L, LogRecord.Builder().build()), projection::onDeviceLog)
        runCurrent()
        assertTrue(rig.logs.currentLogs.isEmpty(), "an item tagged with closed session 1 must not reach session 2")

        link.routeTagged(SessionScoped(2L, LogRecord.Builder().build()), projection::onDeviceLog)
        runCurrent()
        assertEquals(1, rig.logs.currentLogs.size, "an item tagged with the open session is written")
    }

    // Regression: admin and request packets never blinked the send light; a closed session's packet blinked it.
    @Test
    fun `an outbound packet pulses send for the open session and a closed session's packet does not`() = runTest {
        val rig = Rig(this)
        val events = MutableSharedFlow<RadioSessionEvent>()
        val link = rig.link()
        pump(rig, link, events)
        val admin =
            MeshPacket.Builder()
                .also { it.decoded = Data.Builder().also { d -> d.portnum = PortNum.ADMIN_APP }.build() }
                .build()

        send(events, lockdown(1), RadioSessionEvent.Ended(1), lockdown(2))
        val projection = rig.pipeline.sessionProjection
        link.routeTagged(SessionScoped(1L, admin), projection::onOutboundPacket)
        assertEquals(0, rig.radio.sendActivityReports, "a packet tagged with closed session 1 must not pulse")

        link.routeTagged(SessionScoped(2L, admin), projection::onOutboundPacket)
        assertEquals(1, rig.radio.sendActivityReports, "an admin packet of the open session pulses once")
    }

    // Regression: the outbound collector was never wired into the running link, so no request ever blinked send.
    @Test
    fun `a request sent through the running link pulses send once and none after the session closes`() = runTest {
        val rig = Rig(this)
        val link = rig.link { sessionReceive() }
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { link.run(rig.host) }
        link.client.connect()
        runCurrent()
        assertNotNull(rig.host.open, "the SDK session must have opened an app session")
        val before = rig.radio.sendActivityReports

        backgroundScope.launch { link.client.telemetry.requestDevice(NodeId(2)) }
        runCurrent()
        yield()
        assertEquals(before + 1, rig.radio.sendActivityReports, "one request pulses exactly once")

        rig.radio.disconnect()
        backgroundScope.launch { link.client.telemetry.requestDevice(NodeId(2)) }
        runCurrent()
        yield()
        assertEquals(before + 1, rig.radio.sendActivityReports, "a request after the session closed does not pulse")
    }

    // Regression: the SDK drops ports its protobufs don't name, so public alerts never reached the app. One queued on
    // the radio arrives with the handshake, before the app session is installed.
    @Test
    fun `a public alert reaches the data handler during the handshake and after it and other unknown ports do not`() =
        runTest {
            val rig = Rig(this)
            val link = rig.link { sessionReceive() }
            backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { link.run(rig.host) }
            val connecting = backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { link.client.connect() }
            runCurrent()
            assertNull(rig.host.open, "the first alert must arrive before the app session")
            rig.transport.injectPacket(unknownPortPacket(id = 1, port = WEATHER_AND_ALERTS_PORT))
            connecting.join()
            runCurrent()
            rig.transport.injectPacket(unknownPortPacket(id = 2, port = WEATHER_AND_ALERTS_PORT))
            rig.transport.injectPacket(unknownPortPacket(id = 3, port = 15))
            runCurrent()

            assertEquals(listOf(1, 2), rig.dataHandler.receivedData.map { it.packet.id })
            assertTrue(rig.dataHandler.receivedData.all { it.session == rig.host.open })
        }

    // Regression: an alert the radio had queued was thrown away when it beat the app's own session setup.
    @Test
    fun `an item that arrives before its session is installed is delivered once it is`() = runTest {
        val rig = Rig(this)
        val events = MutableSharedFlow<RadioSessionEvent>()
        val link = rig.link()
        pump(rig, link, events)
        val delivered = mutableListOf<Pair<String, RadioSessionContext>>()
        backgroundScope.launch {
            link.routeOnceInstalled(SessionScoped(1L, "alert")) { item, session -> delivered += item to session }
        }
        runCurrent()
        val myInfo = MyNodeInfo.Builder().also { it.my_node_num = 1 }.build()

        send(
            events,
            RadioSessionEvent.Ready(1, myInfo, configBundle = null, channels = emptyList(), nodes = emptyMap()),
        )

        assertEquals(listOf("alert" to assertNotNull(rig.host.open)), delivered)
    }

    private fun unknownPortPacket(id: Int, port: Int) = MeshPacket.Builder()
        .also {
            it.id = id
            it.from = 2
            it.decoded = Data.ADAPTER.decode(byteArrayOf(0x08, port.toByte(), 0x12, 0x01, 0x00))
        }
        .build()

    // Regression: a paced send pulsed twice, once from the service and once from the outbound tap.
    @Test
    fun `a paced text message pulses send once through the real outbound collector`() = runTest {
        val rig = Rig(this)
        val link = rig.link { sessionReceive() }
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { link.run(rig.host) }
        link.client.connect()
        runCurrent()
        val session = assertNotNull(rig.host.open)
        rig.radio.client = link.client
        val before = rig.radio.sendActivityReports
        val text =
            MeshPacket.Builder()
                .also {
                    it.to = 2
                    it.decoded = Data.Builder().also { d -> d.portnum = PortNum.TEXT_MESSAGE_APP }.build()
                }
                .build()

        assertNotNull(rig.radio.sendPaced(session, text))
        runCurrent()
        yield()

        assertEquals(before + 1, rig.radio.sendActivityReports)
    }

    // Regression: a snapshot that was not installed left the session open and the app short of Connected for good.
    @Test
    fun `a snapshot that is not installed is reported to the host`() = runTest {
        val rig = Rig(this)
        val events = MutableSharedFlow<RadioSessionEvent>()
        pump(rig, rig.link(), events)

        send(
            events,
            RadioSessionEvent.Ready(1, myInfo = null, configBundle = null, channels = null, nodes = emptyMap()),
        )

        assertEquals(listOf("open 1", "lockdown-connect", "install-failed 1"), rig.log)
    }

    // Regression: an Ended that closed whatever was open, whatever its id.
    @Test
    fun `an Ended for an unknown id leaves the open session open`() = runTest {
        val rig = Rig(this)
        val events = MutableSharedFlow<RadioSessionEvent>()
        pump(rig, rig.link(), events)

        send(events, lockdown(1), RadioSessionEvent.Ended(7))

        assertNotNull(rig.host.open)
        assertEquals(listOf("open 1", "lockdown-connect"), rig.log)
    }

    // Regression: opening a new session without closing the previous one trips the host's overlap check.
    @Test
    fun `a new id closes the previous session before opening its own`() = runTest {
        val rig = Rig(this)
        val events = MutableSharedFlow<RadioSessionEvent>()
        pump(rig, rig.link(), events)

        send(events, lockdown(1), lockdown(2))

        assertEquals(
            listOf("open 1", "lockdown-connect", "close 1", "lockdown-disconnect", "open 2", "lockdown-connect"),
            rig.log,
        )
    }

    // Regression: the untagged palette and display image streams were routed to a closed or absent session.
    @Test
    fun `display palette and image reach the open session and are dropped after its Ended`() = runTest {
        val rig = Rig(this)
        val events = MutableSharedFlow<RadioSessionEvent>()
        val link = rig.link()
        pump(rig, link, events)
        val projection = rig.pipeline.sessionProjection
        val palette = DisplayPalette.Builder().build()
        val image = DisplayImage(8, 4, DisplayFrame.Format.RGB565, 1, 0, ByteArray(64).toByteString())
        val route = {
            link.toOpenSession { projection.onDisplayPalette(palette, it) }
            link.toOpenSession { projection.onDisplayImage(image, it) }
        }

        route()
        assertTrue(rig.palettes.isEmpty() && rig.images.isEmpty(), "no session is open yet")

        send(events, lockdown(1))
        route()
        assertEquals(1, rig.palettes.size)
        assertEquals(1, rig.images.size)

        send(events, RadioSessionEvent.Ended(1))
        route()
        assertEquals(1, rig.palettes.size, "a palette after Ended(1) has no session to reach")
        assertEquals(1, rig.images.size, "an image after Ended(1) has no session to reach")
    }

    // Regression: cancelling the pump left its app session open.
    @Test
    fun `cancelling the pump closes the open session`() = runTest {
        val rig = Rig(this)
        val link = rig.link { sessionReceive() }
        val pump = backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { link.run(rig.host) }

        link.client.connect()
        runCurrent()
        assertNotNull(rig.host.open, "the SDK session must have opened an app session")

        pump.cancel()
        runCurrent()

        assertNull(rig.host.open)
        assertTrue("close 1" in rig.log)
    }

    // Regression: a throw from the host opening a session escaped consume and ended the pump.
    @Test
    fun `a failed session open is skipped and the next session id opens normally`() = runTest {
        val rig = Rig(this)
        val events = MutableSharedFlow<RadioSessionEvent>()
        pump(rig, rig.link(), events)
        rig.host.openFailure = IllegalStateException("Cannot admit a session while the previous one is still draining")

        send(events, lockdown(1), lockdown(2))

        assertNotNull(rig.host.open, "the event for the new session id must open an app session")
        assertEquals(listOf("open 1", "lockdown-connect"), rig.log)
    }

    // Regression: a throw from host.closeSession skipped lockdown.onDisconnect.
    @Test
    fun `lockdown is told of the disconnect when closing the session throws`() = runTest {
        val rig = Rig(this)
        val events = MutableSharedFlow<RadioSessionEvent>()
        val link = rig.link()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val _ = runCatching { link.consume(events, rig.host) }
        }
        rig.host.closeFailure = IllegalStateException("close failed")

        send(events, lockdown(1), RadioSessionEvent.Ended(1))

        assertEquals(listOf("open 1", "lockdown-connect", "close 1", "lockdown-disconnect"), rig.log)
    }

    // Regression: a Lockdown event for a session whose admission closed reached the lockdown coordinator.
    @Test
    fun `a Lockdown event for a session whose admission closed is not handled`() = runTest {
        val rig = Rig(this)
        val events = MutableSharedFlow<RadioSessionEvent>()
        pump(rig, rig.link(), events)

        send(events, lockdown(1))
        rig.radio.disconnect()
        send(events, lockdown(1))

        assertEquals(1, rig.lockdown.statuses.size)
    }

    // Regression: one try block around both readiness callbacks skipped onNodeDbReady when onRadioConfigLoaded threw.
    @Test
    fun `a throwing onRadioConfigLoaded still calls onNodeDbReady`() = runTest {
        val rig = Rig(this)
        rig.connections.onRadioConfigLoadedHook = { error("config callback failed") }
        val events = MutableSharedFlow<RadioSessionEvent>()
        pump(rig, rig.link(), events)
        val myInfo = MyNodeInfo.Builder().also { it.my_node_num = 1 }.build()

        send(
            events,
            RadioSessionEvent.Ready(1, myInfo, configBundle = null, channels = emptyList(), nodes = emptyMap()),
        )

        assertTrue("node-db-ready" in rig.log, "onNodeDbReady must run after onRadioConfigLoaded threw: ${rig.log}")
    }

    // Regression: a dropped or late onSnapshotInstalled would run post-handshake requests before Connected shows.
    @Test
    fun `a handshake snapshot that installs is reported to the host before onNodeDbReady`() = runTest {
        val rig = Rig(this)
        val events = MutableSharedFlow<RadioSessionEvent>()
        pump(rig, rig.link(), events)
        val myInfo = MyNodeInfo.Builder().also { it.my_node_num = 1 }.build()

        send(
            events,
            RadioSessionEvent.Ready(1, myInfo, configBundle = null, channels = emptyList(), nodes = emptyMap()),
        )

        val installed = rig.log.indexOf("snapshot-installed 1")
        val ready = rig.log.indexOf("node-db-ready")
        assertTrue(installed >= 0, "the host must be told the snapshot installed: ${rig.log}")
        assertTrue(installed < ready, "snapshot-installed must precede node-db-ready: ${rig.log}")
    }

    // A real SdkRadioLink delegates failure naming to the classifier passed to its constructor, which is how the
    // production factories supply the data module's bleFailureReason. A link that stopped delegating would fall
    // back to the interface default and name nothing. The service tests seed the fake link's reason map and
    // therefore cover only the service's state handling and text mapping.
    @Test
    fun `a real link reads a wrapped scan refusal through the data module's classifier`() = runTest {
        val rig = Rig(this)
        val link = rig.link(reasonOf = ::bleFailureReason)
        val wrapped =
            MeshtasticException.Transport(
                "scan start failed",
                IllegalStateException("Failed to start scan as app cannot be registered"),
            )

        assertEquals(
            TransportDisconnectReason.BleScanRegistrationFailed,
            link.failureReason(wrapped),
            "the link delegates failure naming to its classifier",
        )
        assertNull(
            link.failureReason(MeshtasticException.Transport("open failed", RuntimeException("GATT 133"))),
            "an unnamed cause stays unnamed through the real link",
        )
    }
}
