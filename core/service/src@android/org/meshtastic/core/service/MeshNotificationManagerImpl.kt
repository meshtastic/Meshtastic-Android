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

import android.app.Notification
import android.content.Context
import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.common.di.ServiceScope
import org.meshtastic.core.common.state.RadioOperation
import org.meshtastic.core.common.state.RadioOperationLock
import org.meshtastic.core.common.util.LocaleUnitsProvider
import org.meshtastic.core.common.util.MetricFormatter
import org.meshtastic.core.common.util.NumberFormatter
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.common.util.nowSeconds
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.model.Channel
import org.meshtastic.core.model.FirmwareUpdateNotice
import org.meshtastic.core.model.MeshBeaconOffer
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.alert.AlertLevel
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.model.noiseFloorOrNull
import org.meshtastic.core.model.util.toDistanceString
import org.meshtastic.core.navigation.NotificationDeepLinks
import org.meshtastic.core.repository.FirmwareUpdateProgress
import org.meshtastic.core.repository.FirmwareUpdateStatusRepository
import org.meshtastic.core.repository.LiveUpdateMode
import org.meshtastic.core.repository.LiveUpdatePrefs
import org.meshtastic.core.repository.MeshNotificationManager
import org.meshtastic.core.repository.MeshPrefs
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PublicAlertNotice
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.repository.SERVICE_NOTIFY_ID
import org.meshtastic.core.repository.notificationId
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.channel
import org.meshtastic.core.resources.connected
import org.meshtastic.core.resources.connecting
import org.meshtastic.core.resources.connection_failed
import org.meshtastic.core.resources.device_sleeping
import org.meshtastic.core.resources.disconnected
import org.meshtastic.core.resources.disconnecting
import org.meshtastic.core.resources.discovery_scan_in_progress
import org.meshtastic.core.resources.firmware_update_available
import org.meshtastic.core.resources.firmware_update_in_progress
import org.meshtastic.core.resources.firmware_update_notification_android
import org.meshtastic.core.resources.live_update_direct
import org.meshtastic.core.resources.live_update_distance
import org.meshtastic.core.resources.live_update_heard
import org.meshtastic.core.resources.live_update_heard_now
import org.meshtastic.core.resources.live_update_hops
import org.meshtastic.core.resources.live_update_nodes_online
import org.meshtastic.core.resources.live_update_signal
import org.meshtastic.core.resources.live_update_stop_action
import org.meshtastic.core.resources.live_update_unread
import org.meshtastic.core.resources.local_stats_bad
import org.meshtastic.core.resources.local_stats_battery
import org.meshtastic.core.resources.local_stats_diagnostics_prefix
import org.meshtastic.core.resources.local_stats_dropped
import org.meshtastic.core.resources.local_stats_heap
import org.meshtastic.core.resources.local_stats_heap_value
import org.meshtastic.core.resources.local_stats_nodes
import org.meshtastic.core.resources.local_stats_noise
import org.meshtastic.core.resources.local_stats_relays
import org.meshtastic.core.resources.local_stats_traffic
import org.meshtastic.core.resources.local_stats_uptime
import org.meshtastic.core.resources.local_stats_utilization
import org.meshtastic.core.resources.low_battery_message
import org.meshtastic.core.resources.low_battery_title
import org.meshtastic.core.resources.mark_as_read
import org.meshtastic.core.resources.mesh_beacon_notification_body
import org.meshtastic.core.resources.mesh_beacon_notification_title
import org.meshtastic.core.resources.meshtastic_app_name
import org.meshtastic.core.resources.new_nodes_seen_count
import org.meshtastic.core.resources.no_local_stats
import org.meshtastic.core.resources.notification_reaction_to
import org.meshtastic.core.resources.powered
import org.meshtastic.core.resources.reconnecting
import org.meshtastic.core.resources.reply
import org.meshtastic.core.resources.transparent_mode_banner_title
import org.meshtastic.core.resources.transparent_mode_send_blocked
import org.meshtastic.core.resources.unknown_username
import org.meshtastic.core.resources.you
import org.meshtastic.proto.ClientNotification
import org.meshtastic.proto.DeviceMetrics
import org.meshtastic.proto.LocalStats
import org.meshtastic.proto.Telemetry
import org.meshtastic.sdk.ConnectionState
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit
import kotlin.time.TimeSource
import org.meshtastic.core.repository.Notification as MeshNotification

/**
 * Manages the creation and display of all app notifications.
 *
 * This class decides what to show, on which channel and under which (tag, id), as [NotificationSpec]s; the
 * [NotificationSystem] turns each into a platform notification. It centralizes notification logic for new messages,
 * alerts, and service status changes.
 */
