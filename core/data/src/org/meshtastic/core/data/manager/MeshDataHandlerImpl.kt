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
package org.meshtastic.core.data.manager

import co.touchlab.kermit.Logger
import co.touchlab.kermit.Severity
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.updateAndGet
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.firstOrNull
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.common.di.ServiceScope
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.common.util.nowSeconds
import org.meshtastic.core.model.Channel
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.MeshBeaconOffer
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.Reaction
import org.meshtastic.core.model.alert.WEATHER_AND_ALERTS_PORT
import org.meshtastic.core.model.destination
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.model.geofence.activeWaypointPackets
import org.meshtastic.core.model.isBroadcast
import org.meshtastic.core.model.isFromLocal
import org.meshtastic.core.model.isModifiableBy
import org.meshtastic.core.model.source
import org.meshtastic.core.model.textMentionsNode
import org.meshtastic.core.model.util.MeshDataMapper
import org.meshtastic.core.model.util.RANGE_TEST_PORT
import org.meshtastic.core.model.util.decodeOrNull
import org.meshtastic.core.model.util.isAlreadyJoined
import org.meshtastic.core.model.util.isRadioMuted
import org.meshtastic.core.model.util.isValidCodePoint
import org.meshtastic.core.model.util.snrOrNull
import org.meshtastic.core.model.util.toOneLiner
import org.meshtastic.core.repository.ActiveConversationTracker
import org.meshtastic.core.repository.DataPair
import org.meshtastic.core.repository.DiscoveryPacketCollectorRegistry
import org.meshtastic.core.repository.MeshBeaconRepository
import org.meshtastic.core.repository.MeshDataHandler
import org.meshtastic.core.repository.MeshNotificationManager
import org.meshtastic.core.repository.MessageAnnouncement
import org.meshtastic.core.repository.MessageFilter
import org.meshtastic.core.repository.NeighborInfoHandler
import org.meshtastic.core.repository.NodeManager
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PlatformAnalytics
import org.meshtastic.core.repository.PublicAlertPacketHandler
import org.meshtastic.core.repository.PublicAlertRepository
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.repository.RadioInterfaceService
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.repository.RemoteShellHandler
import org.meshtastic.core.repository.ServiceStateWriter
import org.meshtastic.core.repository.StoreForwardPacketHandler
import org.meshtastic.core.repository.TelemetryPacketHandler
import org.meshtastic.core.repository.TracerouteHandler
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.critical_alert
import org.meshtastic.core.resources.error_duty_cycle
import org.meshtastic.core.resources.getStringSuspend
import org.meshtastic.core.resources.unknown_username
import org.meshtastic.core.resources.waypoint_received
import org.meshtastic.proto.MeshBeacon
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.Paxcount
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Position
import org.meshtastic.proto.Routing
import org.meshtastic.proto.StatusMessage
import org.meshtastic.proto.Waypoint
import org.meshtastic.sdk.MeshEvent
import org.meshtastic.sdk.isExpired
import kotlin.time.Instant

/**
 * Implementation of [MeshDataHandler] that decodes and routes incoming mesh data packets.
 *
 * This class handles the complexity of:
 * 1. Mapping raw [MeshPacket] objects to domain-friendly [DataPacket] objects.
 * 2. Routing packets to specialized handlers (e.g., Traceroute, NeighborInfo, Telemetry, Admin, SFPP).
 * 3. Managing message history and persistence.
 * 4. Triggering notifications for various packet types (Text, Waypoints).
 */
