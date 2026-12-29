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
package org.meshtastic.core.network.repository

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.common.BuildConfigProvider
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.MqttJsonPayload
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.platform.FakeBuildConfigProvider
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.mqtt.ConnectionState
import org.meshtastic.mqtt.MqttEndpoint
import org.meshtastic.mqtt.MqttException
import org.meshtastic.mqtt.MqttLogLevel
import org.meshtastic.mqtt.MqttMessage
import org.meshtastic.mqtt.MqttProtocolVersion
import org.meshtastic.mqtt.QoS
import org.meshtastic.mqtt.ReasonCode
import org.meshtastic.mqtt.packet.Subscription
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Data
import org.meshtastic.proto.LocalModuleConfig
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.MqttClientProxyMessage
import org.meshtastic.proto.ServiceEnvelope
import org.meshtastic.proto.ToRadio
import org.meshtastic.sdk.WireFraming
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MQTTRepositoryImplTest {

    private val buildConfigProvider: BuildConfigProvider = FakeBuildConfigProvider(isDebug = true)

    private companion object {
        const val PROXY_TEST_TOPIC = "msh/2/e/alpha/node"
    }

    // region resolveEndpoint — every behavioral branch of address parsing.

    @Test
    fun `bare host without scheme is wrapped as plain Tcp on the standard MQTT port`() {
        val endpoint = resolveEndpoint(rawAddress = "broker.example.com", tlsEnabled = false)

        val tcp = assertIs<MqttEndpoint.Tcp>(endpoint)
        assertEquals("broker.example.com", tcp.host)
        assertEquals(1883, tcp.port)
        assertEquals(false, tcp.tls)
    }

    @Test
    fun `bare host with TLS enabled is wrapped as Tcp on the secure MQTT port`() {
        val endpoint = resolveEndpoint(rawAddress = "broker.example.com", tlsEnabled = true)

        val tcp = assertIs<MqttEndpoint.Tcp>(endpoint)
        assertEquals("broker.example.com", tcp.host)
        assertEquals(8883, tcp.port)
        assertEquals(true, tcp.tls)
    }

    @Test
    fun `host with explicit port is preserved when wrapped as Tcp`() {
        val endpoint = resolveEndpoint(rawAddress = "broker.example.com:9001", tlsEnabled = false)

        val tcp = assertIs<MqttEndpoint.Tcp>(endpoint)
        assertEquals("broker.example.com", tcp.host)
        assertEquals(9001, tcp.port)
        assertEquals(false, tcp.tls)
    }

    @Test
    fun `address with ws scheme is parsed as-is and tls flag is ignored`() {
        val endpoint = resolveEndpoint(rawAddress = "ws://broker.example.com:8080/custom-path", tlsEnabled = true)

        val ws = assertIs<MqttEndpoint.WebSocket>(endpoint)
        assertEquals("ws://broker.example.com:8080/custom-path", ws.url)
    }

    @Test
    fun `address with wss scheme is parsed as-is`() {
        val endpoint = resolveEndpoint(rawAddress = "wss://broker.example.com/secure-mqtt", tlsEnabled = false)

        val ws = assertIs<MqttEndpoint.WebSocket>(endpoint)
        assertEquals("wss://broker.example.com/secure-mqtt", ws.url)
    }

    @Test
    fun `address with mqtt tcp scheme is parsed as Tcp endpoint`() {
        val endpoint = resolveEndpoint(rawAddress = "mqtt://broker.example.com:1883", tlsEnabled = false)

        val tcp = assertIs<MqttEndpoint.Tcp>(endpoint)
        assertEquals("broker.example.com", tcp.host)
        assertEquals(1883, tcp.port)
        assertEquals(false, tcp.tls)
    }

    @Test
    fun `address with mqtts tcp scheme is parsed as Tcp endpoint with tls true`() {
        val endpoint = resolveEndpoint(rawAddress = "mqtts://broker.example.com:8883", tlsEnabled = false)

        val tcp = assertIs<MqttEndpoint.Tcp>(endpoint)
        assertEquals("broker.example.com", tcp.host)
        assertEquals(8883, tcp.port)
        assertEquals(true, tcp.tls)
    }

    // endregion

    // region effectiveTlsEnabled — TLS enforcement policy for the public server.

    @Test
    fun `default server forces TLS even when tlsEnabled is false`() {
        assertEquals(true, effectiveTlsEnabled("mqtt.meshtastic.org", tlsEnabled = false))
    }

    @Test
    fun `default server case-insensitive match forces TLS`() {
        assertEquals(true, effectiveTlsEnabled("MQTT.MESHTASTIC.ORG", tlsEnabled = false))
    }

    @Test
    fun `default server with explicit port still forces TLS`() {
        assertEquals(true, effectiveTlsEnabled("mqtt.meshtastic.org:1883", tlsEnabled = false))
    }

    @Test
    fun `default server with tcp scheme still forces TLS`() {
        assertEquals(true, effectiveTlsEnabled("tcp://mqtt.meshtastic.org:1883", tlsEnabled = false))
    }

    @Test
    fun `default server with ssl scheme still forces TLS`() {
        assertEquals(true, effectiveTlsEnabled("ssl://mqtt.meshtastic.org", tlsEnabled = false))
    }

    @Test
    fun `custom server respects tlsEnabled false`() {
        assertEquals(false, effectiveTlsEnabled("mqtt.myserver.pt", tlsEnabled = false))
    }

    @Test
    fun `custom server respects tlsEnabled true`() {
        assertEquals(true, effectiveTlsEnabled("mqtt.myserver.pt", tlsEnabled = true))
    }

    // endregion

    // region effectiveCredentials — firmware-parity credential defaulting.

    @Test
    fun `empty address substitutes the public broker's well-known credentials`() {
        // Mirrors firmware PubSubConfig: lockdown-redacted (zeroed) configs must not connect anonymously.
        val creds =
            effectiveCredentials(
                ModuleConfig.MQTTConfig.Builder()
                    .also { wb ->
                        wb.address = ""
                        wb.username = ""
                        wb.password = ""
                    }
                    .build(),
            )
        assertEquals("meshdev" to "large4cats", creds)
    }

    @Test
    fun `null config substitutes the public broker's well-known credentials`() {
        assertEquals("meshdev" to "large4cats", effectiveCredentials(null))
    }

    @Test
    fun `empty address ignores stored credentials entirely - firmware parity`() {
        val creds =
            effectiveCredentials(
                ModuleConfig.MQTTConfig.Builder()
                    .also { wb ->
                        wb.address = ""
                        wb.username = "custom"
                        wb.password = "pw"
                    }
                    .build(),
            )
        assertEquals("meshdev" to "large4cats", creds)
    }

    @Test
    fun `explicit address uses the stored credentials as-is`() {
        val config =
            ModuleConfig.MQTTConfig.Builder()
                .also { wb ->
                    wb.address = "broker.example.com"
                    wb.username = "user"
                    wb.password = "pass"
                }
                .build()
        assertEquals("user" to "pass", effectiveCredentials(config))
    }

    @Test
    fun `explicit default server address uses the stored credentials as-is - firmware parity`() {
        val config =
            ModuleConfig.MQTTConfig.Builder()
                .also { wb ->
                    wb.address = "mqtt.meshtastic.org"
                    wb.username = "user"
                    wb.password = "pass"
                }
                .build()
        assertEquals("user" to "pass", effectiveCredentials(config))
    }

    // endregion

    // region extractHost — address canonicalization tests.

    @Test
    fun `extractHost bare hostname`() {
        assertEquals("mqtt.meshtastic.org", extractHost("mqtt.meshtastic.org"))
    }

    @Test
    fun `extractHost with port`() {
        assertEquals("mqtt.meshtastic.org", extractHost("mqtt.meshtastic.org:8883"))
    }

    @Test
    fun `extractHost with tcp scheme and port`() {
        assertEquals("mqtt.meshtastic.org", extractHost("tcp://mqtt.meshtastic.org:1883"))
    }

    @Test
    fun `extractHost with ssl scheme no port`() {
        assertEquals("mqtt.meshtastic.org", extractHost("ssl://mqtt.meshtastic.org"))
    }

    @Test
    fun `extractHost with path`() {
        assertEquals("broker.example.com", extractHost("ws://broker.example.com:8080/mqtt"))
    }

    // endregion

    @Test
    fun `topic patterns are built from enabled channels with json topics and PKI`() = runTest {
        val radioConfigRepository =
            FakeRadioConfigRepository().apply {
                setChannelSet(
                    ChannelSet.Builder()
                        .also { wb ->
                            wb.settings =
                                listOf(
                                    ChannelSettings.Builder()
                                        .also { wb ->
                                            wb.name = "alpha"
                                            wb.downlink_enabled = true
                                            wb.psk = byteArrayOf(1).toByteString()
                                        }
                                        .build(),
                                    ChannelSettings.Builder()
                                        .also { wb ->
                                            wb.name = "beta"
                                            wb.downlink_enabled = false
                                            wb.psk = byteArrayOf(2).toByteString()
                                        }
                                        .build(),
                                    ChannelSettings.Builder()
                                        .also { wb ->
                                            wb.name = "gamma"
                                            wb.downlink_enabled = true
                                            wb.psk = byteArrayOf(3).toByteString()
                                        }
                                        .build(),
                                )
                        }
                        .build(),
                )
                setLocalModuleConfigDirect(
                    LocalModuleConfig.Builder()
                        .also { wb ->
                            wb.mqtt =
                                ModuleConfig.MQTTConfig.Builder()
                                    .also { wb ->
                                        wb.root = "custom"
                                        wb.json_enabled = true
                                    }
                                    .build()
                        }
                        .build(),
                )
            }
        val harness = createHarness(radioConfigRepository = radioConfigRepository)

        val collector = startProxyCollection(harness.repository)
        runCurrent()

        val subscriptions = harness.client.subscribeCalls.single()
        assertEquals(
            listOf(
                "custom/2/e/alpha/+",
                "custom/2/json/alpha/+",
                "custom/2/e/gamma/+",
                "custom/2/json/gamma/+",
                "custom/2/e/PKI/+",
            ),
            subscriptions.map { it.topicFilter },
        )
        assertTrue(subscriptions.all { it.maxQos == QoS.AT_LEAST_ONCE && it.noLocal })
        assertTrue(
            harness.setups.single().ownerId.startsWith("MeshtasticAndroidMqttProxy-!12345678-"),
            "ownerId should be the node-scoped prefix plus a unique per-connection suffix, " +
                "was: ${harness.setups.single().ownerId}",
        )
        assertEquals(MqttLogLevel.DEBUG, harness.setups.single().logLevel)

        collector.cancelAndJoin()
        runCurrent()
        assertEquals(1, harness.client.closeCalls)
    }

    @Test
    fun `json mqtt messages are decoded into text proxy messages`() = runTest {
        val harness =
            createHarness(
                radioConfigRepository =
                FakeRadioConfigRepository().apply {
                    setLocalModuleConfigDirect(
                        LocalModuleConfig.Builder()
                            .also { wb ->
                                wb.mqtt =
                                    ModuleConfig.MQTTConfig.Builder().also { wb -> wb.json_enabled = true }.build()
                            }
                            .build(),
                    )
                },
            )
        val jsonPayload = """{"type":"text","from":1,"to":2,"payload":"hello","hop_limit":3,"id":4,"time":5}"""

        val nextMessage = backgroundScope.async { harness.repository.proxyMessageFlow.first() }
        runCurrent()
        harness.client.emitMessage(
            MqttMessage(topic = "msh/2/json/alpha/node", payload = jsonPayload.encodeToByteArray(), retain = true),
        )

        val proxyMessage = nextMessage.await()
        assertEquals("msh/2/json/alpha/node", proxyMessage.topic)
        assertEquals(jsonPayload, proxyMessage.text)
        assertEquals(true, proxyMessage.retained)
        assertNull(proxyMessage.data_)
    }

    @Test
    fun `protobuf mqtt messages are decoded into binary proxy messages`() = runTest {
        val harness = createHarness()
        val payload = byteArrayOf(0x01, 0x23, 0x45)

        val nextMessage = backgroundScope.async { harness.repository.proxyMessageFlow.first() }
        runCurrent()
        harness.client.emitMessage(MqttMessage(topic = "msh/2/e/alpha/node", payload = payload, retain = false))

        val proxyMessage = nextMessage.await()
        assertEquals("msh/2/e/alpha/node", proxyMessage.topic)
        assertContentEquals(payload, proxyMessage.data_?.toByteArray())
        assertEquals(false, proxyMessage.retained)
        assertNull(proxyMessage.text)
    }

    @Test
    fun `connect retries after a transient failure and succeeds when the network recovers`() = runTest {
        val harness = createHarness()
        harness.client.failConnectWith(MqttException.ConnectionLost(ReasonCode.UNSPECIFIED_ERROR, "offline"))

        val collector = startProxyCollection(harness.repository)
        runCurrent()
        assertEquals(1, harness.client.connectCalls.size)
        assertEquals(0, harness.client.subscribeCalls.size)

        advanceTimeBy(999)
        runCurrent()
        assertEquals(1, harness.client.connectCalls.size)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, harness.client.connectCalls.size)
        assertEquals(1, harness.client.subscribeCalls.size)

        collector.cancelAndJoin()
        runCurrent()
    }

    @Test
    fun `transport failure wrapped as ConnectionRejected retries instead of stopping the proxy`() = runTest {
        // The MQTT library wraps ANY connect failure — timeout, TLS, socket EOF — as
        // ConnectionRejected with UNSPECIFIED_ERROR. Treating those as unrecoverable stopped
        // the proxy permanently and showed users a bogus "check credentials" dialog.
        val harness = createHarness()
        harness.client.failConnectWith(
            MqttException.ConnectionRejected(ReasonCode.UNSPECIFIED_ERROR, "Connection failed: Connection timed out"),
        )

        val collector = startProxyCollection(harness.repository)
        runCurrent()
        assertEquals(1, harness.client.connectCalls.size)

        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(2, harness.client.connectCalls.size)
        assertEquals(1, harness.client.subscribeCalls.size)

        collector.cancelAndJoin()
        runCurrent()
    }

    @Test
    fun `credential rejection stops the proxy permanently`() = runTest {
        val harness = createHarness()
        harness.client.failConnectWith(
            MqttException.ConnectionRejected(ReasonCode.BAD_USER_NAME_OR_PASSWORD, "Connection refused"),
        )

        val outcome = backgroundScope.async { safeCatching { harness.repository.proxyMessageFlow.collect {} } }
        runCurrent()
        advanceTimeBy(60_000)
        runCurrent()

        assertEquals(1, harness.client.connectCalls.size)
        assertIs<MqttException.ConnectionRejected>(outcome.await().exceptionOrNull())
    }

    @Test
    fun `a server that does not speak MQTT stops the proxy`() = runTest {
        val harness = createHarness()
        harness.client.failConnectWith(MqttException.ProtocolError(ReasonCode.MALFORMED_PACKET, "not MQTT"))

        val outcome = backgroundScope.async { safeCatching { harness.repository.proxyMessageFlow.collect {} } }
        runCurrent()
        advanceTimeBy(60_000)
        runCurrent()

        assertEquals(1, harness.client.connectCalls.size)
        assertIs<MqttException.ProtocolError>(outcome.await().exceptionOrNull())
    }

    @Test
    fun `a broker the client cannot open ends the proxy without connecting`() = runTest {
        val harness = createHarness()
        harness.client.opensEndpoints = false

        val outcome = backgroundScope.async { safeCatching { harness.repository.proxyMessageFlow.collect {} } }
        runCurrent()
        advanceTimeBy(60_000)
        runCurrent()

        assertEquals(0, harness.client.connectCalls.size)
        assertEquals(1, harness.client.closeCalls)
        assertIs<MqttEndpointUnsupportedException>(outcome.await().exceptionOrNull())
    }

    @Test
    fun `a wildcard root ends the proxy without creating a client or connecting`() = runTest {
        val harness = createHarness(radioConfigRepository = radioConfigWithRoot("msh/#"))

        val outcome = backgroundScope.async { safeCatching { harness.repository.proxyMessageFlow.collect {} } }
        runCurrent()
        advanceTimeBy(60_000)
        runCurrent()

        assertEquals(0, harness.setups.size)
        assertEquals(0, harness.client.connectCalls.size)
        assertIs<MqttRootWildcardException>(outcome.await().exceptionOrNull())
    }

    @Test
    fun `a plus wildcard in the root ends the proxy without connecting`() = runTest {
        val harness = createHarness(radioConfigRepository = radioConfigWithRoot("msh/+/US"))

        val outcome = backgroundScope.async { safeCatching { harness.repository.proxyMessageFlow.collect {} } }
        runCurrent()

        assertEquals(0, harness.client.connectCalls.size)
        assertIs<MqttRootWildcardException>(outcome.await().exceptionOrNull())
    }

    @Test
    fun `a root with a leading slash still connects`() = runTest {
        val harness = createHarness(radioConfigRepository = radioConfigWithRoot("/msh"))

        val collector = startProxyCollection(harness.repository)
        runCurrent()

        assertEquals(1, harness.client.connectCalls.size)
        assertEquals(listOf("/msh/2/e/PKI/+"), harness.client.subscribeCalls.single().map { it.topicFilter })

        collector.cancelAndJoin()
        runCurrent()
    }

    private fun radioConfigWithRoot(root: String) = FakeRadioConfigRepository().apply {
        setLocalModuleConfigDirect(
            LocalModuleConfig.Builder()
                .also { wb -> wb.mqtt = ModuleConfig.MQTTConfig.Builder().also { it.root = root }.build() }
                .build(),
        )
    }

    @Test
    fun `only credential and identity reason codes classify as credential rejections`() {
        val fatal =
            listOf(
                ReasonCode.BAD_USER_NAME_OR_PASSWORD,
                ReasonCode.NOT_AUTHORIZED,
                ReasonCode.BAD_AUTHENTICATION_METHOD,
                ReasonCode.CLIENT_IDENTIFIER_NOT_VALID,
                ReasonCode.BANNED,
            )
        val transient =
            listOf(
                ReasonCode.UNSPECIFIED_ERROR,
                ReasonCode.SERVER_UNAVAILABLE,
                ReasonCode.SERVER_BUSY,
                ReasonCode.CONNECTION_RATE_EXCEEDED,
            )

        fatal.forEach { code ->
            assertTrue(MqttException.ConnectionRejected(code, "x").isCredentialRejection(), "expected fatal: $code")
        }
        transient.forEach { code ->
            assertFalse(
                MqttException.ConnectionRejected(code, "x").isCredentialRejection(),
                "expected transient: $code",
            )
        }
    }

    @Test
    fun `subscription failures trigger reconnect retry`() = runTest {
        val harness = createHarness()
        harness.client.failSubscribeWith(MqttException.ConnectionLost(ReasonCode.UNSPECIFIED_ERROR, "suback timeout"))

        val collector = startProxyCollection(harness.repository)
        runCurrent()
        assertEquals(1, harness.client.connectCalls.size)
        assertEquals(1, harness.client.subscribeCalls.size)

        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(2, harness.client.connectCalls.size)
        assertEquals(2, harness.client.subscribeCalls.size)

        collector.cancelAndJoin()
        runCurrent()
    }

    @Test
    fun `a refused topic filter is recorded for the UI without restarting the connection`() = runTest {
        val harness = createHarness()
        val refusal =
            MqttException.SubscriptionRefused(
                reasonCode = ReasonCode.NOT_AUTHORIZED,
                message = "The broker refused 'msh/2/e/alpha/+' (NOT_AUTHORIZED)",
                refused = mapOf("msh/2/e/alpha/+" to ReasonCode.NOT_AUTHORIZED),
                granted = listOf("msh/2/e/PKI/+"),
            )
        harness.client.failSubscribeWith(refusal)

        val collector = startProxyCollection(harness.repository)
        runCurrent()
        assertEquals(1, harness.client.connectCalls.size)
        assertEquals(1, harness.client.subscribeCalls.size)
        assertSame(refusal, harness.repository.subscriptionRefusal.value)

        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(1, harness.client.connectCalls.size)
        assertEquals(1, harness.client.subscribeCalls.size)

        collector.cancelAndJoin()
        runCurrent()
        assertNull(harness.repository.subscriptionRefusal.value)
    }

    @Test
    fun `a malformed SUBACK fails the attempt and the connect loop retries it`() = runTest {
        val harness = createHarness()
        harness.client.failSubscribeWith(
            MqttException.ProtocolError(ReasonCode.PROTOCOL_ERROR, "SUBACK carried 1 reason codes for 2 topic filters"),
        )

        val collector = startProxyCollection(harness.repository)
        runCurrent()
        assertEquals(1, harness.client.connectCalls.size)
        assertEquals(1, harness.client.subscribeCalls.size)
        assertNull(harness.repository.subscriptionRefusal.value)

        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(2, harness.client.connectCalls.size)
        assertEquals(2, harness.client.subscribeCalls.size)

        collector.cancelAndJoin()
        runCurrent()
    }

    @Test
    fun `connection state flow reflects active client state updates`() = runTest {
        val harness = createHarness()
        val collector = startProxyCollection(harness.repository)
        runCurrent()
        val disconnectError = MqttException.ConnectionLost(ReasonCode.UNSPECIFIED_ERROR, "link lost")

        assertEquals(ConnectionState.Disconnected.Idle, harness.repository.connectionState.value)

        harness.client.emitState(ConnectionState.Connecting)
        runCurrent()
        assertEquals(ConnectionState.Connecting, harness.repository.connectionState.value)

        harness.client.emitState(ConnectionState.Connected)
        runCurrent()
        assertEquals(ConnectionState.Connected, harness.repository.connectionState.value)

        harness.client.emitState(ConnectionState.Reconnecting(attempt = 2, lastError = disconnectError))
        runCurrent()
        val reconnecting = assertIs<ConnectionState.Reconnecting>(harness.repository.connectionState.value)
        assertEquals(2, reconnecting.attempt)
        assertEquals("link lost", reconnecting.lastError?.message)

        harness.client.emitState(ConnectionState.Disconnected(reason = disconnectError))
        runCurrent()
        val disconnected = assertIs<ConnectionState.Disconnected>(harness.repository.connectionState.value)
        assertEquals("link lost", disconnected.reason?.message)

        collector.cancelAndJoin()
        runCurrent()
    }

    @Test
    fun `stale collector teardown closes only its session and preserves replacement state`() = runTest {
        val firstClient = FakeMqttClientSession()
        val replacementClient = FakeMqttClientSession()
        val clients = ArrayDeque(listOf(firstClient, replacementClient))
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val repository =
            MQTTRepositoryImpl(
                radioConfigRepository = defaultRadioConfigRepository(),
                nodeRepository = FakeNodeRepository().apply { setMyId("!12345678") },
                buildConfigProvider = buildConfigProvider,
                dispatchers = CoroutineDispatchers(io = dispatcher, main = dispatcher, default = dispatcher),
                mqttClientFactory = { clients.removeFirst() },
            )

        val firstCollector = startProxyCollection(repository)
        runCurrent()
        firstClient.emitState(ConnectionState.Connected)
        runCurrent()
        assertEquals(ConnectionState.Connected, repository.connectionState.value)

        val replacementCollector = startProxyCollection(repository)
        runCurrent()
        replacementClient.emitState(ConnectionState.Connecting)
        runCurrent()

        assertEquals(1, firstClient.closeCalls, "installing a replacement must close the displaced session")
        assertEquals(0, replacementClient.closeCalls)
        assertEquals(ConnectionState.Connecting, repository.connectionState.value)

        firstClient.emitState(ConnectionState.Connected)
        firstCollector.cancelAndJoin()
        runCurrent()

        assertEquals(1, firstClient.closeCalls, "stale awaitClose must not close its client twice")
        assertEquals(0, replacementClient.closeCalls, "stale awaitClose must not close the replacement")
        assertEquals(ConnectionState.Connecting, repository.connectionState.value, "stale state must not win")

        replacementClient.emitState(ConnectionState.Connected)
        runCurrent()
        assertEquals(ConnectionState.Connected, repository.connectionState.value)

        replacementCollector.cancelAndJoin()
        runCurrent()
        assertEquals(1, replacementClient.closeCalls)
        assertEquals(ConnectionState.Disconnected.Idle, repository.connectionState.value)
    }

    @Test
    fun `replacing a session cancels its delayed connection retry`() = runTest {
        val firstClient = FakeMqttClientSession()
        val replacementClient = FakeMqttClientSession()
        firstClient.failConnectWith(MqttException.ConnectionLost(ReasonCode.UNSPECIFIED_ERROR, "offline"))
        val clients = ArrayDeque(listOf(firstClient, replacementClient))
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val repository =
            MQTTRepositoryImpl(
                radioConfigRepository = defaultRadioConfigRepository(),
                nodeRepository = FakeNodeRepository().apply { setMyId("!12345678") },
                buildConfigProvider = buildConfigProvider,
                dispatchers = CoroutineDispatchers(io = dispatcher, main = dispatcher, default = dispatcher),
                mqttClientFactory = { clients.removeFirst() },
            )

        val firstCollector = startProxyCollection(repository)
        runCurrent()
        assertEquals(1, firstClient.connectCalls.size)

        val replacementCollector = startProxyCollection(repository)
        runCurrent()
        assertEquals(1, firstClient.closeCalls)
        assertEquals(1, replacementClient.connectCalls.size)

        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(1, firstClient.connectCalls.size, "retired session must not reconnect after its retry delay")

        firstCollector.cancelAndJoin()
        replacementCollector.cancelAndJoin()
        runCurrent()
    }

    @Test
    fun `queued publish resolves the active session after waiting for a permit`() = runTest {
        val firstClient = FakeMqttClientSession()
        val replacementClient = FakeMqttClientSession()
        val clients = ArrayDeque(listOf(firstClient, replacementClient))
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val repository =
            MQTTRepositoryImpl(
                radioConfigRepository = defaultRadioConfigRepository(),
                nodeRepository = FakeNodeRepository().apply { setMyId("!12345678") },
                buildConfigProvider = buildConfigProvider,
                dispatchers = CoroutineDispatchers(io = dispatcher, main = dispatcher, default = dispatcher),
                mqttClientFactory = { clients.removeFirst() },
            )
        val publishGate = CompletableDeferred<Unit>()
        firstClient.blockPublishesUntil(publishGate)
        val firstCollector = startProxyCollection(repository)
        runCurrent()

        repeat(20) { index -> repository.publish("msh/busy/$index", byteArrayOf(index.toByte()), retained = false) }
        runCurrent()
        assertEquals(20, firstClient.publishStarted.size)

        repository.publish("msh/queued/after-replacement", byteArrayOf(42), retained = false)
        runCurrent()
        assertEquals(20, firstClient.publishStarted.size, "the target publish must still be waiting for a permit")

        val replacementCollector = startProxyCollection(repository)
        runCurrent()
        publishGate.complete(Unit)
        runCurrent()

        assertFalse(firstClient.publishedMessages.any { it.topic == "msh/queued/after-replacement" })
        assertTrue(replacementClient.publishedMessages.any { it.topic == "msh/queued/after-replacement" })

        firstCollector.cancelAndJoin()
        replacementCollector.cancelAndJoin()
        runCurrent()
    }

    @Test
    fun `publishes under the root keep the retained flag`() = runTest {
        val harness = createHarness()
        val collector = startProxyCollection(harness.repository)
        runCurrent()

        harness.repository.publish("msh/2/e/alpha/!12345678", byteArrayOf(1), retained = false)
        harness.repository.publish("msh/2/map/", byteArrayOf(2), retained = true)
        runCurrent()

        assertEquals(
            listOf("msh/2/e/alpha/!12345678" to false, "msh/2/map/" to true),
            harness.client.publishedMessages.map { it.topic to it.retain },
        )

        collector.cancelAndJoin()
        runCurrent()
    }

    @Test
    fun `publishes under a root with a leading slash go out`() = runTest {
        val harness = createHarness(radioConfigRepository = radioConfigWithRoot("/msh"))
        val collector = startProxyCollection(harness.repository)
        runCurrent()

        harness.repository.publish("/msh/2/e/alpha/!12345678", byteArrayOf(1), retained = false)
        runCurrent()

        assertEquals(listOf("/msh/2/e/alpha/!12345678"), harness.client.publishedMessages.map { it.topic })

        collector.cancelAndJoin()
        runCurrent()
    }

    @Test
    fun `publishes outside the root are dropped`() = runTest {
        val harness = createHarness(radioConfigRepository = radioConfigWithRoot("msh"))
        val collector = startProxyCollection(harness.repository)
        runCurrent()

        listOf("other/2/e/alpha/!12345678", "msh", "msh/", "msh2/2/e/alpha/!12345678", "msh/2/e/+/!12345678", "msh/#")
            .forEach { harness.repository.publish(it, byteArrayOf(1), retained = true) }
        runCurrent()

        assertEquals(emptyList(), harness.client.publishedMessages.map { it.topic })

        collector.cancelAndJoin()
        runCurrent()
    }

    // region MqttJsonPayload — keep the existing JSON contract tests.

    @Test
    fun `test json payload parsing`() {
        val jsonStr =
            """{"type":"text","from":12345678,"to":4294967295,"payload":"Hello World","hop_limit":3,"id":123,"time":1600000000}"""
        val json = Json { ignoreUnknownKeys = true }
        val payload = json.decodeFromString<MqttJsonPayload>(jsonStr)

        assertEquals("text", payload.type)
        assertEquals(12345678L, payload.from)
        assertEquals(4294967295L, payload.to)
        assertEquals("Hello World", payload.payload)
        assertEquals(3, payload.hopLimit)
        assertEquals(123L, payload.id)
        assertEquals(1600000000L, payload.time)
    }

    @Test
    fun `test json payload serialization`() {
        val payload =
            MqttJsonPayload(
                type = "text",
                from = 12345678,
                to = 4294967295,
                payload = "Hello World",
                hopLimit = 3,
                id = 123,
                time = 1600000000,
            )
        val json = Json { ignoreUnknownKeys = true }
        val jsonStr = json.encodeToString(MqttJsonPayload.serializer(), payload)

        assertTrue(jsonStr.contains("\"type\":\"text\""))
        assertTrue(jsonStr.contains("\"from\":12345678"))
        assertTrue(jsonStr.contains("\"payload\":\"Hello World\""))
    }

    // endregion

    // region isUndeliverableDownlink — Tier 1 drop filter for MQTT client-proxy downlink packets.

    private val usNum = 0x12345678
    private val usId = "!12345678"

    /** An envelope with both halves of the self-traffic decision set: who sent it, and who gatewayed it. */
    private fun selfEnvelope(from: Int, gatewayId: String): ByteArray =
        envelopeBytes(gatewayId = gatewayId, packet = MeshPacket.Builder().also { wb -> wb.from = from }.build())

    private fun envelopeBytes(
        channelId: String = "LongFast",
        gatewayId: String = "!aabbccdd",
        packet: MeshPacket? = MeshPacket.Builder().build(),
    ): ByteArray = ServiceEnvelope.ADAPTER.encode(
        ServiceEnvelope.Builder()
            .also { wb ->
                wb.packet = packet
                wb.channel_id = channelId
                wb.gateway_id = gatewayId
            }
            .build(),
    )

    @Test
    fun `payload-less packet is undeliverable`() {
        // The observed LongFast flood: a packet with neither decoded nor encrypted set.
        val bytes =
            envelopeBytes(
                packet =
                MeshPacket.Builder()
                    .also { wb ->
                        wb.from = 1
                        wb.to = 2
                    }
                    .build(),
            )
        assertTrue(isUndeliverableDownlink(bytes, myId = "!12345678"))
    }

    @Test
    fun `decoded packet is deliverable`() {
        val bytes =
            envelopeBytes(packet = MeshPacket.Builder().also { wb -> wb.decoded = Data.Builder().build() }.build())
        assertFalse(isUndeliverableDownlink(bytes, myId = "!12345678"))
    }

    @Test
    fun `encrypted packet is deliverable`() {
        val bytes =
            envelopeBytes(
                packet = MeshPacket.Builder().also { wb -> wb.encrypted = byteArrayOf(1, 2, 3).toByteString() }.build(),
            )
        assertFalse(isUndeliverableDownlink(bytes, myId = "!12345678"))
    }

    @Test
    fun `PKI payload-less packet is deliverable - guard`() {
        val bytes = envelopeBytes(channelId = "PKI", packet = MeshPacket.Builder().also { wb -> wb.from = 1 }.build())
        assertFalse(isUndeliverableDownlink(bytes, myId = "!12345678"))
    }

    @Test
    fun `own echo payload-less packet is deliverable - guard`() {
        val bytes =
            envelopeBytes(gatewayId = "!12345678", packet = MeshPacket.Builder().also { wb -> wb.from = 1 }.build())
        assertFalse(isUndeliverableDownlink(bytes, myId = "!12345678"))
    }

    @Test
    fun `a different gateway's payload-less packet is undeliverable`() {
        val bytes =
            envelopeBytes(gatewayId = "!deadbeef", packet = MeshPacket.Builder().also { wb -> wb.from = 1 }.build())
        assertTrue(isUndeliverableDownlink(bytes, myId = "!12345678"))
    }

    @Test
    fun `null myId does not suppress dropping`() {
        val bytes =
            envelopeBytes(gatewayId = "!deadbeef", packet = MeshPacket.Builder().also { wb -> wb.from = 1 }.build())
        assertTrue(isUndeliverableDownlink(bytes, myId = null))
    }

    @Test
    fun `packet-less envelope is deliverable - fail open`() {
        val bytes = envelopeBytes(packet = null)
        assertFalse(isUndeliverableDownlink(bytes, myId = "!12345678"))
    }

    @Test
    fun `garbage bytes are deliverable - fail open`() {
        // Non-protobuf bytes must never be dropped.
        val bytes = byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x42)
        assertFalse(isUndeliverableDownlink(bytes, myId = "!12345678"))
    }

    @Test
    fun `payload-less downlink stubs are dropped before forwarding`() = runTest {
        val harness = createHarness()
        val stub =
            envelopeBytes(
                packet =
                MeshPacket.Builder()
                    .also { wb ->
                        wb.from = 1
                        wb.to = 2
                    }
                    .build(),
            ) // no payload → dropped
        val real =
            envelopeBytes(
                packet = MeshPacket.Builder().also { wb -> wb.decoded = Data.Builder().build() }.build(),
            ) // has payload → forwarded

        val nextMessage = backgroundScope.async { harness.repository.proxyMessageFlow.first() }
        runCurrent()
        harness.client.emitMessage(MqttMessage(topic = "msh/2/e/alpha/node", payload = stub, retain = false))
        harness.client.emitMessage(MqttMessage(topic = "msh/2/e/alpha/node", payload = real, retain = false))

        // first() returns the first *forwarded* message; the stub was dropped, so it must be `real`.
        val proxyMessage = nextMessage.await()
        assertContentEquals(real, proxyMessage.data_?.toByteArray())
    }

    @Test
    fun `a binary downlink whose ToRadio exceeds the frame limit is dropped and the next one still flows`() = runTest {
        val harness = createHarness()
        val largestFitting = largestFittingProxyPayload(PROXY_TEST_TOPIC)
        val small = byteArrayOf(0x01, 0x23, 0x45)

        val next = backgroundScope.async { harness.repository.proxyMessageFlow.first() }
        runCurrent()
        harness.client.emitMessage(
            MqttMessage(
                topic = PROXY_TEST_TOPIC,
                payload = ByteArray(largestFitting + 1) { 0xFF.toByte() },
                retain = false,
            ),
        )
        harness.client.emitMessage(MqttMessage(topic = PROXY_TEST_TOPIC, payload = small, retain = false))

        assertContentEquals(small, next.await().data_?.toByteArray())
    }

    @Test
    fun `a binary downlink whose ToRadio is exactly the frame limit is forwarded`() = runTest {
        val harness = createHarness()
        val largestFitting = largestFittingProxyPayload(PROXY_TEST_TOPIC)

        val next = backgroundScope.async { harness.repository.proxyMessageFlow.first() }
        runCurrent()
        harness.client.emitMessage(
            MqttMessage(
                topic = PROXY_TEST_TOPIC,
                payload = ByteArray(largestFitting) { 0xFF.toByte() },
                retain = false,
            ),
        )

        assertEquals(largestFitting, next.await().data_?.size)
    }

    // The largest payload whose wrapped ToRadio still fits one frame, found against the encoder rather than assumed.
    private fun largestFittingProxyPayload(topic: String): Int = (0..600).last { size ->
        val toRadio =
            ToRadio.Builder()
                .also { wb ->
                    wb.mqttClientProxyMessage =
                        MqttClientProxyMessage.Builder()
                            .also { m ->
                                m.topic = topic
                                m.data_ = ByteArray(size) { 0xFF.toByte() }.toByteString()
                                m.retained = false
                            }
                            .build()
                }
                .build()
        ToRadio.ADAPTER.encodedSize(toRadio) <= WireFraming.MAX_PAYLOAD_SIZE
    }

    @Test
    fun `a json downlink larger than the frame limit is dropped and the next one still flows`() = runTest {
        val harness =
            createHarness(
                radioConfigRepository =
                FakeRadioConfigRepository().apply {
                    setLocalModuleConfigDirect(
                        LocalModuleConfig.Builder()
                            .also { wb ->
                                wb.mqtt =
                                    ModuleConfig.MQTTConfig.Builder().also { wb -> wb.json_enabled = true }.build()
                            }
                            .build(),
                    )
                },
            )
        fun json(text: String) = """{"type":"text","from":1,"to":2,"payload":"$text","hop_limit":3,"id":4,"time":5}"""
        val oversize = json("x".repeat(WireFraming.MAX_PAYLOAD_SIZE))
        val small = json("hello")

        val next = backgroundScope.async { harness.repository.proxyMessageFlow.first() }
        runCurrent()
        harness.client.emitMessage(
            MqttMessage(topic = "msh/2/json/alpha/node", payload = oversize.encodeToByteArray(), retain = false),
        )
        harness.client.emitMessage(
            MqttMessage(topic = "msh/2/json/alpha/node", payload = small.encodeToByteArray(), retain = false),
        )

        assertEquals(small, next.await().text)
    }

    @Test
    fun `channels whose names hold a wildcard or a slash get no subscription`() = runTest {
        fun channel(channelName: String) = ChannelSettings.Builder()
            .also { wb ->
                wb.name = channelName
                wb.downlink_enabled = true
                wb.psk = byteArrayOf(1).toByteString()
            }
            .build()
        val radioConfigRepository =
            FakeRadioConfigRepository().apply {
                setChannelSet(
                    ChannelSet.Builder()
                        .also { wb ->
                            wb.settings = listOf(channel("a+b"), channel("c#"), channel("d/e"), channel("fine"))
                        }
                        .build(),
                )
            }
        val harness = createHarness(radioConfigRepository = radioConfigRepository)

        val collector = startProxyCollection(harness.repository)
        runCurrent()

        assertEquals(
            listOf("msh/2/e/fine/+", "msh/2/e/PKI/+"),
            harness.client.subscribeCalls.single().map { it.topicFilter },
        )

        collector.cancel()
    }

    @Test
    fun `a 3 1 1 broker is subscribed without the MQTT 5 noLocal option`() = runTest {
        val client = FakeMqttClientSession().apply { negotiatedProtocolVersion = MqttProtocolVersion.V3_1_1 }
        val harness = createHarness(client = client)

        val collector = startProxyCollection(harness.repository)
        runCurrent()

        val subscriptions = harness.client.subscribeCalls.single()
        assertTrue(subscriptions.isNotEmpty(), "a 3.1.1 broker must still be subscribed")
        assertTrue(
            subscriptions.none { it.noLocal },
            "noLocal is an MQTT 5 option and makes the client reject the whole SUBSCRIBE on 3.1.1",
        )

        collector.cancel()
    }

    @Test
    fun `a 5 0 broker keeps noLocal so the broker does not echo our own uplink`() = runTest {
        val client = FakeMqttClientSession().apply { negotiatedProtocolVersion = MqttProtocolVersion.V5_0 }
        val harness = createHarness(client = client)

        val collector = startProxyCollection(harness.repository)
        runCurrent()

        val subscriptions = harness.client.subscribeCalls.single()
        assertTrue(subscriptions.isNotEmpty())
        assertTrue(subscriptions.all { it.noLocal })

        collector.cancel()
    }

    @Test
    fun `our own uplink returning via our own gateway is forwarded as firmware reads it as a local ack`() {
        val ours = selfEnvelope(from = usNum, gatewayId = usId)

        assertEquals(MqttSelfTraffic.FORWARD, classifyMqttSelfTraffic(ours, myId = usId))
    }

    @Test
    fun `our node id arriving via someone else's gateway is a forgery and is dropped`() {
        val forged = selfEnvelope(from = usNum, gatewayId = "!aabbccdd")

        assertEquals(MqttSelfTraffic.FORGED_SENDER, classifyMqttSelfTraffic(forged, myId = usId))
    }

    @Test
    fun `our own uplink of someone else's packet coming back is dropped`() {
        val bridged = selfEnvelope(from = 0xAABBCCDD.toInt(), gatewayId = usId)

        assertEquals(MqttSelfTraffic.OWN_UPLINK_ECHO, classifyMqttSelfTraffic(bridged, myId = usId))
    }

    @Test
    fun `an unrelated packet from an unrelated gateway is forwarded`() {
        val theirs = selfEnvelope(from = 0xAABBCCDD.toInt(), gatewayId = "!99887766")

        assertEquals(MqttSelfTraffic.FORWARD, classifyMqttSelfTraffic(theirs, myId = usId))
    }

    @Test
    fun `self-traffic classification fails open before the local node id is known`() {
        val ours = selfEnvelope(from = usNum, gatewayId = "!aabbccdd")

        assertEquals(MqttSelfTraffic.FORWARD, classifyMqttSelfTraffic(ours, myId = null))
    }

    @Test
    fun `self-traffic classification fails open on unparseable bytes`() {
        assertEquals(MqttSelfTraffic.FORWARD, classifyMqttSelfTraffic(byteArrayOf(-1, -1, -1, -1), myId = usId))
    }

    @Test
    fun `the json topic applies the same three-way rule`() {
        val us = usNum.toLong() and 0xFFFFFFFFL
        val them = 0xAABBCCDDL

        assertEquals(MqttSelfTraffic.FORWARD, classifyMqttJsonSelfTraffic(us, usId, usId))
        assertEquals(MqttSelfTraffic.FORGED_SENDER, classifyMqttJsonSelfTraffic(us, "!aabbccdd", usId))
        assertEquals(MqttSelfTraffic.OWN_UPLINK_ECHO, classifyMqttJsonSelfTraffic(them, usId, usId))
        assertEquals(MqttSelfTraffic.FORWARD, classifyMqttJsonSelfTraffic(them, "!99887766", usId))
    }

    @Test
    fun `the json topic fails open when the sender or local id is unknown`() {
        val us = usNum.toLong() and 0xFFFFFFFFL

        assertEquals(MqttSelfTraffic.FORWARD, classifyMqttJsonSelfTraffic(us, null, usId))
        assertEquals(MqttSelfTraffic.FORWARD, classifyMqttJsonSelfTraffic(us, usId, null))
    }

    // endregion

    private fun TestScope.createHarness(
        radioConfigRepository: FakeRadioConfigRepository = defaultRadioConfigRepository(),
        nodeRepository: FakeNodeRepository = FakeNodeRepository().apply { setMyId("!12345678") },
        client: FakeMqttClientSession = FakeMqttClientSession(),
    ): RepositoryHarness {
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val setups = mutableListOf<MqttClientSetup>()
        val repository =
            MQTTRepositoryImpl(
                radioConfigRepository = radioConfigRepository,
                nodeRepository = nodeRepository,
                buildConfigProvider = buildConfigProvider,
                dispatchers = CoroutineDispatchers(io = dispatcher, main = dispatcher, default = dispatcher),
                mqttClientFactory = { setup ->
                    setups += setup
                    client
                },
            )
        return RepositoryHarness(repository = repository, client = client, setups = setups)
    }

    private fun TestScope.startProxyCollection(repository: MQTTRepositoryImpl): Job = backgroundScope.launch {
        repository.proxyMessageFlow.collect {}
    }

    private fun defaultRadioConfigRepository(): FakeRadioConfigRepository = FakeRadioConfigRepository().apply {
        setChannelSet(
            ChannelSet.Builder()
                .also { wb ->
                    wb.settings =
                        listOf(
                            ChannelSettings.Builder()
                                .also { wb ->
                                    wb.name = "alpha"
                                    wb.downlink_enabled = true
                                    wb.psk = byteArrayOf(1).toByteString()
                                }
                                .build(),
                        )
                }
                .build(),
        )
    }

    private data class RepositoryHarness(
        val repository: MQTTRepositoryImpl,
        val client: FakeMqttClientSession,
        val setups: List<MqttClientSetup>,
    )

    private class FakeMqttClientSession : MqttClientSession {
        private val mutableMessages = MutableSharedFlow<MqttMessage>(extraBufferCapacity = 8)
        override val messages: Flow<MqttMessage> = mutableMessages
        override val connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected.Idle)
        override var negotiatedProtocolVersion: MqttProtocolVersion = MqttProtocolVersion.V5_0
        val connectCalls = mutableListOf<MqttEndpoint>()
        var opensEndpoints = true
        val subscribeCalls = mutableListOf<List<Subscription>>()
        val publishStarted = mutableListOf<MqttMessage>()
        val publishedMessages = mutableListOf<MqttMessage>()
        var closeCalls = 0
            private set

        private val connectFailures = ArrayDeque<Throwable>()
        private val subscribeFailures = ArrayDeque<Throwable>()
        private var publishGate: CompletableDeferred<Unit>? = null

        override fun opens(endpoint: MqttEndpoint): Boolean = opensEndpoints

        override suspend fun connect(endpoint: MqttEndpoint) {
            connectCalls += endpoint
            if (connectFailures.isNotEmpty()) throw connectFailures.removeFirst()
        }

        override suspend fun subscribe(subscriptions: List<Subscription>) {
            subscribeCalls += subscriptions
            if (subscribeFailures.isNotEmpty()) throw subscribeFailures.removeFirst()
        }

        override suspend fun publish(message: MqttMessage) {
            publishStarted += message
            publishGate?.await()
            publishedMessages += message
        }

        override suspend fun close() {
            closeCalls += 1
        }

        fun failConnectWith(throwable: Throwable) {
            connectFailures.addLast(throwable)
        }

        fun failSubscribeWith(throwable: Throwable) {
            subscribeFailures.addLast(throwable)
        }

        fun blockPublishesUntil(gate: CompletableDeferred<Unit>) {
            publishGate = gate
        }

        suspend fun emitMessage(message: MqttMessage) {
            mutableMessages.emit(message)
        }

        fun emitState(state: ConnectionState) {
            connectionState.value = state
        }
    }
}