@Suppress("TooManyFunctions", "LongParameterList", "LargeClass")
@OptIn(ExperimentalCoroutinesApi::class)
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class MeshNotificationManagerImpl
internal constructor(
    private val system: NotificationSystem,
    private val strings: NotificationText,
    private val packetRepository: Lazy<PacketRepository>,
    private val nodeRepository: Lazy<NodeRepository>,
    private val conversationShortcutPublisher: Lazy<ConversationShortcutPublisher>,
    private val radioConfigRepository: Lazy<RadioConfigRepository>,
    private val radioOperationLock: RadioOperationLock,
    private val firmwareUpdateStatusRepository: FirmwareUpdateStatusRepository,
    private val liveUpdatePrefs: LiveUpdatePrefs,
    private val meshPrefs: MeshPrefs,
    private val localeUnitsProvider: LocaleUnitsProvider,
    private val scope: ServiceScope,
    newNodeClock: TimeSource.WithComparableMarks,
) : MeshNotificationManager {

    @Inject
    constructor(
        context: Context,
        packetRepository: Lazy<PacketRepository>,
        nodeRepository: Lazy<NodeRepository>,
        conversationShortcutPublisher: Lazy<ConversationShortcutPublisher>,
        radioConfigRepository: Lazy<RadioConfigRepository>,
        radioOperationLock: RadioOperationLock,
        firmwareUpdateStatusRepository: FirmwareUpdateStatusRepository,
        liveUpdatePrefs: LiveUpdatePrefs,
        meshPrefs: MeshPrefs,
        localeUnitsProvider: LocaleUnitsProvider,
        scope: ServiceScope,
    ) : this(
        system = AndroidNotificationSystem(context),
        strings = ComposeNotificationText,
        packetRepository = packetRepository,
        nodeRepository = nodeRepository,
        conversationShortcutPublisher = conversationShortcutPublisher,
        radioConfigRepository = radioConfigRepository,
        radioOperationLock = radioOperationLock,
        firmwareUpdateStatusRepository = firmwareUpdateStatusRepository,
        liveUpdatePrefs = liveUpdatePrefs,
        meshPrefs = meshPrefs,
        localeUnitsProvider = localeUnitsProvider,
        scope = scope,
        newNodeClock = ElapsedRealtimeTimeSource,
    )

    companion object {
        const val MAX_BATTERY_LEVEL = 100

        private const val MAX_HISTORY_MESSAGES = 10
        private const val MIN_CONTEXT_MESSAGES = 3

        /** Newest rows read per notification: [MAX_HISTORY_MESSAGES] unread, with room for our replies between them. */
        private const val HISTORY_QUERY_LIMIT = 50
        private const val SNIPPET_LENGTH = 30
        private const val GROUP_KEY_MESSAGES = "org.meshtastic.app.GROUP_MESSAGES"
        private const val SUMMARY_ID = 1
        private const val STATS_UPDATE_MINUTES = 15
        private val STATS_UPDATE_INTERVAL = STATS_UPDATE_MINUTES.minutes
        private const val BULLET = "• "

        // Notification tags namespace the numeric IDs per notification type. Without them every type shares one
        // integer ID space, so unrelated notifications can clobber each other (e.g. a node whose num == 101 would
        // overwrite the foreground-service notification, or num == 1 the group summary). notify()/cancel() must use
        // the same (tag, id) pair.
        private const val TAG_MESSAGE = "message"

        /**
         * Fully-qualified name of the bubble host, as a string to avoid a module dependency back onto `:androidApp`.
         */
        private const val BUBBLE_ACTIVITY_CLASS = "org.meshtastic.app.BubbleActivity"

        /** Roughly a phone's lower half — enough conversation to reply in without covering what is underneath. */
        private const val BUBBLE_DESIRED_HEIGHT_DP = 600
        private const val TAG_MESSAGE_SUMMARY = "message_summary"
        private const val TAG_WAYPOINT = "waypoint"
        private const val TAG_REACTION = "reaction"
        private const val TAG_ALERT = "alert"
        private const val TAG_NEW_NODE = "new_node"
        private const val NEW_NODES_ID = 1
        private const val MAX_NEW_NODE_LINES = 5

        /** Without a group of its own, androidx moves each silent update into its "silent" group and back. */
        private const val GROUP_KEY_NEW_NODES = "org.meshtastic.app.GROUP_NEW_NODES"
        private const val TAG_LOW_BATTERY = "low_battery"
        private const val TAG_CLIENT = "client"
        private const val TAG_MESH_BEACON = "mesh_beacon"
        private const val TAG_FIRMWARE_UPDATE = "firmware_update"
        private const val TAG_RECONNECT_BLOCKED = "reconnect_blocked"
        private const val RECONNECT_BLOCKED_ID = 1
        private const val PUBLIC_ALERT_ID = 1
        private const val TAG_ALERT_SENDER_REQUEST = "alert_sender_request"
        private const val ALERT_SENDER_REQUEST_ID = 1
        private val CHANNEL_LABEL_TIMEOUT = 2.seconds
        private const val THUMBS_UP = "👍"
        private const val CONNECTIONS_REQUEST_CODE = 0x4C55
        private const val STOP_LIVE_UPDATE_REQUEST_CODE = 0x4C56
        private const val LIVE_UPDATE_SEPARATOR = " · "
        private val LIVE_UPDATE_MIN_INTERVAL = 2.seconds
        private val TRACK_NODE_TICK = 1.minutes
        private const val SECONDS_PER_MINUTE = 60L
        private const val SECONDS_PER_HOUR = 3_600L
        private const val SECONDS_PER_DAY = 86_400L
        private const val MILLIS_PER_SECOND = 1_000L
    }

    private data class ServiceNotificationSnapshot(
        val state: ConnectionState,
        val localStats: LocalStats?,
        val deviceMetrics: DeviceMetrics?,
        val previousMessage: String?,
        val nextUpdateAt: Long,
        val activeOperations: Set<RadioOperation> = emptySet(),
        val firmwareProgress: FirmwareUpdateProgress? = null,
        val liveUpdate: LiveUpdateReading? = null,
    )

    /** What a running Live Update shows; null while it is off. */
    private sealed interface LiveUpdateReading {
        data class MeshStatus(val nodesOnline: Int, val nodesTotal: Int, val unread: Int, val radioBattery: Int?) :
            LiveUpdateReading

        /** [tick] changes once a minute so the elapsed "heard" text and chip age without a node update. */
        data class TrackNode(val node: Node, val ourNode: Node?, val tick: Int) : LiveUpdateReading
    }

    /** [message] is the stats text to fall back on later; a firmware-progress render keeps the previous one. */
    private data class RenderedServiceNotification(val notification: NotificationSpec, val message: String?)

    /** Circular, node-colored avatar holding the sender's full short name (e.g. "2c3d"), not just its first letter. */
    private fun avatarOf(node: Node) =
        AvatarSpec(node.user.short_name, node.colors.second, node.colors.first, AvatarKind.Label)

    /** Adaptive variant, for notification bubbles, which the system masks to its own shape. */
    private fun bubbleAvatarOf(node: Node) =
        AvatarSpec(node.user.short_name, node.colors.second, node.colors.first, AvatarKind.Adaptive)

    private fun deepLink(path: String, requestCode: Int) =
        TapTarget.DeepLink(NotificationDeepLinks.uri(path), requestCode)

    override fun clearNotifications() = synchronized(lowBatteryLock) {
        lowBatteryEpisodes.clear()
        system.cancelAll()
    }

    /**
     * Guarantees the foreground-service channel synchronously, because the orchestrator posts the service notification
     * right after this returns, then creates the rest off the calling thread. Every post awaits [ensureChannels].
     */
    override fun initChannels() {
        system.removeChannels(NotificationChannels.LEGACY_CATEGORY_IDS)
        ensureServiceChannel()
        scope.launch { ensureChannels() }
    }

    /** Creates the service channel under the app label if it is missing; [ensureChannels] later gives it its name. */
    private fun ensureServiceChannel() {
        if (system.hasChannel(NotificationChannelSpec.Service.id)) return
        // The platform throws for a channel whose group does not exist yet, and this runs before ensureChannels.
        system.createGroups(listOf(GroupLabel(NotificationChannelSpec.Service.group, applicationLabel)))
        system.createChannels(listOf(ChannelLabel(NotificationChannelSpec.Service, applicationLabel, description = "")))
    }

    private val channelsMutex = Mutex()
    private var channelsReady = false

    private class ChannelLabels(
        val groups: Map<NotificationChannelGroupSpec, String>,
        val names: Map<NotificationChannelSpec, String>,
        val descriptions: Map<NotificationChannelSpec, String>,
    )

    private suspend fun resolveChannelLabels() = ChannelLabels(
        groups = NotificationChannelGroupSpec.entries.associateWith { strings.string(it.nameRes) },
        names = NotificationChannelSpec.entries.associateWith { strings.string(it.nameRes) },
        descriptions = NotificationChannelSpec.entries.associateWith { strings.string(it.descriptionRes) },
    )

    /**
     * Creates every channel group and channel, once per process. Re-creating an existing channel only refreshes its
     * name, description and (if it had none) group, so this also carries a locale change and the grouping onto installs
     * whose channels predate them.
     *
     * Label loading is bounded: a boot broadcast posts through here with seconds to live, and a channel under the app
     * label beats no notification. Such a pass does not count as done, so the next post puts the real labels on.
     */
    internal suspend fun ensureChannels() = channelsMutex.withLock {
        if (channelsReady) return@withLock
        val labels = withTimeoutOrNull(CHANNEL_LABEL_TIMEOUT) { safeCatching { resolveChannelLabels() }.getOrNull() }
        system.createGroups(
            NotificationChannelGroupSpec.entries.map { GroupLabel(it, labels?.groups?.get(it) ?: applicationLabel) },
        )
        system.createChannels(
            NotificationChannelSpec.entries.map { spec ->
                ChannelLabel(
                    spec,
                    name = labels?.names?.get(spec) ?: applicationLabel,
                    description = labels?.descriptions?.get(spec).orEmpty(),
                )
            },
        )
        channelsReady = labels != null
    }

    /** Whether a post on [spec] would reach the user: app notifications on, and the channel not blocked. */
    private fun canPost(spec: NotificationChannelSpec): Boolean =
        system.notificationsEnabled() && !system.isBlocked(spec.id)

    private val serviceNotificationLock = Any()
    private val lowBatteryLock = Any()

    /** Each node in a low-battery episode, mapped to that episode's identity; guarded by [lowBatteryLock]. */
    private val lowBatteryEpisodes = mutableMapOf<Int, Any>()
    private val applicationLabel: String
        get() = system.applicationLabel

    private var cachedDeviceMetrics: DeviceMetrics? = null
    private var cachedLocalStats: LocalStats? = null
    private var nextStatsUpdateMillis: Long = 0
    private var cachedMessage: String? = null
    private var cachedServiceNotification: NotificationSpec? = null
    private var cachedLiveUpdate: LiveUpdateReading? = null

    /** The platform notification built from the cached spec, so each `startForeground` reuses one `when` stamp. */
    private var builtService: Pair<NotificationSpec, Notification>? = null

    /** Test seam for the wall clock the tracked node's elapsed time is measured against. */
    internal var clockSeconds: () -> Long = { nowSeconds }
    private val serviceNotificationSnapshots =
        MutableSharedFlow<ServiceNotificationSnapshot>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    init {
        scope.launch { serviceNotificationSnapshots.collectLatest(::renderAndPostServiceNotification) }
        // A long operation changes the notification without any connection-state change to piggyback on — a
        // firmware update in particular deselects the device, so the state alone would read "Disconnected".
        scope.launch {
            radioOperationLock.holders.collect { holders ->
                synchronized(serviceNotificationLock) {
                    val last = serviceNotificationSnapshots.replayCache.lastOrNull() ?: return@synchronized
                    serviceNotificationSnapshots.tryEmit(last.copy(activeOperations = holders.values.toSet()))
                }
            }
        }
        scope.launch {
            firmwareUpdateStatusRepository.progress.collect { progress ->
                synchronized(serviceNotificationLock) {
                    val last = serviceNotificationSnapshots.replayCache.lastOrNull() ?: return@synchronized
                    serviceNotificationSnapshots.tryEmit(last.copy(firmwareProgress = progress))
                }
            }
        }
        scope.launch {
            liveUpdatePrefs.mode.flatMapLatest(::liveUpdateReadings).distinctUntilChanged().collect { reading ->
                synchronized(serviceNotificationLock) {
                    cachedLiveUpdate = reading
                    val last = serviceNotificationSnapshots.replayCache.lastOrNull() ?: return@synchronized
                    serviceNotificationSnapshots.tryEmit(last.copy(liveUpdate = reading))
                }
            }
        }
        scope.launch {
            LiveUpdateGuard(
                prefs = liveUpdatePrefs,
                nodes = { nodeRepository.value.nodeDBbyNum },
                selectedAddress = meshPrefs.deviceAddress,
                radioOperationLock = radioOperationLock,
            )
                .run()
        }
    }

    private fun liveUpdateReadings(mode: LiveUpdateMode): Flow<LiveUpdateReading?> = when (mode) {
        LiveUpdateMode.Off -> flowOf(null)

        LiveUpdateMode.MeshStatus -> {
            val nodes = nodeRepository.value
            combine(
                nodes.onlineNodeCount,
                nodes.totalNodeCount,
                packetRepository.value.getUnreadCountTotal(),
                nodes.ourNodeInfo.map { it?.deviceMetrics?.battery_level }.distinctUntilChanged(),
            ) { online, total, unread, battery ->
                LiveUpdateReading.MeshStatus(online, total, unread, battery)
            }
                .throttleLatest(LIVE_UPDATE_MIN_INTERVAL)
        }

        is LiveUpdateMode.TrackNode -> {
            val nodes = nodeRepository.value
            combine(
                nodes.nodeDBbyNum.map { it[mode.nodeNum] }.distinctUntilChanged(),
                nodes.ourNodeInfo,
                ticks(TRACK_NODE_TICK),
            ) { node, ourNode, tick ->
                node?.let { LiveUpdateReading.TrackNode(it, ourNode, tick) }
            }
                .throttleLatest(LIVE_UPDATE_MIN_INTERVAL)
        }
    }

    /**
     * Returns the last-built service state notification, or an immediately available application-label fallback. This
     * method is used by [MeshService] for [android.app.Service.startForeground], so it must not wait for Compose
     * Multiplatform resource loading.
     */
    fun getServiceNotification(): Notification {
        val spec = serviceNotificationSpec()
        return synchronized(serviceNotificationLock) {
            builtService?.takeIf { it.first === spec }?.second ?: system.build(spec).also { builtService = spec to it }
        }
    }

    internal fun serviceNotificationSpec(): NotificationSpec {
        ensureServiceChannel()
        val cached = synchronized(serviceNotificationLock) { cachedServiceNotification }
        return cached ?: createServiceStateNotification(name = applicationLabel, message = null, nextUpdateAt = 0)
    }

    // region Public Notification Methods
    override fun updateServiceStateNotification(state: ConnectionState, telemetry: Telemetry?) {
        synchronized(serviceNotificationLock) {
            serviceNotificationSnapshots.tryEmit(captureServiceNotificationSnapshot(state, telemetry))
        }
    }

    /**
     * Renders service notifications in one ordered collector. [collectLatest] cancels obsolete resource work and does
     * not start the next renderer until the previous block has completed, so Binder notification posts cannot overtake
     * one another and leave stale text visible.
     */
    private suspend fun renderAndPostServiceNotification(snapshot: ServiceNotificationSnapshot) {
        safeCatching {
            val rendered = renderServiceNotification(snapshot)
            postServiceNotification(rendered.notification, rendered.message)
        }
            .onFailure { ex ->
                Logger.e(ex) { "Failed to render service notification resources" }
                val fallback =
                    createServiceStateNotification(
                        name = applicationLabel,
                        message = snapshot.previousMessage,
                        nextUpdateAt = snapshot.nextUpdateAt,
                    )
                safeCatching { postServiceNotification(fallback, snapshot.previousMessage) }
                    .onFailure { Logger.e(it) { "Failed to post fallback service notification" } }
            }
    }

    /** Updates the foreground fallback cache before posting the same notification through Android's Binder API. */
    private fun postServiceNotification(notification: NotificationSpec, message: String?) {
        synchronized(serviceNotificationLock) {
            cachedMessage = message
            cachedServiceNotification = notification
        }
        system.notify(null, SERVICE_NOTIFY_ID, notification)
    }

    private fun captureServiceNotificationSnapshot(
        state: ConnectionState,
        telemetry: Telemetry?,
    ): ServiceNotificationSnapshot {
        telemetry?.let { currentTelemetry ->
            currentTelemetry.local_stats?.let { stats ->
                cachedLocalStats = stats
                nextStatsUpdateMillis = nowMillis + STATS_UPDATE_INTERVAL.inWholeMilliseconds
            }
            currentTelemetry.device_metrics?.let { metrics -> cachedDeviceMetrics = metrics }
        }

        // Seed from database if the in-memory telemetry cache is empty after a process or transport restart.
        if (cachedLocalStats == null || cachedDeviceMetrics == null) {
            val repo = nodeRepository.value
            val myNodeNum = repo.myNodeInfo.value?.myNodeNum
            if (cachedDeviceMetrics == null && myNodeNum != null) {
                cachedDeviceMetrics = repo.nodeDBbyNum.value[myNodeNum]?.deviceMetrics
            }
            if (cachedLocalStats == null) {
                cachedLocalStats = repo.localStats.value.takeIf { it.uptime_seconds != 0 }
            }
        }

        return ServiceNotificationSnapshot(
            state = state,
            localStats = cachedLocalStats,
            deviceMetrics = cachedDeviceMetrics,
            previousMessage = cachedMessage,
            nextUpdateAt = nextStatsUpdateMillis,
            activeOperations = radioOperationLock.activeOperations,
            firmwareProgress = firmwareUpdateStatusRepository.progress.value,
            liveUpdate = cachedLiveUpdate,
        )
    }

    private suspend fun renderServiceNotification(snapshot: ServiceNotificationSnapshot): RenderedServiceNotification {
        snapshot.firmwareProgress?.let { progress ->
            val notification =
                createFirmwareProgressNotification(
                    title = strings.string(Res.string.firmware_update_in_progress),
                    detail = strings.resolve(progress.message),
                    percent = progress.percent,
                )
            return RenderedServiceNotification(notification, message = snapshot.previousMessage)
        }
        // A held operation outranks the connection state. During a firmware update the device is deliberately
        // deselected, so the state alone would report "Disconnected" over a flash that is running perfectly.
        val title =
            snapshot.activeOperations.notificationTitleResource()?.let { strings.string(it) }
                ?: when (snapshot.state) {
                    is ConnectionState.Connected ->
                        strings.string(Res.string.meshtastic_app_name) + ": " + strings.string(Res.string.connected)

                    ConnectionState.Disconnected -> strings.string(Res.string.disconnected)

                    ConnectionState.Disconnecting -> strings.string(Res.string.disconnecting)

                    is ConnectionState.DeviceSleeping -> strings.string(Res.string.device_sleeping)

                    is ConnectionState.Connecting,
                    is ConnectionState.Configuring,
                    -> strings.string(Res.string.connecting)

                    is ConnectionState.Reconnecting -> strings.string(Res.string.reconnecting)

                    is ConnectionState.Failed -> strings.string(Res.string.connection_failed)
                }

        return snapshot.liveUpdate?.let { reading ->
            val notification =
                when (reading) {
                    is LiveUpdateReading.MeshStatus -> createMeshStatusLiveUpdate(title, snapshot.state, reading)
                    is LiveUpdateReading.TrackNode -> createTrackedNodeLiveUpdate(title, snapshot.state, reading)
                }
            RenderedServiceNotification(notification, message = snapshot.previousMessage)
        } ?: renderServiceStateNotification(title, snapshot)
    }

    private suspend fun renderServiceStateNotification(
        title: String,
        snapshot: ServiceNotificationSnapshot,
    ): RenderedServiceNotification {
        val freshMessage =
            when {
                snapshot.localStats != null ->
                    snapshot.localStats.formatToStringSuspend(snapshot.deviceMetrics?.battery_level)

                snapshot.deviceMetrics != null -> snapshot.deviceMetrics.formatToStringSuspend()

                else -> null
            }
        val message = freshMessage ?: snapshot.previousMessage ?: strings.string(Res.string.no_local_stats)
        return RenderedServiceNotification(
            notification = createServiceStateNotification(title, message, snapshot.nextUpdateAt),
            message = message,
        )
    }

    override suspend fun updateMessageNotification(
        contactKey: String,
        name: String,
        message: String,
        isBroadcast: Boolean,
        channelName: String?,
        isSilent: Boolean,
    ) {
        showConversationNotification(contactKey, isBroadcast, channelName, conversationName = name, isSilent = isSilent)
    }

    override suspend fun updateReactionNotification(
        contactKey: String,
        name: String,
        emoji: String,
        isBroadcast: Boolean,
        channelName: String?,
        isSilent: Boolean,
    ) {
        ensureChannels()
        val spec =
            NotificationSpec(
                channel = NotificationChannelSpec.Reactions,
                tap = openMessageTarget(contactKey),
                title = name,
                text = emoji,
                category = Notification.CATEGORY_MESSAGE,
                visibility = Notification.VISIBILITY_PRIVATE,
                autoCancel = true,
                silent = isSilent,
            )
        system.notify(TAG_REACTION, contactKey.hashCode(), spec)
    }

    override suspend fun updateWaypointNotification(
        contactKey: String,
        name: String,
        message: String,
        waypointId: Int,
        isSilent: Boolean,
    ) {
        ensureChannels()
        val notification = createWaypointNotification(name, message, waypointId, isSilent)
        system.notify(TAG_WAYPOINT, contactKey.hashCode(), notification)
    }

    private suspend fun showConversationNotification(
        contactKey: String,
        isBroadcast: Boolean,
        channelName: String?,
        conversationName: String,
        isSilent: Boolean = false,
    ) {
        ensureChannels()
        // The notification takes its title and group style from the channel name alone, so a broadcast whose channel
        // did not resolve (no channel set, or an index it no longer has) falls back to the generic label, never to
        // conversationName, which is the sender's name there.
        val title =
            channelName?.takeIf { it.isNotBlank() } ?: if (isBroadcast) strings.string(Res.string.channel) else null
        // Publish (or refresh) a long-lived conversation shortcut before the notification references it, so Android can
        // rank the notification in the shade's Conversations section and expose it to Android Auto/Wear. A channel
        // labels a broadcast conversation; a direct message is labelled by the other participant's name.
        conversationShortcutPublisher.value.ensureConversationShortcut(contactKey, title ?: conversationName)

        val ourNode = nodeRepository.value.ourNodeInfo.value
        val history =
            packetRepository.value
                .getMessagesFrom(contactKey, limit = HISTORY_QUERY_LIMIT, includeFiltered = false) { nodeId ->
                    if (nodeId == NodeAddress.ID_LOCAL) {
                        ourNode ?: nodeRepository.value.getNode(nodeId)
                    } else {
                        nodeRepository.value.getNode(nodeId.orEmpty())
                    }
                }
                // Null only when the conversation's database query hit a corrupt page. Cancelling still resolves a
                // reply's RemoteInput spinner, which only a re-post or a cancel clears.
                .firstOrNull() ?: return cancelMessageNotification(contactKey)

        val unread = history.filter { !it.read }
        val displayHistory =
            if (unread.size < MIN_CONTEXT_MESSAGES) {
                history.take(MIN_CONTEXT_MESSAGES).reversed()
            } else {
                unread.take(MAX_HISTORY_MESSAGES).reversed()
            }

        if (displayHistory.isEmpty()) return

        val notification =
            createConversationNotification(
                contactKey = contactKey,
                isBroadcast = isBroadcast,
                channelName = title,
                history = displayHistory,
                isSilent = isSilent,
            )
        system.notify(TAG_MESSAGE, contactKey.hashCode(), notification)
        showGroupSummary()
    }

    private suspend fun showGroupSummary(justCancelledId: Int? = null) {
        // Exclude the summary itself by its group-summary flag rather than by id, so a conversation whose
        // contactKey.hashCode() happens to equal SUMMARY_ID is still counted as an active conversation.
        // Also exclude a conversation we just cancelled: activeNotifications does not reflect a cancel() issued
        // moments earlier, so without this the summary would be rebuilt from stale state and orphaned in the shade
        // (and Android Auto) after the last message is dismissed via reply / mark-as-read.
        val activeNotifications =
            system.activeNotifications().filter {
                it.group == GROUP_KEY_MESSAGES &&
                    !it.isGroupSummary &&
                    !(it.tag == TAG_MESSAGE && it.id == justCancelledId)
            }

        // No conversations left — drop the summary too, otherwise it lingers in Android Auto after the
        // last message notification is cancelled (e.g. on reply / mark-as-read).
        if (activeNotifications.isEmpty()) {
            system.cancel(TAG_MESSAGE_SUMMARY, SUMMARY_ID)
            return
        }

        // InboxStyle, not MessagingStyle: the summary has no reply or mark-as-read actions, and Android Auto takes a
        // MessagingStyle notification for a conversation it can answer.
        val you = strings.string(Res.string.you)
        val lines = activeNotifications.mapNotNull { active ->
            // Prefer the child's real MessagingStyle: its latest message carries the actual sender, so the line
            // reads "Hawk Ridge: …" rather than the conversation title.
            val latest = active.latestMessage
            val sender = latest?.sender ?: latest?.let { you }
            if (sender != null && latest != null) {
                "$sender: ${latest.text}"
            } else if (active.title != null && active.text != null) {
                "${active.title}: ${active.text}"
            } else {
                null
            }
        }
        val appName = strings.string(Res.string.meshtastic_app_name)

        val summary =
            NotificationSpec(
                channel = NotificationChannelSpec.DirectMessages,
                tap = deepLink(NotificationDeepLinks.MESSAGES, SUMMARY_ID),
                title = appName,
                text = lines.lastOrNull(),
                style = StyleSpec.Inbox(appName, lines),
                group = GROUP_KEY_MESSAGES,
                groupSummary = true,
                // Only the child conversation notifications alert; without this the summary (posted on a HIGH channel)
                // can buzz a second time for every message.
                groupAlertChildrenOnly = true,
                autoCancel = true,
            )

        system.notify(TAG_MESSAGE_SUMMARY, SUMMARY_ID, summary)
    }

    override suspend fun showAlertNotification(contactKey: String, name: String, alert: String) {
        ensureChannels()
        system.notify(TAG_ALERT, contactKey.hashCode(), createAlertNotification(contactKey, name, alert))
    }

    override suspend fun showPublicAlertNotification(notice: PublicAlertNotice) {
        ensureChannels()
        system.notify(publicAlertTag(notice.key), PUBLIC_ALERT_ID, createPublicAlertNotification(notice))
    }

    override fun cancelPublicAlertNotification(key: String) = system.cancel(publicAlertTag(key), PUBLIC_ALERT_ID)

    override suspend fun showAlertSenderRequestNotification(title: String, message: String, silent: Boolean) {
        ensureChannels()
        val notification =
            NotificationSpec(
                silent = silent,
                channel = NotificationChannelSpec.PublicAlertImportant,
                tap = deepLink(NotificationDeepLinks.ALERT_SENDERS, ALERT_SENDER_REQUEST_ID),
                category = Notification.CATEGORY_STATUS,
                autoCancel = true,
                title = title,
                text = message,
                style = StyleSpec.BigText(message),
            )
        system.notify(TAG_ALERT_SENDER_REQUEST, ALERT_SENDER_REQUEST_ID, notification)
    }

    override fun cancelAlertSenderRequestNotification() =
        system.cancel(TAG_ALERT_SENDER_REQUEST, ALERT_SENDER_REQUEST_ID)

    override suspend fun showTransparentModeSendBlocked(contactKey: String) = showAlertNotification(
        contactKey,
        strings.string(Res.string.transparent_mode_banner_title),
        strings.string(Res.string.transparent_mode_send_blocked),
    )

    override suspend fun showMeshBeaconNotification(offer: MeshBeaconOffer) {
        ensureChannels()
        val title = strings.string(Res.string.mesh_beacon_notification_title)
        val message = offer.message.ifBlank { strings.string(Res.string.mesh_beacon_notification_body) }
        val notification =
            NotificationSpec(
                channel = NotificationChannelSpec.MeshBeacon,
                tap = deepLink(NotificationDeepLinks.MESH_BEACON, offer.fromNodeNum),
                category = Notification.CATEGORY_RECOMMENDATION,
                autoCancel = true,
                title = title,
                text = message,
                style = StyleSpec.BigText(message),
            )
        system.notify(TAG_MESH_BEACON, offer.fromNodeNum, notification)
    }

    private val newNodeDigest = NewNodeDigest(newNodeClock)
    private val newNodeMutex = Mutex()

    /** One notification stands for every new node since the user last cleared it, so a busy mesh is not a stream. */
    override suspend fun showNewNodeSeenNotification(node: Node, title: String) {
        ensureChannels()
        newNodeMutex.withLock {
            val listed = system.isActive(TAG_NEW_NODE, NEW_NODES_ID)
            val post = newNodeDigest.add(NewNodeDigest.Entry(node.num, title, node.effectiveLongName), listed)
            system.notify(TAG_NEW_NODE, NEW_NODES_ID, createNewNodesNotification(post.nodes, alert = post.alert))
        }
    }

    /** Runs after any post already holding the lock, so a node posted before its retirement is still taken out. */
    override fun cancelNewNodeNotification(nodeNum: Int) {
        scope.launch {
            newNodeMutex.withLock {
                val remaining =
                    newNodeDigest.remove(nodeNum, system.isActive(TAG_NEW_NODE, NEW_NODES_ID)) ?: return@withLock
                if (remaining.isEmpty()) {
                    system.cancel(TAG_NEW_NODE, NEW_NODES_ID)
                } else {
                    system.notify(TAG_NEW_NODE, NEW_NODES_ID, createNewNodesNotification(remaining, alert = false))
                }
            }
        }
    }

    /**
     * Recovery and device switches end an episode from separate work, so a post that was still resolving its text when
     * its episode ended must not land afterwards: it posts only while the episode it started in is current.
     */
    override suspend fun notifyLowBattery(node: Node, isRemote: Boolean) {
        val (episode, firstReading) =
            synchronized(lowBatteryLock) {
                lowBatteryEpisodes[node.num]?.let { it to false }
                    ?: Any().also { lowBatteryEpisodes[node.num] = it }.let { it to true }
            }
        var posted = false
        try {
            ensureChannels()
            val notification = createLowBatteryNotification(node, isRemote)
            beforeLowBatteryPost?.invoke()
            synchronized(lowBatteryLock) {
                if (lowBatteryEpisodes[node.num] !== episode) return
                val showing = system.isActive(TAG_LOW_BATTERY, node.num)
                if (firstReading || showing) system.notify(TAG_LOW_BATTERY, node.num, notification)
                posted = true
            }
        } finally {
            // A first reading that failed before posting ends its own episode, so the next low reading tries again.
            if (firstReading && !posted) synchronized(lowBatteryLock) { lowBatteryEpisodes.remove(node.num, episode) }
        }
    }

    /** Test seam run between building a low-battery notification and posting it, to race a recovery in. */
    internal var beforeLowBatteryPost: (() -> Unit)? = null

    override suspend fun showClientNotification(
        clientNotification: ClientNotification,
        title: String,
        severity: MeshNotification.Type,
    ) {
        ensureChannels()
        val message = clientNotification.message
        val warning = severity == MeshNotification.Type.Warning || severity == MeshNotification.Type.Error
        val notification =
            NotificationSpec(
                channel = NotificationChannelSpec.Client,
                category = if (warning) Notification.CATEGORY_ERROR else Notification.CATEGORY_STATUS,
                autoCancel = true,
                title = title,
                text = message,
                style = StyleSpec.BigText(message),
                // The firmware repeats this advisory on every position request; the tray slot is stable across
                // repeats (see notificationId), so only the first one should sound.
                onlyAlertOnce = clientNotification.isProtectedPositionAdvisory(),
            )
        system.notify(TAG_CLIENT, clientNotification.notificationId(), notification)
    }

    override fun clearClientNotification(clientNotification: ClientNotification) =
        system.cancel(TAG_CLIENT, clientNotification.notificationId())

    override fun suppressClientNotificationModal(clientNotification: ClientNotification): Boolean =
        clientNotification.isProtectedPositionAdvisory()

    override suspend fun showFirmwareUpdateNotification(notice: FirmwareUpdateNotice): Boolean {
        ensureChannels()
        if (!canPost(NotificationChannelSpec.DeviceStatus)) return false
        val message =
            strings.string(Res.string.firmware_update_notification_android, notice.currentVersion, notice.stableVersion)
        val id = notice.notificationKey.hashCode()
        val notification =
            NotificationSpec(
                channel = NotificationChannelSpec.DeviceStatus,
                tap = deepLink(NotificationDeepLinks.FIRMWARE_UPDATE, id),
                category = Notification.CATEGORY_RECOMMENDATION,
                autoCancel = true,
                title = strings.string(Res.string.firmware_update_available),
                text = message,
                style = StyleSpec.BigText(message),
            )
        system.notify(TAG_FIRMWARE_UPDATE, id, notification)
        return true
    }

    override suspend fun showReconnectBlockedNotification(title: String, message: String): Boolean {
        ensureChannels()
        if (!canPost(NotificationChannelSpec.DeviceStatus)) return false
        val notification =
            NotificationSpec(
                channel = NotificationChannelSpec.DeviceStatus,
                tap = deepLink(NotificationDeepLinks.CONNECTIONS, RECONNECT_BLOCKED_ID),
                category = Notification.CATEGORY_ERROR,
                autoCancel = true,
                title = title,
                text = message,
                style = StyleSpec.BigText(message),
            )
        system.notify(TAG_RECONNECT_BLOCKED, RECONNECT_BLOCKED_ID, notification)
        return true
    }

    override suspend fun cancelMessageNotification(contactKey: String) {
        val id = contactKey.hashCode()
        system.cancel(TAG_MESSAGE, id)
        system.cancel(TAG_REACTION, id)
        // Rebuild (or clear) the group summary so it doesn't keep showing the dismissed conversation in Android Auto.
        // Pass the id we just cancelled so a stale activeNotifications snapshot doesn't keep the summary alive.
        showGroupSummary(justCancelledId = id)
    }

    /**
     * Re-posts the conversation silently after an inline reply, so the notification updates in place with the sent
     * reply appended (the read context becomes historic, the reply is the visible latest message) instead of
     * disappearing. Re-posting under the same (tag, id) is also what resolves the RemoteInput spinner.
     */
    override suspend fun refreshConversationAfterReply(contactKey: String) {
        val isBroadcast = contactKey.contains(NodeAddress.ID_BROADCAST)
        val conversationName: String
        var channelName: String? = null
        if (isBroadcast) {
            // Resolve the effective channel name (an empty primary shows its modem-preset name, e.g. "LongFast").
            // Null only when the channel set's query hit a corrupt page; the reply still refreshes, titled generically.
            val channelSet = radioConfigRepository.value.channelSetFlow.firstOrNull()
            val lora = channelSet?.lora_config ?: Channel.default.loraConfig
            val index = contactKey.substringBefore(NodeAddress.ID_BROADCAST).toIntOrNull()
            channelName = index?.let { channelSet?.settings?.getOrNull(it) }?.let { Channel(it, lora).name }
            // Never fall back to the raw contactKey for user-facing labels (privacy-first convention).
            conversationName = channelName ?: strings.string(Res.string.channel)
        } else {
            // DM contactKey is "<channelIndex><userId>" where userId starts at the '!'.
            val userId = "!" + contactKey.substringAfter("!", missingDelimiterValue = "")
            val peer = nodeRepository.value.nodeDBbyNum.value.values.find { it.user.id == userId }
            conversationName =
                peer?.effectiveLongName?.takeIf { it.isNotBlank() } ?: strings.string(Res.string.unknown_username)
        }
        showConversationNotification(contactKey, isBroadcast, channelName, conversationName, isSilent = true)
    }

    override fun cancelLowBatteryNotification(nodeNum: Int) = synchronized(lowBatteryLock) {
        lowBatteryEpisodes.remove(nodeNum)
        system.cancel(TAG_LOW_BATTERY, nodeNum)
    }

    // endregion

    // region Notification Creation
    private fun createServiceStateNotification(name: String, message: String?, nextUpdateAt: Long?): NotificationSpec {
        val countdownTo = nextUpdateAt?.takeIf { it > nowMillis }
        return NotificationSpec(
            channel = NotificationChannelSpec.Service,
            category = Notification.CATEGORY_SERVICE,
            ongoing = true,
            // Android 12+ may defer FGS notifications ~10s; show immediately so the user watching a
            // "Connecting…" state gets feedback right away.
            foregroundImmediate = true,
            title = name,
            showWhen = true,
            // First line of message is used for collapsed view, ensure it doesn't have a bullet
            text = message?.substringBefore("\n")?.removePrefix(BULLET),
            style = message?.let { StyleSpec.BigText(it) },
            whenMillis = countdownTo,
            countdownChronometer = countdownTo != null,
        )
    }

    /**
     * A flash is a start-to-end journey the user may background, so the service notification asks to be promoted to a
     * Live Update while one runs. The platform grants it only on a channel above MIN and with
     * POST_PROMOTED_NOTIFICATIONS; elsewhere this is an ordinary ongoing progress notification.
     */
    private fun createFirmwareProgressNotification(title: String, detail: String, percent: Int?): NotificationSpec =
        NotificationSpec(
            channel = NotificationChannelSpec.Service,
            category = Notification.CATEGORY_PROGRESS,
            ongoing = true,
            onlyAlertOnce = true,
            foregroundImmediate = true,
            title = title,
            text = detail,
            style = StyleSpec.Progress(percent),
            requestPromotedOngoing = true,
            shortCriticalText = percent?.let { MetricFormatter.percent(it) },
        )

    private suspend fun createMeshStatusLiveUpdate(
        title: String,
        state: ConnectionState,
        reading: LiveUpdateReading.MeshStatus,
    ): NotificationSpec {
        val lines = buildList {
            add(strings.string(Res.string.live_update_nodes_online, reading.nodesOnline, reading.nodesTotal))
            add(strings.string(Res.string.live_update_unread, reading.unread))
            reading.radioBattery?.let { add(batteryText(it)) }
        }
        val chip = "${reading.nodesOnline}/${reading.nodesTotal}".takeIf { state is ConnectionState.Connected }
        return createLiveUpdateNotification(
            title = title,
            subText = null,
            lines = lines,
            chip = chip,
            tap = deepLink(NotificationDeepLinks.CONNECTIONS, CONNECTIONS_REQUEST_CODE),
        )
    }

    private suspend fun createTrackedNodeLiveUpdate(
        connectionTitle: String,
        state: ConnectionState,
        reading: LiveUpdateReading.TrackNode,
    ): NotificationSpec {
        val node = reading.node
        val battery = node.deviceMetrics.battery_level
        val heardSecondsAgo = (clockSeconds() - node.lastHeard).coerceAtLeast(0).takeIf { node.lastHeard > 0 }
        val lines = buildList {
            battery?.let { add(batteryText(it)) }
            if (node.snrOrNull != null || node.rssiOrNull != null) {
                add(
                    strings.string(
                        Res.string.live_update_signal,
                        MetricFormatter.snr(node.snrOrNull),
                        MetricFormatter.rssi(node.rssiOrNull),
                    ),
                )
            }
            heardSecondsAgo?.let { add(heardText(node.lastHeard, it)) }
            when {
                node.hopsAway == 0 -> add(strings.string(Res.string.live_update_direct))
                node.hopsAway > 0 -> add(strings.string(Res.string.live_update_hops, node.hopsAway))
            }
            reading.ourNode
                ?.takeIf { it.num != node.num }
                ?.let { node.distance(it) }
                ?.let {
                    val distance = it.toDistanceString(localeUnitsProvider.measurementSystem.value)
                    add(strings.string(Res.string.live_update_distance, distance))
                }
        }
        val chip =
            battery?.takeIf { it <= MAX_BATTERY_LEVEL }?.let { MetricFormatter.percent(it) }
                ?: heardSecondsAgo?.takeIf { it >= SECONDS_PER_MINUTE }?.let { strings.duration(it, largestUnit(it)) }
        return createLiveUpdateNotification(
            title =
            node.effectiveLongName
                .ifBlank { node.user.short_name }
                .ifBlank { NodeAddress.numToDefaultId(node.num) },
            subText = connectionTitle.takeIf { state !is ConnectionState.Connected },
            lines = lines,
            chip = chip,
            tap = openNodeDetailTarget(node.num),
        )
    }

    /**
     * A user-started Live Update on the service notification. Promotion needs an ongoing notification with a title, no
     * custom views and no colorization, on a channel above MIN; BigTextStyle is one of the allowed styles.
     */
    private suspend fun createLiveUpdateNotification(
        title: String,
        subText: String?,
        lines: List<String>,
        chip: String?,
        tap: TapTarget,
    ): NotificationSpec = NotificationSpec(
        channel = NotificationChannelSpec.Service,
        tap = tap,
        category = Notification.CATEGORY_SERVICE,
        ongoing = true,
        onlyAlertOnce = true,
        foregroundImmediate = true,
        title = title,
        text = lines.take(2).joinToString(LIVE_UPDATE_SEPARATOR),
        style = StyleSpec.BigText(lines.joinToString("\n")),
        showWhen = false,
        requestPromotedOngoing = true,
        actions = listOf(createStopLiveUpdateAction()),
        subText = subText,
        shortCriticalText = chip,
    )

    /** Named in full: the system's own Stop on this foreground-service notification disconnects the radio. */
    private suspend fun createStopLiveUpdateAction() = ActionSpec(
        kind = ActionKind.StopLiveUpdate,
        label = strings.string(Res.string.live_update_stop_action),
        intent = IntentSpec(LiveUpdateStopReceiver.ACTION_STOP, IntentTarget.LiveUpdateStopReceiver),
        requestCode = STOP_LIVE_UPDATE_REQUEST_CODE,
        mutable = false,
    )

    private suspend fun batteryText(level: Int): String = if (level > MAX_BATTERY_LEVEL) {
        strings.string(Res.string.powered)
    } else {
        strings.string(Res.string.local_stats_battery, level)
    }

    private suspend fun heardText(lastHeard: Int, secondsAgo: Long): String = if (secondsAgo < SECONDS_PER_MINUTE) {
        strings.string(Res.string.live_update_heard_now)
    } else {
        strings.string(Res.string.live_update_heard, strings.relativeTime(lastHeard.toLong() * MILLIS_PER_SECOND))
    }

    /** One unit is enough for the status-bar chip, which the platform cuts at a few characters. */
    private fun largestUnit(seconds: Long): DurationUnit = when {
        seconds < SECONDS_PER_HOUR -> DurationUnit.MINUTES
        seconds < SECONDS_PER_DAY -> DurationUnit.HOURS
        else -> DurationUnit.DAYS
    }

    @Suppress("LongMethod")
    private suspend fun createConversationNotification(
        contactKey: String,
        isBroadcast: Boolean,
        channelName: String?,
        history: List<Message>,
        isSilent: Boolean = false,
    ): NotificationSpec {
        val type = if (isBroadcast) NotificationChannelSpec.Broadcasts else NotificationChannelSpec.DirectMessages

        val ourNode = nodeRepository.value.ourNodeInfo.value
        val me =
            PersonSpec(
                name = ourNode?.effectiveLongName ?: strings.string(Res.string.you),
                key = ourNode?.user?.id ?: NodeAddress.ID_LOCAL,
                avatar = ourNode?.let { avatarOf(it) },
            )

        // Already-read messages are added as *historic* context rather than as new content: MessagingStyle keeps them
        // available to accessibility services and Android Auto/Wear for conversation context without re-presenting them
        // as freshly-arrived messages. Unread messages (and reactions, which are themselves new events) are the actual
        // alerting content. When every message in the window is read (e.g. a reaction arrived on a read message) the
        // most recent one is kept as a normal message so the notification still has alerting content to show.
        val anyUnread = history.any { !it.read }
        val lastIndex = history.lastIndex
        val messages = buildList {
            history.forEachIndexed { index, msg ->
                // Our own messages carry no sender, so the platform attributes them to the style's user; a named sender
                // reads as someone else and, after a reply, becomes the notification's title.
                val person =
                    PersonSpec(
                        name = msg.node.effectiveLongName,
                        key = msg.node.user.id,
                        // Favorite nodes feed the system's conversation-priority ranking (shade ordering,
                        // suggestions).
                        important = msg.node.isFavorite,
                        avatar = avatarOf(msg.node),
                    )
                        .takeUnless { msg.fromLocal }

                val messageText =
                    msg.originalMessage?.let { original ->
                        "↩️ \"${original.node.user.short_name}: ${snippet(original.text)}\": ${msg.text}"
                    } ?: msg.text

                val historic = msg.read && (anyUnread || index != lastIndex)
                add(MessageSpec(messageText, msg.receivedTime, person, historic))

                // Add reactions as separate "messages" in history if they exist
                msg.emojis.forEach { reaction ->
                    val reactorNode = nodeRepository.value.getNode(reaction.user.id)
                    val reactor =
                        PersonSpec(
                            name = reactorNode.displayName.ifBlank { reaction.user.long_name },
                            key = reaction.user.id,
                            avatar =
                            AvatarSpec(
                                reaction.user.short_name,
                                reactorNode.colors.second,
                                reactorNode.colors.first,
                                AvatarKind.Label,
                            ),
                        )
                            .takeUnless { reaction.user.id == me.key }
                    add(
                        MessageSpec(
                            strings.string(Res.string.notification_reaction_to, reaction.emoji, snippet(msg.text)),
                            reaction.timestamp,
                            reactor,
                            historic = false,
                        ),
                    )
                }
            }
        }
        val lastMessage = history.last()
        // The bubble wears the other party's avatar, not ours — a bubble is recognised by who is in it. After a reply
        // the newest message is our own, so look back for the newest one someone else sent.
        val bubbleNode = history.lastOrNull { !it.fromLocal }?.node ?: lastMessage.node
        val bubbleIcon = bubbleAvatarOf(bubbleNode)

        return NotificationSpec(
            channel = type,
            tap = openMessageTarget(contactKey),
            silent = isSilent,
            category = Notification.CATEGORY_MESSAGE,
            // Link to the conversation shortcut so this is treated as a Conversation notification (Android 11+).
            shortcutId = contactKey,
            // MessagingStyle carries per-message Persons, but conversation and bubble eligibility is judged on the
            // notification's own person list, so the counterpart is added here too.
            people =
            listOf(
                PersonSpec(
                    name = bubbleNode.effectiveLongName.ifEmpty { bubbleNode.user.short_name },
                    key = bubbleNode.user.id,
                    avatar = bubbleIcon,
                ),
            ),
            bubble = createBubbleSpec(contactKey, bubbleIcon),
            // Android Auto shows the large icon as the conversation image; a channel keeps the car's default.
            largeIcon = if (isBroadcast) null else avatarOf(bubbleNode),
            autoCancel = true,
            style =
            StyleSpec.Messaging(
                user = me,
                conversationTitle = channelName,
                isGroup = channelName != null,
                messages = messages,
            ),
            group = GROUP_KEY_MESSAGES,
            visibility = Notification.VISIBILITY_PRIVATE,
            whenMillis = lastMessage.receivedTime,
            showWhen = true,
            actions =
            listOf(
                createReplyAction(contactKey),
                createMarkAsReadAction(contactKey),
                createReactionAction(contactKey = contactKey, packetId = lastMessage.packetId),
            ),
        )
    }

    private fun createWaypointNotification(
        name: String,
        message: String,
        waypointId: Int,
        isSilent: Boolean,
    ): NotificationSpec = NotificationSpec(
        // Not MessagingStyle: only a conversation that can be replied to may look like one to Android Auto.
        channel = NotificationChannelSpec.Waypoints,
        tap = deepLink(NotificationDeepLinks.waypoint(waypointId), waypointId),
        category = Notification.CATEGORY_STATUS,
        autoCancel = true,
        title = name,
        text = message,
        style = StyleSpec.BigText(message),
        visibility = Notification.VISIBILITY_PRIVATE,
        whenMillis = nowMillis,
        showWhen = true,
        silent = isSilent,
    )

    private fun createPublicAlertNotification(notice: PublicAlertNotice): NotificationSpec {
        val isEmergency = notice.level == AlertLevel.Emergency
        return NotificationSpec(
            channel = notice.level.channel(),
            tap = deepLink(NotificationDeepLinks.publicAlert(notice.key), notice.key.hashCode()),
            category = if (isEmergency) Notification.CATEGORY_ALARM else Notification.CATEGORY_STATUS,
            autoCancel = true,
            silent = notice.silent,
            timeoutAfterMillis = notice.endsInSeconds.coerceAtLeast(1) * MILLIS_PER_SECOND,
            title = notice.title,
            text = notice.body,
            style = StyleSpec.BigText(notice.body),
        )
    }

    private fun createAlertNotification(contactKey: String, name: String, alert: String): NotificationSpec =
        NotificationSpec(
            channel = NotificationChannelSpec.Alerts,
            tap = openMessageTarget(contactKey),
            category = Notification.CATEGORY_ALARM,
            autoCancel = true,
            title = name,
            text = alert,
            style = StyleSpec.BigText(alert),
        )

    /** [nodes] is most recent first; a single node reads and opens as it always has, more open the node list. */
    private suspend fun createNewNodesNotification(nodes: List<NewNodeDigest.Entry>, alert: Boolean): NotificationSpec {
        val single = nodes.singleOrNull()
        val title = single?.title ?: strings.plural(Res.plurals.new_nodes_seen_count, nodes.size, nodes.size)
        val lines = nodes.take(MAX_NEW_NODE_LINES).map { it.name }
        return NotificationSpec(
            channel = NotificationChannelSpec.NewNodes,
            tap = single?.let { openNodeDetailTarget(it.num) } ?: deepLink(NotificationDeepLinks.NODES, NEW_NODES_ID),
            category = Notification.CATEGORY_STATUS,
            autoCancel = true,
            silent = !alert,
            group = GROUP_KEY_NEW_NODES,
            title = title,
            whenMillis = nowMillis,
            showWhen = true,
            text = lines.joinToString(", "),
            style = if (single != null) StyleSpec.BigText(single.name) else StyleSpec.Inbox(title, lines),
        )
    }

    private suspend fun createLowBatteryNotification(node: Node, isRemote: Boolean): NotificationSpec {
        val type = if (isRemote) NotificationChannelSpec.LowBatteryRemote else NotificationChannelSpec.LowBattery
        val title = strings.string(Res.string.low_battery_title, node.user.short_name)
        val batteryLevel = node.deviceMetrics.battery_level ?: 0
        val message = strings.string(Res.string.low_battery_message, node.effectiveLongName, batteryLevel)

        // Not ongoing: an ongoing notification never bridges to a watch, and recovery cancels this one anyway.
        return NotificationSpec(
            channel = type,
            tap = openNodeDetailTarget(node.num),
            category = Notification.CATEGORY_STATUS,
            autoCancel = true,
            onlyAlertOnce = true,
            progressBar = ProgressBarSpec(MAX_BATTERY_LEVEL, batteryLevel),
            title = title,
            text = message,
            style = StyleSpec.BigText(message),
            whenMillis = nowMillis,
            showWhen = true,
        )
    }

    // endregion

    // region Helper/Builder Methods
    private fun openMessageTarget(contactKey: String) =
        deepLink(NotificationDeepLinks.conversation(contactKey), contactKey.hashCode())

    private fun openNodeDetailTarget(nodeNum: Int) = deepLink(NotificationDeepLinks.nodeDetail(nodeNum), nodeNum)

    /**
     * Bubble target: [org.meshtastic.app.BubbleActivity], not the launcher activity. A bubble's activity must be
     * resizeable, embeddable and document-launched, and making the launcher activity document-launched would change how
     * the whole app behaves in recents.
     *
     * The icon is the same per-node avatar the conversation notification already builds, so a bubble is recognisable as
     * that conversation rather than as the app.
     */
    private fun createBubbleSpec(contactKey: String, icon: AvatarSpec) = BubbleSpec(
        deepLinkUri = NotificationDeepLinks.uri(NotificationDeepLinks.conversation(contactKey)),
        requestCode = contactKey.hashCode(),
        activityClass = BUBBLE_ACTIVITY_CLASS,
        // The platform adds FLAG_ACTIVITY_NEW_DOCUMENT and FLAG_ACTIVITY_MULTIPLE_TASK for a bubble itself, which
        // it
        // can do only on a mutable PendingIntent: the documented exception to preferring FLAG_IMMUTABLE.
        mutable = true,
        desiredHeightDp = BUBBLE_DESIRED_HEIGHT_DP,
        // Never auto-expand or suppress the shade entry: the user opts a conversation into bubbling, the app does
        // not decide to take over their screen because a packet arrived.
        autoExpand = false,
        suppressNotification = false,
        icon = icon,
    )

    /**
     * An explicit intent for [ConversationActionService]. The conversation rides in the data URI, which takes part in
     * PendingIntent identity, so two conversations never share one even if their request codes collide.
     */
    private fun conversationActionIntent(action: String, contactKey: String, packetId: Int? = null) = IntentSpec(
        action = action,
        target = IntentTarget.ConversationActionService,
        dataUri = NotificationDeepLinks.uri(NotificationDeepLinks.conversation(contactKey)),
        packetQuery = packetId,
        contactKey = contactKey,
    )

    private suspend fun createReplyAction(contactKey: String): ActionSpec {
        val replyLabel = strings.string(Res.string.reply)
        return ActionSpec(
            kind = ActionKind.Reply,
            label = replyLabel,
            intent = conversationActionIntent(ConversationActionService.ACTION_REPLY, contactKey),
            requestCode = contactKey.hashCode(),
            // Mutable so Android Auto and Wear can fill in the RemoteInput text; the intent is explicit, which a
            // mutable PendingIntent must be.
            mutable = true,
            remoteInputLabel = replyLabel,
            // Offers Smart Reply suggestions when the notification is bridged to a Wear OS watch.
            allowGeneratedReplies = true,
        )
    }

    private suspend fun createMarkAsReadAction(contactKey: String) = ActionSpec(
        kind = ActionKind.MarkAsRead,
        label = strings.string(Res.string.mark_as_read),
        intent = conversationActionIntent(ConversationActionService.ACTION_MARK_AS_READ, contactKey),
        requestCode = contactKey.hashCode(),
        mutable = false,
    )

    private fun createReactionAction(contactKey: String, packetId: Int) = ActionSpec(
        kind = ActionKind.React,
        label = THUMBS_UP,
        intent =
        conversationActionIntent(ConversationActionService.ACTION_REACT, contactKey, packetId)
            .copy(replyId = packetId, emoji = THUMBS_UP),
        requestCode = packetId,
        mutable = false,
    )

    private fun snippet(text: String): String =
        if (text.length > SNIPPET_LENGTH) text.take(SNIPPET_LENGTH).trimEnd() + "…" else text

    // endregion

    // region Extension Functions (Localized)

    private suspend fun LocalStats.formatToStringSuspend(batteryLevel: Int? = null): String {
        val parts = mutableListOf<String>()
        batteryLevel?.let {
            if (it > MAX_BATTERY_LEVEL) {
                parts.add(BULLET + strings.string(Res.string.powered))
            } else {
                parts.add(BULLET + strings.string(Res.string.local_stats_battery, it))
            }
        }
        parts.add(BULLET + strings.string(Res.string.local_stats_nodes, num_online_nodes, num_total_nodes))
        val uptime = strings.duration(uptime_seconds.toLong())
        parts.add(BULLET + strings.string(Res.string.local_stats_uptime, uptime))
        parts.add(
            BULLET +
                strings.string(
                    Res.string.local_stats_utilization,
                    NumberFormatter.format(channel_utilization.toDouble(), 2),
                    NumberFormatter.format(air_util_tx.toDouble(), 2),
                ),
        )

        if (heap_free_bytes > 0 || heap_total_bytes > 0) {
            parts.add(
                BULLET +
                    strings.string(Res.string.local_stats_heap) +
                    ": " +
                    strings.string(Res.string.local_stats_heap_value, heap_free_bytes, heap_total_bytes),
            )
        }

        // Traffic Stats
        if (num_packets_tx > 0 || num_packets_rx > 0) {
            parts.add(
                BULLET + strings.string(Res.string.local_stats_traffic, num_packets_tx, num_packets_rx, num_rx_dupe),
            )
        }
        if (num_tx_relay > 0) {
            parts.add(BULLET + strings.string(Res.string.local_stats_relays, num_tx_relay, num_tx_relay_canceled))
        }

        // Diagnostic Fields
        val diagnosticParts = mutableListOf<String>()
        val noiseFloor = noiseFloorOrNull
        if (noiseFloor != null) diagnosticParts.add(strings.string(Res.string.local_stats_noise, noiseFloor))
        if (num_packets_rx_bad > 0) {
            diagnosticParts.add(strings.string(Res.string.local_stats_bad, num_packets_rx_bad))
        }
        if (num_tx_dropped > 0) diagnosticParts.add(strings.string(Res.string.local_stats_dropped, num_tx_dropped))

        if (diagnosticParts.isNotEmpty()) {
            parts.add(
                BULLET + strings.string(Res.string.local_stats_diagnostics_prefix, diagnosticParts.joinToString(" | ")),
            )
        }

        return parts.joinToString("\n")
    }

    private suspend fun DeviceMetrics.formatToStringSuspend(): String {
        val parts = mutableListOf<String>()
        battery_level?.let { parts.add(BULLET + strings.string(Res.string.local_stats_battery, it)) }
        uptime_seconds?.let {
            parts.add(BULLET + strings.string(Res.string.local_stats_uptime, strings.duration(it.toLong())))
        }
        if (channel_utilization != null || air_util_tx != null) {
            parts.add(
                BULLET +
                    strings.string(
                        Res.string.local_stats_utilization,
                        NumberFormatter.format((channel_utilization ?: 0f).toDouble(), 2),
                        NumberFormatter.format((air_util_tx ?: 0f).toDouble(), 2),
                    ),
            )
        }
        return parts.joinToString("\n")
    }

    // endregion
}

