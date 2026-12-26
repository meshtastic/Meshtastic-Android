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

import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.atomicfu.atomic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.io.IOException
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecodingException
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.MqttJsonPayload
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.util.decodeOrNull
import org.meshtastic.core.model.util.subscribeList
import org.meshtastic.core.network.mqtt.MqttRootTopic
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.mqtt.ConnectionState
import org.meshtastic.mqtt.MqttClient
import org.meshtastic.mqtt.MqttEndpoint
import org.meshtastic.mqtt.MqttException
import org.meshtastic.mqtt.MqttLogLevel
import org.meshtastic.mqtt.MqttMessage
import org.meshtastic.mqtt.MqttProtocolVersion
import org.meshtastic.mqtt.QoS
import org.meshtastic.mqtt.ReasonCode
import org.meshtastic.mqtt.packet.Subscription
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.MqttClientProxyMessage
import org.meshtastic.proto.ServiceEnvelope
import org.meshtastic.proto.ToRadio
import org.meshtastic.sdk.WireFraming
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class MQTTRepositoryImpl(
    radioConfigRepository: RadioConfigRepository,
    private val nodeRepository: NodeRepository,
    private val buildConfigProvider: org.meshtastic.core.common.BuildConfigProvider,
    dispatchers: CoroutineDispatchers,
) : MQTTRepository {

    internal constructor(
        radioConfigRepository: RadioConfigRepository,
        nodeRepository: NodeRepository,
        buildConfigProvider: org.meshtastic.core.common.BuildConfigProvider,
        dispatchers: CoroutineDispatchers,
        mqttClientFactory: (MqttClientSetup) -> MqttClientSession,
    ) : this(
        radioConfigRepository = radioConfigRepository,
        nodeRepository = nodeRepository,
        buildConfigProvider = buildConfigProvider,
        dispatchers = dispatchers,
    ) {
        this.mqttClientFactory = mqttClientFactory
    }

    companion object {
        private const val DEFAULT_TOPIC_ROOT = "msh"
        private const val DEFAULT_TOPIC_LEVEL = "/2/e/"
        private const val JSON_TOPIC_LEVEL = "/2/json/"
        private const val DEFAULT_SERVER_ADDRESS = "mqtt.meshtastic.org"
        private val INITIAL_RECONNECT_DELAY = 1.seconds
        private val MAX_RECONNECT_DELAY = 30.seconds
        private const val RECONNECT_BACKOFF_MULTIPLIER = 2
    }

    private var mqttClientFactory: (MqttClientSetup) -> MqttClientSession = ::defaultMqttClientFactory
    private val scope = CoroutineScope(dispatchers.default + SupervisorJob())
    private val activeSession = MutableStateFlow<ActiveMqttSession?>(null)

    override val connectionState: StateFlow<ConnectionState> =
        activeSession
            .flatMapLatest { session -> session?.client?.connectionState ?: flowOf(ConnectionState.Disconnected.Idle) }
            .onEach(::logConnectionState)
            .stateIn(scope, SharingStarted.Eagerly, ConnectionState.Disconnected.Idle)

    override val subscriptionRefusal: StateFlow<MqttException.SubscriptionRefused?> =
        activeSession
            .flatMapLatest { session -> session?.subscriptionRefusal ?: flowOf(null) }
            .stateIn(scope, SharingStarted.Eagerly, null)

    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        ignoreUnknownKeys = true
        exceptionsWithDebugInfo = false
    }
    private val publishSemaphore = Semaphore(20)

    override fun disconnect() {
        Logger.i { "MQTT Disconnecting" }
        closeSession(takeActiveSession())
    }

    // json_enabled is deprecated in the protobuf schema but remains the only way to toggle MQTT JSON
    // publish/consume, so we must keep reading it until the firmware/proto provides a replacement.
    @Suppress("DEPRECATION")
    @OptIn(ExperimentalSerializationApi::class)
    override val proxyMessageFlow: Flow<MqttClientProxyMessage> = callbackFlow {
        // Append a per-connection random id. myId identifies the *node* (and is null →
        // "unknown" before the local node record loads), so it is not unique per client:
        // clients sharing a node id — and the whole "unknown" pool on the public broker —
        // evict each other (SESSION_TAKEN_OVER), storming reconnects. A fresh id per client
        // (captured for its lifetime, so auto-reconnects stay stable) prevents that.
        val ownerId = "MeshtasticAndroidMqttProxy-${nodeRepository.myId.value ?: "unknown"}-${Uuid.random()}"
        val channelSet = radioConfigRepository.channelSetFlow.first()
        val mqttConfig = radioConfigRepository.moduleConfigFlow.first().mqtt

        val rootTopic = mqttConfig?.root?.ifEmpty { DEFAULT_TOPIC_ROOT } ?: DEFAULT_TOPIC_ROOT

        // Every filter under a wildcard root is invalid, so retrying cannot help.
        if (MqttRootTopic.hasWildcard(rootTopic)) {
            Logger.w { "MQTT root topic contains a wildcard, stopping" }
            close(MqttRootWildcardException())
            return@callbackFlow
        }

        val rawAddress = mqttConfig?.address?.ifEmpty { DEFAULT_SERVER_ADDRESS } ?: DEFAULT_SERVER_ADDRESS
        val endpoint = resolveEndpoint(rawAddress, effectiveTlsEnabled(rawAddress, mqttConfig?.tls_enabled == true))

        val newClient =
            mqttClientFactory(
                MqttClientSetup(
                    ownerId = ownerId,
                    mqttConfig = mqttConfig,
                    logLevel = if (buildConfigProvider.isDebug) MqttLogLevel.DEBUG else MqttLogLevel.WARN,
                ),
            )
        // Retrying cannot help a broker the client has no transport for, so it ends here, as a rejection does.
        if (!newClient.opens(endpoint)) {
            Logger.w { "MQTT broker address needs a ws:// or wss:// URL on this platform, stopping" }
            newClient.close()
            close(MqttEndpointUnsupportedException())
            return@callbackFlow
        }
        val session = ActiveMqttSession(newClient, rootTopic)
        closeSession(replaceActiveSession(session))

        // Collect from the SharedFlow before connecting to avoid missing retained messages
        // that arrive immediately after SUBSCRIBE.
        launch { newClient.messages.collect { msg -> processMessage(msg) } }

        // Retry the initial connect with exponential backoff. Once established,
        // autoReconnect handles subsequent drops and re-subscribes internally.
        val connectJob =
            launch(start = CoroutineStart.LAZY) {
                var reconnectDelay = INITIAL_RECONNECT_DELAY
                while (isActiveSession(session)) {
                    val result = safeCatching {
                        if (!isActiveSession(session)) return@launch
                        Logger.i {
                            if (buildConfigProvider.isDebug) "MQTT Connecting to $endpoint" else "MQTT Connecting..."
                        }
                        newClient.connect(endpoint)
                        if (!isActiveSession(session)) return@launch
                        // Built here, not before connect: the option set depends on the version the broker accepted.
                        val subscriptions =
                            buildSubscriptions(
                                globalIds = channelSet.subscribeList,
                                rootTopic = rootTopic,
                                jsonEnabled = mqttConfig?.json_enabled == true,
                                version = newClient.negotiatedProtocolVersion,
                            )
                        if (subscriptions.isNotEmpty()) {
                            Logger.d { "MQTT subscribing to ${subscriptions.size} topics" }
                            subscribe(session, subscriptions)
                        }
                        Logger.i { "MQTT connected and subscribed" }
                    }
                    val failure = result.exceptionOrNull()
                    when {
                        result.isSuccess -> return@launch

                        failure is MqttException.ConnectionRejected && failure.isCredentialRejection() -> {
                            Logger.e(failure) { "MQTT connection rejected (unrecoverable), stopping" }
                            close(failure)
                            return@launch
                        }

                        else -> {
                            if (!isActiveSession(session)) return@launch
                            // Broker- and network-side failures are what this retry loop exists to absorb — an
                            // unreachable host, a TLS problem, a dropped connection, or a broker that violates the
                            // MQTT 5 spec (e.g. the topic-alias limit). None are defects in this app, and reporting
                            // every retry as a non-fatal drowned real regressions.
                            //
                            // Anything else landing here is unexpected — a fault in our own connect/subscribe setup
                            // rather than the peer's — so it keeps reporting.
                            if (failure.isExpectedMqttRetryFailure()) {
                                Logger.w(failure) { "MQTT connect failed, retrying in $reconnectDelay" }
                            } else {
                                Logger.e(failure) {
                                    "MQTT connect failed unexpectedly, retrying in $reconnectDelay"
                                }
                            }
                            delay(reconnectDelay)
                            reconnectDelay =
                                (reconnectDelay * RECONNECT_BACKOFF_MULTIPLIER).coerceAtMost(MAX_RECONNECT_DELAY)
                        }
                    }
                }
            }
        session.connectJob.value = connectJob
        if (isActiveSession(session)) {
            connectJob.start()
        } else {
            session.connectJob.getAndSet(null)?.cancel()
        }

        awaitClose {
            activeSession.compareAndSet(session, null)
            closeSession(session)
        }
    }

    // A refusal is the broker's verdict on a filter, not a failed attempt: the client keeps the filters it granted,
    // and retrying the connect would only draw the same SUBACK on a backoff for ever. Record it for the UI instead.
    private suspend fun subscribe(session: ActiveMqttSession, subscriptions: List<Subscription>) {
        try {
            session.client.subscribe(subscriptions)
        } catch (e: MqttException.SubscriptionRefused) {
            Logger.w {
                if (buildConfigProvider.isDebug) {
                    "MQTT broker refused ${e.refused.size} of ${subscriptions.size} topics: ${e.message}"
                } else {
                    "MQTT broker refused ${e.refused.size} of ${subscriptions.size} topics"
                }
            }
            session.subscriptionRefusal.value = e
        }
    }

    private fun replaceActiveSession(replacement: ActiveMqttSession): ActiveMqttSession? {
        while (true) {
            val current = activeSession.value
            if (activeSession.compareAndSet(current, replacement)) return current
        }
    }

    private fun takeActiveSession(): ActiveMqttSession? {
        while (true) {
            val current = activeSession.value ?: return null
            if (activeSession.compareAndSet(current, null)) return current
        }
    }

    private fun closeSession(session: ActiveMqttSession?) {
        if (session == null || !session.closeStarted.compareAndSet(expect = false, update = true)) return
        session.connectJob.getAndSet(null)?.cancel()
        scope.launch {
            safeCatching { session.client.close() }.onFailure { e -> Logger.w(e) { "MQTT clean disconnect failed" } }
        }
    }

    private fun isActiveSession(session: ActiveMqttSession): Boolean =
        !session.closeStarted.value && activeSession.value === session

    private fun logConnectionState(state: ConnectionState) {
        when (state) {
            ConnectionState.Connecting -> Logger.i { "MQTT connecting" }

            ConnectionState.Connected -> Logger.i { "MQTT connected" }

            is ConnectionState.Reconnecting -> {
                val errorDetail = state.lastError?.message?.let { ": $it" } ?: ""
                Logger.w { "MQTT reconnecting (attempt ${state.attempt}$errorDetail)" }
            }

            is ConnectionState.Disconnected -> {
                state.reason?.let { Logger.w { "MQTT disconnected: ${it.message}" } }
            }
        }
    }

    /**
     * Builds the SUBSCRIBE list for the protocol version the broker actually accepted.
     *
     * `noLocal` stops the broker echoing our own uplink back to us, but it is an MQTT 5 subscription option. The client
     * offers 5.0 and silently falls back to 3.1.1 when the broker refuses, and mqtt-client then rejects the whole
     * SUBSCRIBE with `IllegalArgumentException`. Because the failure is deterministic, the connect loop retried it
     * forever: 121,003 reported errors across 72 users in fourteen days, with MQTT never once working for them.
     *
     * On 3.1.1 the broker hands our own traffic back instead, which [classifyMqttSelfTraffic] sorts out. No
     * subscription at all is strictly worse.
     */
    private fun buildSubscriptions(
        globalIds: List<String>,
        rootTopic: String,
        jsonEnabled: Boolean,
        version: MqttProtocolVersion,
    ): List<Subscription> {
        val noLocal = version == MqttProtocolVersion.V5_0
        return buildList {
            globalIds.forEach { globalId ->
                // A name holding a wildcard or level separator would subscribe outside its own channel topic.
                if (!MqttRootTopic.isSubscribableChannelName(globalId)) {
                    Logger.w { "MQTT channel skipped: its name holds a wildcard or '/'" }
                    return@forEach
                }
                add(
                    Subscription(
                        "$rootTopic$DEFAULT_TOPIC_LEVEL$globalId/+",
                        maxQos = QoS.AT_LEAST_ONCE,
                        noLocal = noLocal,
                    ),
                )
                if (jsonEnabled) {
                    add(
                        Subscription(
                            "$rootTopic$JSON_TOPIC_LEVEL$globalId/+",
                            maxQos = QoS.AT_LEAST_ONCE,
                            noLocal = noLocal,
                        ),
                    )
                }
            }
            add(
                Subscription(
                    "$rootTopic$DEFAULT_TOPIC_LEVEL$PKI_CHANNEL_ID/+",
                    maxQos = QoS.AT_LEAST_ONCE,
                    noLocal = noLocal,
                ),
            )
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun ProducerScope<MqttClientProxyMessage>.processMessage(msg: MqttMessage) {
        val topic = msg.topic
        val payload = msg.payload.toByteArray()

        if (topic.contains("/json/")) {
            try {
                val jsonStr = payload.decodeToString()
                val decoded = json.decodeFromString<MqttJsonPayload>(jsonStr)
                val selfTraffic = classifyMqttJsonSelfTraffic(decoded.from, decoded.sender, nodeRepository.myId.value)
                if (selfTraffic != MqttSelfTraffic.FORWARD) {
                    Logger.d { "MQTT json dropped ($selfTraffic)" }
                } else {
                    forwardIfFits(
                        MqttClientProxyMessage.Builder()
                            .also { wb ->
                                wb.topic = topic
                                wb.text = jsonStr
                                wb.retained = msg.retain
                            }
                            .build(),
                    )
                }
            } catch (e: JsonDecodingException) {
                // Warn, not error: a non-conforming payload recurs for as long as a busy public broker
                // stays subscribed, not an app defect worth a non-fatal per message.
                Logger.w(e) { "Failed to parse MQTT JSON: ${e.shortMessage} (path: ${e.path})" }
            } catch (e: SerializationException) {
                Logger.w(e) { "Failed to parse MQTT JSON: ${e.message}" }
            } catch (e: IllegalArgumentException) {
                Logger.w(e) { "Failed to parse MQTT JSON: ${e.message}" }
            }
        } else {
            val myId = nodeRepository.myId.value
            val selfTraffic = classifyMqttSelfTraffic(payload, myId)
            when {
                // A broker that negotiated MQTT 3.1.1 cannot honour `noLocal`, so our own traffic comes straight
                // back. Only two of the three self-traffic cases are worth dropping - our own uplink returning is
                // what firmware reads as a local ack, so it is relayed. See [classifyMqttSelfTraffic].
                selfTraffic == MqttSelfTraffic.FORGED_SENDER ->
                    Logger.w { "MQTT packet claiming our node id via another gateway dropped" }

                selfTraffic == MqttSelfTraffic.OWN_UPLINK_ECHO -> Logger.d { "MQTT own-uplink echo dropped" }

                // Drop provably-undeliverable downlink packets before spending BLE bandwidth on
                // them. In client-proxy mode the public broker floods payload-less packet-header
                // stubs the node can only decrypt-fail and discard; stopping them here saves BLE
                // airtime, a decrypt attempt, and a node-side warning per packet.
                isUndeliverableDownlink(payload, myId) ->
                    Logger.d {
                        if (buildConfigProvider.isDebug) {
                            "MQTT downlink dropped (no payload): $topic"
                        } else {
                            "MQTT downlink dropped (no payload)"
                        }
                    }

                else ->
                    forwardIfFits(
                        MqttClientProxyMessage.Builder()
                            .also { wb ->
                                wb.topic = topic
                                wb.data_ = payload.toByteString()
                                wb.retained = msg.retain
                            }
                            .build(),
                    )
            }
        }
    }

    /** Forwards [message] only when the `ToRadio` that wraps it fits one phone API frame. */
    private fun ProducerScope<MqttClientProxyMessage>.forwardIfFits(message: MqttClientProxyMessage) {
        val toRadio = ToRadio.Builder().also { wb -> wb.mqttClientProxyMessage = message }.build()
        val encodedSize = ToRadio.ADAPTER.encodedSize(toRadio)
        if (encodedSize > WireFraming.MAX_PAYLOAD_SIZE) {
            Logger.w { "MQTT downlink dropped: $encodedSize-byte ToRadio over the phone API frame limit" }
        } else {
            trySend(message)
        }
    }

    override fun publish(topic: String, data: ByteArray, retained: Boolean) {
        scope.launch {
            publishSemaphore.withPermit {
                val session = activeSession.value
                if (session == null || !isActiveSession(session)) {
                    Logger.w {
                        if (buildConfigProvider.isDebug) {
                            "MQTT publish to $topic dropped: client not connected"
                        } else {
                            "MQTT publish dropped: client not connected"
                        }
                    }
                    return@withPermit
                }
                if (!MqttRootTopic.isUnder(session.rootTopic, topic)) {
                    Logger.w { "MQTT publish dropped: topic is outside the root" }
                    return@withPermit
                }
                safeCatching {
                    session.client.publish(
                        MqttMessage(topic = topic, payload = data, qos = QoS.AT_LEAST_ONCE, retain = retained),
                    )
                }
                    .onFailure { e ->
                        Logger.w(e) {
                            if (buildConfigProvider.isDebug) {
                                "MQTT publish to $topic failed"
                            } else {
                                "MQTT publish (${data.size} bytes) failed"
                            }
                        }
                    }
            }
        }
    }
}

/** [rootTopic] is the root the subscriptions were built under, fixed for the life of the session. */
private class ActiveMqttSession(val client: MqttClientSession, val rootTopic: String) {
    val closeStarted = atomic(false)
    val connectJob = atomic<Job?>(null)
    val subscriptionRefusal = MutableStateFlow<MqttException.SubscriptionRefused?>(null)
}

/**
 * `true` only for CONNACK reason codes where retrying can never help — the broker examined our credentials or client
 * identity and refused them.
 *
 * A [MqttException.ConnectionRejected] can still carry a *transient* broker verdict (`SERVER_BUSY`,
 * `SERVER_UNAVAILABLE`, `CONNECTION_RATE_EXCEEDED`), which must stay in the retry loop rather than stop the proxy with
 * a "check credentials" dialog. Public so `MqttManagerImpl` in `:core:data` can phrase its user-facing error from the
 * same classification.
 */
fun MqttException.ConnectionRejected.isCredentialRejection(): Boolean = when (reasonCode) {
    ReasonCode.BAD_USER_NAME_OR_PASSWORD,
    ReasonCode.NOT_AUTHORIZED,
    ReasonCode.BAD_AUTHENTICATION_METHOD,
    ReasonCode.CLIENT_IDENTIFIER_NOT_VALID,
    ReasonCode.BANNED,
    -> true

    else -> false
}

/**
 * `true` when an MQTT connect/subscribe failure is one the retry loop is designed to absorb, rather than a defect worth
 * reporting to Crashlytics/Datadog.
 *
 * Covers the MQTT client's own sealed error hierarchy — a lost connection, and protocol violations by the broker such
 * as an inbound topic alias above the advertised maximum — plus transport-level I/O failures (unreachable host, TLS,
 * socket reset). All are peer- or network-side and not actionable by this app.
 *
 * Deliberately narrow: an unexpected exception escaping our own client/state setup is a real bug and must keep
 * reporting, so anything outside these families returns `false`.
 */
private fun Throwable?.isExpectedMqttRetryFailure(): Boolean = when (this) {
    null -> false
    is MqttException -> true
    is IOException -> true
    else -> false
}

internal data class MqttClientSetup(
    val ownerId: String,
    val mqttConfig: ModuleConfig.MQTTConfig?,
    val logLevel: MqttLogLevel,
)

internal interface MqttClientSession {
    val messages: Flow<MqttMessage>
    val connectionState: StateFlow<ConnectionState>

    /** The version the broker accepted, valid only after [connect] returns. */
    val negotiatedProtocolVersion: MqttProtocolVersion

    /** Whether this client has a transport for [endpoint]; a browser's has none for TCP. */
    fun opens(endpoint: MqttEndpoint): Boolean = true

    suspend fun connect(endpoint: MqttEndpoint)

    suspend fun subscribe(subscriptions: List<Subscription>)

    suspend fun publish(message: MqttMessage)

    suspend fun close()
}

private class DefaultMqttClientSession(private val delegate: MqttClient) : MqttClientSession {
    override val messages: Flow<MqttMessage> = delegate.messages
    override val connectionState: StateFlow<ConnectionState> = delegate.connectionState

    // Read through on every access: the client resets it on connect and preserves it across auto-reconnects.
    override val negotiatedProtocolVersion: MqttProtocolVersion
        get() = delegate.negotiatedProtocolVersion

    override fun opens(endpoint: MqttEndpoint): Boolean = endpoint.isOpenableHere()

    override suspend fun connect(endpoint: MqttEndpoint) {
        delegate.connect(endpoint)
    }

    override suspend fun subscribe(subscriptions: List<Subscription>) {
        delegate.subscribe(subscriptions)
    }

    override suspend fun publish(message: MqttMessage) {
        delegate.publish(message)
    }

    override suspend fun close() {
        delegate.close()
    }
}

private fun defaultMqttClientFactory(setup: MqttClientSetup): MqttClientSession = DefaultMqttClientSession(
    MqttClient(setup.ownerId) {
        // mqtt-client 0.4.0 makes transport a required SPI: the client throws at connect if unset.
        // TCP/TLS (the default) + WebSocket off web, WebSocket only on web; all get the same private-CA trust
        // hook so the grant stays scoped to this socket — see [mqttTlsConfig].
        val tls = mqttTlsConfig()
        transportFactory = mqttTransportFactory(tls)
        keepAliveSeconds = MQTT_PROXY_KEEPALIVE_SECONDS
        // Some brokers send topic aliases even when the client allows none, a protocol error that drops the
        // connection; accepting a few keeps them working. A 3.1.1 fallback drops the offer.
        topicAliasMaximum = MQTT_TOPIC_ALIAS_MAXIMUM
        autoReconnect = true
        val (user, pass) = effectiveCredentials(setup.mqttConfig)
        username = user
        pass?.let { password(it) }
        logger = KermitMqttLogger()
        // WARN for production: the library emits endpoint addresses and topic strings at
        // INFO level. WARN messages (reconnect, timeout, retry) contain no PII and are
        // exactly the signals needed for production diagnostics.
        logLevel = setup.logLevel
    },
)

private const val MQTT_TOPIC_ALIAS_MAXIMUM = 32

// The keepalive of the short-lived clients (probe, topic sampler). Public so MqttManagerImpl's probe in
// :core:data can set one — some brokers reject a keepalive-0 CONNECT (misleadingly, as
// CLIENT_IDENTIFIER_NOT_VALID).
const val MQTT_KEEPALIVE_SECONDS = 30

// The proxy runs for hours behind a dark screen, where a late ping costs the connection: the broker drops a
// client silent for 1.5x this.
private const val MQTT_PROXY_KEEPALIVE_SECONDS = 300
private const val MQTT_PORT_PLAIN = 1883
private const val MQTT_PORT_TLS = 8883

/**
 * Resolve a user-supplied broker address into an [MqttEndpoint].
 *
 * Address resolution rules:
 * - If [rawAddress] already contains a URI scheme (`scheme://…`), parse it directly via [MqttEndpoint.parse] and
 *   respect whatever transport / port the user encoded.
 * - Otherwise wrap it as a TCP endpoint using standard MQTT ports: port 8883 if [tlsEnabled] is `true`, port 1883
 *   otherwise. This allows standard MQTT brokers to work out of the box.
 *
 * Extracted as a top-level function so [MQTTRepositoryImplTest] can exercise every branch without spinning up the full
 * repository, and so `MqttManagerImpl` (in `:core:data`) can reuse the same parsing rules for the probe API. Visibility
 * is `public` because Kotlin's `internal` is scoped per Gradle module.
 */
fun resolveEndpoint(rawAddress: String, tlsEnabled: Boolean): MqttEndpoint = if (rawAddress.contains("://")) {
    MqttEndpoint.parse(rawAddress)
} else {
    val scheme = if (tlsEnabled) "ssl" else "tcp"
    val defaultPort = if (tlsEnabled) MQTT_PORT_TLS else MQTT_PORT_PLAIN
    // Preserve the user-supplied port (if any) instead of naively appending the default.
    val hostAndPort = if (rawAddress.contains(":")) rawAddress else "$rawAddress:$defaultPort"
    MqttEndpoint.parse("$scheme://$hostAndPort")
}

private const val DEFAULT_PUBLIC_SERVER = "mqtt.meshtastic.org"

// The public broker's well-known credentials, same values as the firmware's Default.h.
private const val DEFAULT_MQTT_USERNAME = "meshdev"
private const val DEFAULT_MQTT_PASSWORD = "large4cats"

/**
 * Mirrors the firmware's `PubSubConfig` rule: an empty `address` means "the public broker with its well-known
 * credentials", substituting username and password together with the server — the stored username/password are ignored
 * in that case, whatever they contain. Substituting only the address (as this repository does for the endpoint) while
 * passing the stored empty credentials through makes the proxy connect anonymously, which the public broker rejects
 * with BAD_USER_NAME_OR_PASSWORD — surfaced to the user as a bogus "check credentials" error on configs the firmware
 * itself connects with happily. Empty-address configs occur in the wild: lockdown-enabled firmware hands
 * unauthenticated clients a zeroed MQTTConfig.
 */
internal fun effectiveCredentials(config: ModuleConfig.MQTTConfig?): Pair<String?, String?> =
    if (config?.address.isNullOrEmpty()) {
        DEFAULT_MQTT_USERNAME to DEFAULT_MQTT_PASSWORD
    } else {
        config.username to config.password
    }

fun effectiveTlsEnabled(address: String, tlsEnabled: Boolean): Boolean =
    tlsEnabled || extractHost(address).equals(DEFAULT_PUBLIC_SERVER, ignoreCase = true)

/**
 * Extracts the bare hostname from an address that may include a scheme, port, or path. Examples:
 * - `mqtt.meshtastic.org` → `mqtt.meshtastic.org`
 * - `mqtt.meshtastic.org:1883` → `mqtt.meshtastic.org`
 * - `tcp://mqtt.meshtastic.org:1883` → `mqtt.meshtastic.org`
 * - `ssl://mqtt.meshtastic.org` → `mqtt.meshtastic.org`
 */
internal fun extractHost(address: String): String {
    val afterScheme =
        if (address.contains("://")) {
            address.substringAfter("://")
        } else {
            address
        }
    // Remove path (if any), then remove port
    return afterScheme.substringBefore("/").substringBefore(":")
}

private const val PKI_CHANNEL_ID = "PKI"

/** What to do with a downlink envelope once its `from` and `gateway_id` are compared against this device. */
internal enum class MqttSelfTraffic {
    /** Not self-traffic, or our own uplink returning, which firmware reads as delivery. Relay it. */
    FORWARD,

    /** Our `from` via someone else's gateway: only a peer could have published it. Drop. */
    FORGED_SENDER,

    /** Our gateway id on someone else's packet: our own uplink of their traffic. We already have it. Drop. */
    OWN_UPLINK_ECHO,
}

/**
 * Classifies a downlink envelope by comparing both `from` and `gateway_id` against this device.
 *
 * `gateway_id` alone is not enough, and the three cases pull in different directions:
 * - **ours via us** - our uplink returning. Firmware turns it into a local ack, so it must be relayed; the broker
 *   echoes back only what it accepted, which is what makes it meaningful.
 * - **ours via another gateway** - nothing legitimate produces this. `ReliableRouter` checks only `p->from` before
 *   generating an implicit ack, so a peer that publishes a packet carrying our `from` manufactures a delivery receipt
 *   for a message that was never delivered.
 * - **theirs via us** - our own uplink of traffic we bridged, coming back. Relaying it would spend phone-API and BLE
 *   bandwidth handing the node a packet it just gave us.
 *
 * This mirrors `MqttFraming.toCanonical` in meshtastic-node-kmp, which is the closest reading of the firmware rules we
 * have. Fails open: unparseable bytes, a packet-less envelope, or an unknown local node id all forward as before.
 */
internal fun classifyMqttSelfTraffic(payload: ByteArray, myId: String?): MqttSelfTraffic {
    val envelope = myId?.let { ServiceEnvelope.ADAPTER.decodeOrNull(payload) }
    val from = envelope?.packet?.from

    return if (myId == null || from == null) {
        MqttSelfTraffic.FORWARD
    } else {
        selfTrafficOf(fromUs = NodeAddress.numToDefaultId(from) == myId, viaUs = envelope.gateway_id == myId)
    }
}

/** The shared decision behind both classifiers, so the two topics cannot drift apart. */
private fun selfTrafficOf(fromUs: Boolean, viaUs: Boolean): MqttSelfTraffic = when {
    fromUs && !viaUs -> MqttSelfTraffic.FORGED_SENDER
    !fromUs && viaUs -> MqttSelfTraffic.OWN_UPLINK_ECHO
    else -> MqttSelfTraffic.FORWARD
}

/**
 * The JSON-topic counterpart of [classifyMqttSelfTraffic]. `sender` is the gateway id and `from` the originating node.
 */
internal fun classifyMqttJsonSelfTraffic(from: Long, sender: String?, myId: String?): MqttSelfTraffic =
    if (myId == null || sender == null) {
        MqttSelfTraffic.FORWARD
    } else {
        selfTrafficOf(fromUs = NodeAddress.numToDefaultId(from.toInt()) == myId, viaUs = sender == myId)
    }

/**
 * Returns true when a downlink [ServiceEnvelope] is provably un-usable by the node and should be dropped before
 * forwarding over BLE (MQTT client-proxy mode).
 *
 * Fails open — returns false (forward) for anything it cannot positively prove undeliverable: unparseable bytes,
 * traffic on the `PKI` channel (public-key-encrypted direct messages the node accepts without first decrypting), a
 * packet-less envelope, or any packet that actually carries a payload. Our own uplink returning still reaches this
 * function and is guarded here, because firmware reads it as a local ack; [classifyMqttSelfTraffic] has already dropped
 * the other two self-traffic cases. The only drop case is Tier 1: a [MeshPacket] with neither `decoded` nor `encrypted`
 * set — no legitimate Meshtastic packet is payload-less.
 *
 * Extracted as an internal top-level function so [MQTTRepositoryImplTest] can exercise every branch without spinning up
 * the full repository.
 *
 * @param payload the raw MQTT payload bytes (a serialized ServiceEnvelope on the binary topic).
 * @param myId this device's node id in `!xxxxxxxx` hex form, or null before the local node loads.
 */
internal fun isUndeliverableDownlink(payload: ByteArray, myId: String?): Boolean {
    // Decode without a logger: this is fail-open and, on a public broker, may see arbitrary bytes on the binary
    // topic. Passing Logger would emit a warn log per unparseable downlink — expensive noise for an expected case.
    val envelope = ServiceEnvelope.ADAPTER.decodeOrNull(payload) ?: return false // fail open on garbage
    // Guards — never drop: PKI-channel traffic (accepted without decryption) or our own echoed-back
    // packets (used as implicit ACKs).
    val isGuarded = envelope.channel_id == PKI_CHANNEL_ID || (myId != null && envelope.gateway_id == myId)
    // Tier 1: a packet with neither `decoded` nor `encrypted` carries nothing the node can use.
    // A packet-less envelope (packet == null) has nothing to prove, so it is treated as deliverable.
    val packet = envelope.packet
    val hasNoPayload = packet != null && packet.decoded == null && packet.encrypted == null
    return hasNoPayload && !isGuarded
}