@Suppress("LongParameterList", "TooManyFunctions", "CyclomaticComplexMethod")
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class MeshDataHandlerImpl(
    private val nodeManager: NodeManager,
    private val serviceStateWriter: ServiceStateWriter,
    private val packetRepository: Lazy<PacketRepository>,
    private val serviceNotifications: MeshNotificationManager,
    private val analytics: PlatformAnalytics,
    private val dataMapper: MeshDataMapper,
    private val tracerouteHandler: TracerouteHandler,
    private val neighborInfoHandler: NeighborInfoHandler,
    private val radioConfigRepository: RadioConfigRepository,
    private val messageFilter: MessageFilter,
    private val storeForwardHandler: StoreForwardPacketHandler,
    private val telemetryHandler: TelemetryPacketHandler,
    private val remoteShellHandler: RemoteShellHandler,
    private val collectorRegistry: DiscoveryPacketCollectorRegistry,
    private val geofenceMonitor: GeofenceMonitor,
    private val meshBeaconRepository: MeshBeaconRepository,
    private val radioInterfaceService: RadioInterfaceService,
    private val activeConversationTracker: ActiveConversationTracker,
    private val publicAlertHandler: Lazy<PublicAlertPacketHandler>,
    private val publicAlerts: Lazy<PublicAlertRepository>,
    private val scope: ServiceScope,
) : MeshDataHandler {

    private val lastReceivedTime = atomic(0L)

    /**
     * The time a conversation sorts a message by. Taken as the message arrives, since each is stored in its own
     * coroutine and those finish in any order; two in the same millisecond get different times.
     */
    private fun nextReceivedTime(): Long {
        val now = nowMillis
        // Further back than a burst, the phone's clock was changed.
        return lastReceivedTime.updateAndGet { last -> if (last - now in 0 until BURST_MS) last + 1 else now }
    }

    override fun handleReceivedData(
        packet: MeshPacket,
        myNodeNum: Int,
        session: RadioSessionContext,
        logUuid: String?,
        logInsertJob: Job?,
    ) {
        val dataPacket = dataMapper.toDataPacket(packet) ?: return
        dataPacket.status = MessageStatus.RECEIVED

        handleDataPacket(packet, dataPacket, myNodeNum, session, logUuid, logInsertJob)

        analytics.track("num_data_receive", DataPair("num_data_receive", 1))

        // Forward to discovery scan collector if active
        collectorRegistry.collector?.let { collector ->
            if (collector.isActive) {
                radioInterfaceService.launchSessionWork(scope, session) {
                    collector.onPacketReceived(packet, dataPacket)
                }
            }
        }
    }

    private fun handleDataPacket(
        packet: MeshPacket,
        dataPacket: DataPacket,
        myNodeNum: Int,
        session: RadioSessionContext,
        logUuid: String?,
        logInsertJob: Job?,
    ) {
        val decoded = packet.decoded ?: return
        if (dataPacket.dataType == WEATHER_AND_ALERTS_PORT) {
            publicAlertHandler.value.handlePublicAlert(packet, dataPacket, myNodeNum, session)
            return
        }
        when (decoded.portnum) {
            PortNum.TEXT_MESSAGE_APP -> handleTextMessage(packet, dataPacket, myNodeNum, session)
            PortNum.NODE_STATUS_APP -> handleNodeStatus(packet, dataPacket, myNodeNum, session)
            PortNum.ALERT_APP -> rememberDataPacket(dataPacket, myNodeNum, session = session)
            PortNum.WAYPOINT_APP -> handleWaypoint(packet, dataPacket, myNodeNum, session)
            PortNum.POSITION_APP -> handlePosition(packet, myNodeNum, session)
            PortNum.NODEINFO_APP -> Unit
            PortNum.TELEMETRY_APP -> telemetryHandler.handleTelemetry(packet, dataPacket, myNodeNum, session)
            else -> handleSpecializedDataPacket(packet, dataPacket, myNodeNum, session, logUuid, logInsertJob)
        }
    }

    private fun handleSpecializedDataPacket(
        packet: MeshPacket,
        dataPacket: DataPacket,
        myNodeNum: Int,
        session: RadioSessionContext,
        logUuid: String?,
        logInsertJob: Job?,
    ) {
        val decoded = packet.decoded ?: return
        when (decoded.portnum) {
            PortNum.TRACEROUTE_APP -> {
                tracerouteHandler.handleTraceroute(packet, logUuid, logInsertJob, session)
            }

            // Settled from the SDK's RoutingReport, which follows this packet on the session stream.
            PortNum.ROUTING_APP -> Unit

            PortNum.PAXCOUNTER_APP -> {
                handlePaxCounter(packet, session)
            }

            PortNum.STORE_FORWARD_APP -> {
                storeForwardHandler.handleStoreAndForward(packet, dataPacket, myNodeNum, session)
            }

            PortNum.STORE_FORWARD_PLUSPLUS_APP -> {
                storeForwardHandler.handleStoreForwardPlusPlus(packet, session)
            }

            PortNum.ADMIN_APP -> Unit

            PortNum.REMOTE_SHELL_APP -> {
                remoteShellHandler.handleRemoteShell(packet)
            }

            PortNum.NEIGHBORINFO_APP -> {
                neighborInfoHandler.handleNeighborInfo(packet)
            }

            PortNum.ATAK_PLUGIN,
            PortNum.ATAK_PLUGIN_V2,
            PortNum.PRIVATE_APP,
            -> {}

            RANGE_TEST_PORT,
            PortNum.DETECTION_SENSOR_APP,
            -> {
                handleRangeTest(dataPacket, myNodeNum, session)
            }

            PortNum.MESH_BEACON_APP -> {
                handleMeshBeacon(packet, myNodeNum, session)
            }

            else -> {}
        }
    }

    private fun handleRangeTest(dataPacket: DataPacket, myNodeNum: Int, session: RadioSessionContext) {
        val u = dataPacket.copy(dataType = PortNum.TEXT_MESSAGE_APP.value)
        rememberDataPacket(u, myNodeNum, session = session)
    }

    /**
     * A Mesh Beacon is an advisory, zero-hop invitation from another mesh — not a contact in the local NodeDB and not a
     * message. We stash the offer in [MeshBeaconRepository] for the Discovery surface to present, and fire a single
     * low-priority notification when the invitation is first seen (not on every periodic re-broadcast). Only beacons
     * carrying a join offer (a channel) are actionable; message-only beacons are ignored.
     */
    @Suppress("ReturnCount")
    private fun handleMeshBeacon(packet: MeshPacket, myNodeNum: Int, session: RadioSessionContext) {
        // Ignore our own beacons (spec FR-001) — once broadcast is enabled a node that also listens would self-notify.
        if (packet.from == myNodeNum) return
        val payload = packet.decoded?.payload ?: return
        val beacon = MeshBeacon.ADAPTER.decodeOrNull(payload, Logger)
        // Only actionable beacons (carrying a channel offer) that we haven't already seen warrant a notification.
        if (beacon?.offer_channel == null) return
        val offer =
            MeshBeaconOffer(
                fromNodeNum = packet.from,
                beacon = beacon,
                // [MeshBeaconOffer.snr] is not nullable, so absent narrows to 0f. See [snrOrNull].
                snr = packet.snrOrNull() ?: 0f,
                rssi = packet.rx_rssi,
            )
        val isNew = meshBeaconRepository.add(offer)
        if (isNew) {
            radioInterfaceService.launchSessionWork(scope, session) {
                // design#140 behavior 10: still stored for the invitations list, but a mesh the radio is already on
                // does not warrant a notification.
                val channelSet = radioConfigRepository.channelSetFlow.firstOrNull() ?: return@launchSessionWork
                if (beacon.isAlreadyJoined(channelSet.lora_config, channelSet.settings)) return@launchSessionWork
                serviceNotifications.showMeshBeaconNotification(offer)
            }
        }
    }

    private fun handlePaxCounter(packet: MeshPacket, session: RadioSessionContext) {
        val payload = packet.decoded?.payload ?: return
        val p = Paxcount.ADAPTER.decodeOrNull(payload, Logger) ?: return
        nodeManager.handleReceivedPaxcounter(packet.from, p, session)
    }

    private fun handlePosition(packet: MeshPacket, myNodeNum: Int, session: RadioSessionContext) {
        val payload = packet.decoded?.payload ?: return
        val p = Position.ADAPTER.decodeOrNull(payload, Logger) ?: return
        Logger.d { "Position from ${packet.from}: ${Position.ADAPTER.toOneLiner(p)}" }
        geofenceMonitor.onPositionReceived(packet.from, myNodeNum, p, session)
    }

    private fun handleWaypoint(
        packet: MeshPacket,
        dataPacket: DataPacket,
        myNodeNum: Int,
        session: RadioSessionContext,
    ) {
        val payload = packet.decoded?.payload ?: return
        val u = Waypoint.ADAPTER.decode(payload)
        // A locked waypoint may only be created/updated by its owner; drop it if the sender isn't allowed to modify it.
        if (!u.isModifiableBy(packet.from)) return
        // icon is an arbitrary int on the wire and a waypoint with expire == 0 is retained indefinitely, so
        // normalise an unrenderable code point here at the trust boundary rather than relying on every consumer to
        // guard (0 means "use the default pushpin").
        if (!u.icon.isValidCodePoint()) {
            Logger.w { "Clearing an out-of-range waypoint icon code point (${u.icon})" }
            dataPacket.bytes = Waypoint.ADAPTER.encode(u.newBuilder().also { wb -> wb.icon = 0 }.build()).toByteString()
        }
        val updateNotification = !u.isExpired(Instant.fromEpochSeconds(nowSeconds))
        val receivedTime = nextReceivedTime()
        radioInterfaceService.launchSessionWork(scope, session) {
            // Persisted-owner enforcement: a stored, locked waypoint may only be modified by the node it is locked to.
            // The inbound check above only validates the incoming payload, so without this a non-owner could hijack a
            // stored locked waypoint by replaying its id with locked_to = 0 (unlock) or their own num (takeover). The
            // read and the write share one launch so the check sees a committed snapshot (see [persistDataPacket]).
            if (!storedWaypointModifiableBy(u.id, packet.from)) return@launchSessionWork
            persistDataPacket(dataPacket, myNodeNum, updateNotification, receivedTime)
        }
    }

    /**
     * Whether an inbound waypoint update from [from] may modify the currently-stored waypoint with [waypointId]. A new
     * waypoint (nothing stored) or an unlocked stored waypoint is always modifiable; a locked stored waypoint is
     * modifiable only by the node it is locked to — this deliberately rejects inbound unlock (`locked_to = 0`) attempts
     * from anyone else.
     *
     * [PacketRepository.getWaypoints] is a row-per-transmission firehose, so it is collapsed via
     * [activeWaypointPackets] (newest-per-id, expired dropped) — the same normalisation the map UI and geofence engine
     * use, so the three cannot drift. Waypoint packets are infrequent, so this one-shot read per waypoint is not hot.
     */
    private suspend fun storedWaypointModifiableBy(waypointId: Int, from: Int): Boolean {
        // getWaypoints() emits an empty list when none are stored and completes without a value only when its query
        // hit a corrupt page. An unreadable store cannot prove a waypoint unlocked, so that update is rejected.
        val waypoints = packetRepository.value.getWaypoints().firstOrNull() ?: return false
        val active = waypoints.activeWaypointPackets(nowSeconds)
        val stored = active[waypointId]?.waypoint
        return stored == null || stored.isModifiableBy(from)
    }

    private fun handleTextMessage(
        packet: MeshPacket,
        dataPacket: DataPacket,
        myNodeNum: Int,
        session: RadioSessionContext,
    ) {
        val decoded = packet.decoded ?: return
        if (decoded.isReaction()) {
            rememberReaction(packet, dataPacket, session)
        } else {
            rememberDataPacket(dataPacket, myNodeNum, session = session)
        }
    }

    private fun handleNodeStatus(
        packet: MeshPacket,
        dataPacket: DataPacket,
        myNodeNum: Int,
        session: RadioSessionContext,
    ) {
        val payload = packet.decoded?.payload ?: return
        val s = StatusMessage.ADAPTER.decodeOrNull(payload, Logger) ?: return
        nodeManager.handleReceivedNodeStatus(packet.from, s, session)
        rememberDataPacket(dataPacket, myNodeNum, session = session)
    }

    override fun handleRoutingReport(report: MeshEvent.RoutingReport, session: RadioSessionContext) {
        if (report.error == Routing.Error.DUTY_CYCLE_LIMIT) {
            radioInterfaceService.launchSessionWork(scope, session) {
                serviceStateWriter.setErrorMessage(getStringSuspend(Res.string.error_duty_cycle), Severity.Warn)
            }
        }
        handleAckNak(report, session)
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private fun handleAckNak(report: MeshEvent.RoutingReport, session: RadioSessionContext) {
        val requestId = report.requestId.raw
        val routingError = report.error.value
        val relayNode = report.relayNode
        val ackProofStatus = report.ackProof.value
        val fromId = nodeManager.toNodeID(report.from.raw)
        radioInterfaceService.launchSessionWork(scope, session) {
            val isAck = report.isAck
            val absentAckProof = MeshPacket.AckProofStatus.ACK_PROOF_ABSENT.value
            val provenAckProof = MeshPacket.AckProofStatus.ACK_PROOF_VALID.value
            val allPackets = packetRepository.value.findPacketsWithId(requestId)
            val packets = allPackets.filter { it.status != MessageStatus.RECEIVED }
            val allReactions = packetRepository.value.findReactionsWithId(requestId)
            val reactions = allReactions.filter { it.status != MessageStatus.RECEIVED }
            val p = packets.singleOrNull { it.to == fromId } ?: packets.singleOrNull()
            val reaction = reactions.singleOrNull { it.to == fromId } ?: reactions.singleOrNull()

            @Suppress("MaxLineLength")
            Logger.d {
                val statusInfo = "status=${p?.status ?: reaction?.status}"
                "[ackNak] req=$requestId routeErr=$routingError isAck=$isAck " +
                    "packetId=${p?.id ?: reaction?.packetId} dataId=${p?.id} $statusInfo"
            }

            val m =
                when {
                    isAck && (fromId == p?.to || fromId == reaction?.to) -> MessageStatus.RECEIVED
                    isAck -> MessageStatus.DELIVERED
                    else -> MessageStatus.ERROR
                }
            // A relay's ack already proved the packet reached the mesh; running out of retries afterwards says
            // nothing new, so it must not flip Delivered back to failed. Other NAKs (a PKI or channel error from
            // the destination) still do.
            val exhausted = routingError == Routing.Error.MAX_RETRANSMIT.value
            val keepsDelivery = exhausted && p?.status == MessageStatus.DELIVERED
            if (p != null && p.status != MessageStatus.RECEIVED && !keepsDelivery) {
                val updatedPacket =
                    p.copy(
                        status = m,
                        relays = if (isAck) p.relays + 1 else p.relays,
                        relayNode = relayNode,
                        // Several acks can close out one packet, and only the addressed node's carries a proof. An
                        // unproven later ack must not erase the verdict an earlier one established.
                        ackProofStatus = ackProofStatus.takeIf { it != absentAckProof } ?: p.ackProofStatus,
                    )
                packetRepository.value.update(updatedPacket, routingError = routingError)
            } else if (p == null && ackProofStatus == provenAckProof) {
                // A forged ack can arrive first and settle the packet as RECEIVED, which hides it from every later
                // ack. Let the addressed node's proof still be recorded, without disturbing the settled status.
                val settled = allPackets.singleOrNull { it.to == fromId } ?: allPackets.singleOrNull()
                if (settled != null && settled.ackProofStatus != provenAckProof) {
                    packetRepository.value.update(
                        settled.copy(ackProofStatus = provenAckProof),
                        routingError = routingError,
                    )
                }
            }

            if (reaction != null && !(exhausted && reaction.status == MessageStatus.DELIVERED)) {
                var updated =
                    reaction.copy(
                        status = m,
                        routingError = routingError,
                        relayNode = relayNode,
                        ackProofStatus = ackProofStatus.takeIf { it != absentAckProof } ?: reaction.ackProofStatus,
                    )
                if (isAck) {
                    updated = updated.copy(relays = updated.relays + 1)
                }
                packetRepository.value.updateReaction(updated)
            } else if (ackProofStatus == provenAckProof) {
                val settled = allReactions.singleOrNull { it.to == fromId } ?: allReactions.singleOrNull()
                if (settled != null && settled.ackProofStatus != provenAckProof) {
                    packetRepository.value.updateReaction(settled.copy(ackProofStatus = provenAckProof))
                }
            }
        }
    }

    override fun rememberDataPacket(
        dataPacket: DataPacket,
        myNodeNum: Int,
        updateNotification: Boolean,
        session: RadioSessionContext?,
    ) {
        if (dataPacket.dataType !in PERSISTED_DATA_PORT_NUMBERS) return
        val receivedTime = nextReceivedTime()
        radioInterfaceService.launchSessionWork(scope, session) {
            persistDataPacket(dataPacket, myNodeNum, updateNotification, receivedTime)
        }
    }

    /**
     * Deduplicates, filters, persists, and (when appropriate) notifies for a single [dataPacket]. Runs inside a session
     * scope: callers must launch it via [RadioInterfaceService.launchSessionWork] and must have already confirmed the
     * packet's [DataPacket.dataType] is one of [PERSISTED_DATA_PORT_NUMBERS]. Split out from [rememberDataPacket] so
     * the waypoint path can gate persistence on a repository read within the same launch (see [handleWaypoint]).
     */
    private suspend fun persistDataPacket(
        dataPacket: DataPacket,
        myNodeNum: Int,
        updateNotification: Boolean,
        receivedTime: Long,
    ) {
        val fromLocal = dataPacket.isFromLocal(myNodeNum)
        val contactKey = dataPacket.contactKey(myNodeNum)

        packetRepository.value.apply {
            // Check for duplicates before inserting
            val existingPackets = findPacketsWithId(dataPacket.id)
            if (existingPackets.any { it.hasSameSenderAs(dataPacket, myNodeNum) }) {
                Logger.d {
                    "Skipping duplicate packet: packetId=${dataPacket.id} from=${dataPacket.from} " +
                        "to=${dataPacket.to} contactKey=$contactKey" +
                        " (already have ${existingPackets.size} packet(s))"
                }
                return
            }

            // Check if message should be filtered
            val isFiltered = shouldFilterMessage(dataPacket, contactKey)

            insert(
                dataPacket,
                myNodeNum,
                contactKey,
                receivedTime,
                read = fromLocal || isFiltered,
                filtered = isFiltered,
            )
            if (!isFiltered && !alertStandsForText(dataPacket)) {
                handlePacketNotification(dataPacket, contactKey, updateNotification)
            }
        }
    }

    /** A text message that an accepted public alert already covers is stored, but it doesn't notify again. */
    @Suppress("ReturnCount")
    private suspend fun alertStandsForText(dataPacket: DataPacket): Boolean {
        if (dataPacket.dataType != PortNum.TEXT_MESSAGE_APP.value) return false
        val senderNum = nodeManager.getNodeById(dataPacket.from.orEmpty())?.num ?: return false
        return publicAlerts.value.hasAlertForText(senderNum, dataPacket.id)
    }

    @Suppress("ReturnCount")
    private suspend fun PacketRepository.shouldFilterMessage(dataPacket: DataPacket, contactKey: String): Boolean {
        val isIgnored = nodeManager.getNodeById(dataPacket.from.orEmpty())?.isIgnored == true
        if (isIgnored) return true

        if (dataPacket.dataType != PortNum.TEXT_MESSAGE_APP.value) return false
        val isFilteringDisabled = getContactSettings(contactKey).filteringDisabled
        return messageFilter.shouldFilter(dataPacket.text.orEmpty(), isFilteringDisabled)
    }

    private suspend fun handlePacketNotification(
        dataPacket: DataPacket,
        contactKey: String,
        updateNotification: Boolean,
    ) {
        val conversationMuted = packetRepository.value.getContactSettings(contactKey).isMuted
        val nodeMuted = nodeManager.getNodeById(dataPacket.from.orEmpty())?.isMuted == true
        // A mention of our own id is a targeted ping, so it breaks through a muted channel/conversation
        // (per meshtastic/design#21). Node mute is a stronger, per-sender signal and stays authoritative:
        // a muted node cannot force a notification by spamming @-mentions.
        val mentionsMe =
            dataPacket.dataType == PortNum.TEXT_MESSAGE_APP.value &&
                textMentionsNode(dataPacket.text, nodeManager.getMyId())
        val radioMuted = radioMutes(contactKey)
        val muted = nodeMuted || ((conversationMuted || radioMuted) && !mentionsMe)
        when {
            // A critical alert is the one category that deliberately breaks through, so it is not suppressed for the
            // conversation on screen — only mute silences it. The radio lets alerts through its own mute, so only
            // the phone's mutes silence one here.
            dataPacket.dataType == PortNum.ALERT_APP.value ->
                if (!nodeMuted && !conversationMuted) {
                    serviceNotifications.showAlertNotification(
                        contactKey,
                        getSenderName(dataPacket),
                        dataPacket.alert ?: getStringSuspend(Res.string.critical_alert),
                    )
                }

            !updateNotification || muted -> Unit

            // Reading the conversation is its own acknowledgement: notifying about a message whose bubble is already
            // on screen only buzzes the phone in the user's hand. Foreground-but-elsewhere still posts, silently, so
            // the shade and Auto/Wear keep the conversation.
            else ->
                when (activeConversationTracker.announcementFor(contactKey)) {
                    MessageAnnouncement.Suppress -> Unit
                    MessageAnnouncement.Silent -> updateNotification(contactKey, dataPacket, isSilent = true)
                    MessageAnnouncement.Alert -> updateNotification(contactKey, dataPacket, isSilent = false)
                }
        }
    }

    /**
     * The name a channel conversation is titled and read aloud by, as the rest of the app shows it: an unnamed primary
     * is its modem preset ("LongFast"), never an empty title.
     */
    private suspend fun radioMutes(contactKey: String): Boolean =
        radioConfigRepository.channelSetFlow.firstOrNull()?.isRadioMuted(contactKey) == true

    private suspend fun effectiveChannelName(index: Int): String? {
        val channelSet = radioConfigRepository.channelSetFlow.firstOrNull() ?: return null
        val lora = channelSet.lora_config ?: Channel.default.loraConfig
        return channelSet.settings.getOrNull(index)?.let { Channel(it, lora).name }
    }

    /** Test seam over the waypoint notification text; compose-resources cannot load in the plain-JVM tests. */
    internal var waypointMessageFormatter: suspend (String) -> String = { waypointName ->
        getStringSuspend(Res.string.waypoint_received, waypointName)
    }

    private suspend fun getSenderName(packet: DataPacket): String {
        if (packet.source is NodeAddress.Local) {
            val myId = nodeManager.getMyId()
            return nodeManager.getNodeById(myId)?.effectiveLongName ?: getStringSuspend(Res.string.unknown_username)
        }
        return nodeManager.getNodeById(packet.from.orEmpty())?.effectiveLongName
            ?: getStringSuspend(Res.string.unknown_username)
    }

    private suspend fun updateNotification(contactKey: String, dataPacket: DataPacket, isSilent: Boolean) {
        when (dataPacket.dataType) {
            PortNum.TEXT_MESSAGE_APP.value ->
                dataPacket.text?.let { message ->
                    val isBroadcast = dataPacket.destination is NodeAddress.Broadcast
                    val channelName = if (isBroadcast) effectiveChannelName(dataPacket.channel) else null
                    serviceNotifications.updateMessageNotification(
                        contactKey,
                        getSenderName(dataPacket),
                        message,
                        isBroadcast,
                        channelName,
                        isSilent,
                    )
                }

            PortNum.WAYPOINT_APP.value ->
                dataPacket.waypoint?.let { waypoint ->
                    serviceNotifications.updateWaypointNotification(
                        contactKey,
                        getSenderName(dataPacket),
                        waypointMessageFormatter(waypoint.name),
                        waypoint.id,
                        isSilent,
                    )
                }

            else -> return
        }
    }

    @Suppress("LongMethod", "KotlinConstantConditions")
    private fun rememberReaction(packet: MeshPacket, dataPacket: DataPacket, session: RadioSessionContext) =
        radioInterfaceService.launchSessionWork(scope, session) {
            val decoded = packet.decoded ?: return@launchSessionWork
            val emoji = decoded.payload.toByteArray().decodeToString()
            val fromId = nodeManager.toNodeID(packet.from)
            val toId = nodeManager.toNodeID(packet.to)
            val myNodeNum = nodeManager.myNodeNum.value ?: 0
            val contactKey = dataPacket.contactKey(myNodeNum)

            val fromNode = nodeManager.nodeDBbyNodeNum[packet.from] ?: Node(num = packet.from)
            val fromUser = fromNode.user.newBuilder().also { wb -> wb.id = fromNode.user.id.ifEmpty { fromId } }.build()

            val reaction =
                Reaction(
                    replyId = decoded.reply_id,
                    user = fromUser,
                    emoji = emoji,
                    timestamp = nowMillis,
                    // [Reaction.snr] is not nullable, so absent narrows to 0f here. See [snrOrNull].
                    snr = packet.snrOrNull() ?: 0f,
                    rssi = packet.rx_rssi,
                    hopsAway =
                    if (packet.hop_start == 0 || packet.hop_limit > packet.hop_start) {
                        HOPS_AWAY_UNAVAILABLE
                    } else {
                        packet.hop_start - packet.hop_limit
                    },
                    packetId = packet.id,
                    status = MessageStatus.RECEIVED,
                    relayNode = packet.relay_node,
                    to = toId,
                    channel = dataPacket.channel,
                    xeddsaSigned = packet.xeddsa_signed,
                    viaMqtt = dataPacket.viaMqtt,
                    transportMechanism = dataPacket.transportMechanism,
                )

            // Check for duplicates before inserting
            val existingReactions = packetRepository.value.findReactionsWithId(packet.id)
            if (existingReactions.any { it.user.id == fromId }) {
                Logger.d {
                    "Skipping duplicate reaction: packetId=${packet.id} replyId=${decoded.reply_id} " +
                        "(already have ${existingReactions.size} reaction(s))"
                }
                return@launchSessionWork
            }

            packetRepository.value.insertReaction(reaction, myNodeNum)

            // A reply ID is sender-scoped, so only use a parent that is unique within this reaction's conversation.
            packetRepository.value
                .findPacketsWithId(decoded.reply_id)
                .singleOrNull { it.contactKey(myNodeNum) == contactKey }
                ?.let { originalPacket ->
                    // Skip notification if the original message was filtered
                    val conversationMuted = packetRepository.value.getContactSettings(contactKey).isMuted
                    val nodeMuted = nodeManager.getNodeById(fromId)?.isMuted == true
                    val muted = conversationMuted || nodeMuted || radioMutes(contactKey)
                    val announcement = activeConversationTracker.announcementFor(contactKey)

                    if (!muted && announcement != MessageAnnouncement.Suppress) {
                        val isBroadcast = originalPacket.destination is NodeAddress.Broadcast
                        val channelName = if (isBroadcast) effectiveChannelName(originalPacket.channel) else null
                        serviceNotifications.updateReactionNotification(
                            contactKey,
                            getSenderName(dataPacket),
                            emoji,
                            isBroadcast,
                            channelName,
                            announcement == MessageAnnouncement.Silent,
                        )
                    }
                }
        }

    private fun DataPacket.contactKey(myNodeNum: Int): String {
        val contactId = if (isFromLocal(myNodeNum) || isBroadcast) to else from
        return "${conversationChannel(myNodeNum)}$contactId"
    }

    /**
     * The channel slot of the conversation this packet belongs to. A direct message from a node that both ends hold a
     * key for goes in the PKI conversation, the one the node list opens, even when it arrived channel-encrypted, so a
     * peer's DMs stay in one chat. The packet keeps its own [DataPacket.channel], which marks it in that chat.
     */
    private fun DataPacket.conversationChannel(myNodeNum: Int): Int {
        val inboundDirect = !isFromLocal(myNodeNum) && !isBroadcast
        val bothKeyed =
            inboundDirect &&
                from?.let(nodeManager::getNodeById)?.hasPKC == true &&
                nodeManager.nodeDBbyNodeNum[myNodeNum]?.hasPKC == true
        return if (bothKeyed) NodeAddress.PKC_CHANNEL_INDEX else channel
    }

    private fun DataPacket.hasSameSenderAs(other: DataPacket, myNodeNum: Int): Boolean =
        source == other.source || (isFromLocal(myNodeNum) && other.isFromLocal(myNodeNum))

    companion object {
        private const val HOPS_AWAY_UNAVAILABLE = -1
        private const val BURST_MS = 1_000L
    }
}