/**
 * The notification title for the most significant operation in flight, or null when none is.
 *
 * Firmware work outranks a discovery scan: it is the one the user must not interrupt.
 */
internal fun Set<RadioOperation>.notificationTitleResource(): StringResource? = when {
    isEmpty() -> null

    contains(RadioOperation.FirmwareUpdate) || contains(RadioOperation.FirmwareMaintenance) ->
        Res.string.firmware_update_in_progress

    else -> Res.string.discovery_scan_in_progress
}

private fun publicAlertTag(key: String) = "public_alert:$key"

private fun AlertLevel.channel(): NotificationChannelSpec = when (this) {
    AlertLevel.Emergency -> NotificationChannelSpec.PublicAlertEmergency
    AlertLevel.Important -> NotificationChannelSpec.PublicAlertImportant
    AlertLevel.Routine -> NotificationChannelSpec.PublicAlertRoutine
}

/** Emits 0 at once, then the next count every [period]. */
private fun ticks(period: Duration): Flow<Int> = flow {
    var tick = 0
    while (true) {
        emit(tick++)
        delay(period)
    }
}

/** Passes the first value at once, then at most one per [period], always the latest. */
private fun <T> Flow<T>.throttleLatest(period: Duration): Flow<T> = conflate().transform {
    emit(it)
    delay(period)
}
