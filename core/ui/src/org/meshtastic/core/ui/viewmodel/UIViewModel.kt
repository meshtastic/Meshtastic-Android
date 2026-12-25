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
package org.meshtastic.core.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation3.runtime.NavKey
import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onEach
import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.common.util.LocaleUnitsProvider
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.model.ChannelOption
import org.meshtastic.core.model.EventFirmwareEdition
import org.meshtastic.core.model.MeshActivity
import org.meshtastic.core.model.MyNodeInfo
import org.meshtastic.core.model.TracerouteMapAvailability
import org.meshtastic.core.model.asDeviceVersion
import org.meshtastic.core.model.evaluateTracerouteMapAvailability
import org.meshtastic.core.model.noiseFloorOrNull
import org.meshtastic.core.model.service.TracerouteResponse
import org.meshtastic.core.model.snrLimit
import org.meshtastic.core.model.util.MESHTASTIC_HOST
import org.meshtastic.core.model.util.dispatchMeshtasticUri
import org.meshtastic.core.model.util.isOtaStatusNotification
import org.meshtastic.core.navigation.DeepLinkRouter
import org.meshtastic.core.repository.EventFirmwareRepository
import org.meshtastic.core.repository.FirmwareReleaseRepository
import org.meshtastic.core.repository.FirmwareUpdateStatusRepository
import org.meshtastic.core.repository.LockdownCoordinator
import org.meshtastic.core.repository.LockdownPassphraseStore
import org.meshtastic.core.repository.MeshLogRepository
import org.meshtastic.core.repository.MeshNotificationManager
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.NodeRestartTracker
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.RadioInterfaceService
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.core.repository.UiPrefs
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.client_notification
import org.meshtastic.core.resources.compromised_keys
import org.meshtastic.core.resources.getStringSuspend
import org.meshtastic.core.resources.import_pending_contact_connect
import org.meshtastic.core.ui.component.ScrollToTopEvent
import org.meshtastic.core.ui.util.AlertManager
import org.meshtastic.core.ui.util.ComposableContent
import org.meshtastic.core.ui.util.SnackbarManager
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.ClientNotification
import org.meshtastic.proto.SharedContact
import org.meshtastic.sdk.ConnectionState

/**
 * Shared base for the application-level ViewModel.
 *
 * Contains all platform-independent state and actions (themes, alerts, connection state, firmware checks, traceroute,
 * shared contacts, channel sets, unread counts, etc.).
 */
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("LongParameterList", "TooManyFunctions")
class UIViewModel(
    private val nodeDB: NodeRepository,
    protected val serviceRepository: ServiceRepository,
    private val radioController: RadioController,
    private val lockdownCoordinator: LockdownCoordinator,
    radioInterfaceService: RadioInterfaceService,
    meshLogRepository: MeshLogRepository,
    firmwareReleaseRepository: FirmwareReleaseRepository,
    eventFirmwareRepository: EventFirmwareRepository,
    private val firmwareUpdateStatusRepository: FirmwareUpdateStatusRepository,
    private val uiPrefs: UiPrefs,
    private val serviceNotifications: MeshNotificationManager,
    packetRepository: PacketRepository,
    val alertManager: AlertManager,
    val snackbarManager: SnackbarManager,
    nodeRestartTracker: NodeRestartTracker,
    radioConfigRepository: RadioConfigRepository,
    localeUnitsProvider: LocaleUnitsProvider,
    private val pendingRequests: PendingAppRequests,
) : ViewModel() {

    /** True while the connected node is expected to be mid-restart (reboot-applying config save or reboot command). */
    val nodeRestartExpected: StateFlow<Boolean> = nodeRestartTracker.restartExpected

    val navigationDeepLink: SharedFlow<List<NavKey>> = pendingRequests.navigation

    /**
     * Clears the buffered deep link once its collector has applied it to the backstack.
     *
     * [navigationDeepLink] replays its last value so a deep link emitted before the collector subscribes (e.g. on cold
     * start) isn't lost. But the pending request is held app-wide and outlives configuration changes, while the
     * collecting `LaunchedEffect` does not — without this, a device rotation after a deep link re-subscribes and
     * replays the same value, duplicate-appending it onto [MultiBackstack]'s current tab.
     */
    fun onDeepLinkHandled() {
        pendingRequests.clearNavigation()
    }

    /**
     * Unified handler for all Meshtastic deep links and OS intents.
     *
     * This method orchestrates two distinct types of URI handling:
     * 1. **Navigation:** First attempts to parse the URI into a typed [NavKey] backstack via [DeepLinkRouter]. If
     *    successful, navigates the user to the target screen.
     * 2. **Data Import:** If navigation fails, falls back to legacy contact/channel parsing via
     *    [dispatchMeshtasticUri]. This triggers import dialogs for shared nodes or channel configurations.
     */
    fun handleDeepLink(uri: CommonUri, onInvalid: () -> Unit = {}) {
        // Try navigation routing first
        val navKeys = DeepLinkRouter.route(uri)
        if (navKeys != null) {
            pendingRequests.navigate(navKeys)
            return
        }

        // Fallback to channel/contact importing
        uri.dispatchMeshtasticUri(
            onContact = { setSharedContactRequested(it) },
            onChannel = { setRequestChannelSet(it) },
            onInvalid = {
                Logger.w { "Import URI rejected: ${uri.toSanitizedImportSummary()}" }
                onInvalid()
            },
        )
    }

    val theme: StateFlow<Int> = uiPrefs.theme

    val locale: StateFlow<String> = uiPrefs.locale

    val measurementSystem: StateFlow<MeasurementSystem> = localeUnitsProvider.measurementSystem

    /**
     * The connected device's demodulation floor, from its preset or, on custom LoRa settings, its own spreading factor;
     * distinct so it only changes when the floor itself does, not on unrelated LoRa edits.
     */
    val snrLimit: StateFlow<Float> =
        radioConfigRepository.localConfigFlow
            .map { it.lora.snrLimit }
            .distinctUntilChanged()
            .stateInWhileSubscribed(initialValue = ChannelOption.DEFAULT.snrLimit)

    /** The connected device's own noise floor in dBm, null until it reports one. */
    val noiseFloor: StateFlow<Int?> =
        nodeDB.localStats.map { it.noiseFloorOrNull }.distinctUntilChanged().stateInWhileSubscribed(initialValue = null)

    /** Opt-out for applying an event edition's ambient theme (accent + typeface) app-wide. */
    val eventThemeEnabled: StateFlow<Boolean> = uiPrefs.eventThemeEnabled

    fun setEventThemeEnabled(enabled: Boolean) = uiPrefs.setEventThemeEnabled(enabled)

    val firmwareEdition = meshLogRepository.getMyNodeInfo().map { nodeInfo -> nodeInfo?.firmware_edition }

    val eventEdition: StateFlow<EventFirmwareEdition?> =
        combine(firmwareEdition, connectionState) { edition, state ->
            edition?.name?.takeIf { state is ConnectionState.Connected }
        }
            .distinctUntilChanged()
            // Observe rather than read once, so a manifest refresh that lands after connecting reaches the branding
            // already on screen instead of waiting for a reconnect.
            .flatMapLatest { editionName ->
                editionName?.let { eventFirmwareRepository.observeEdition(it) } ?: flowOf(null)
            }
            .stateInWhileSubscribed(initialValue = null)

    val clientNotification: StateFlow<ClientNotification?> = serviceRepository.clientNotification

    fun clearClientNotification(notification: ClientNotification) {
        serviceRepository.clearClientNotification()
        serviceNotifications.clearClientNotification(notification)
    }

    val lockdownState = serviceRepository.lockdownState
    val lockdownTokenInfo = serviceRepository.lockdownTokenInfo

    fun sendLockdownUnlock(
        passphrase: String,
        bootTtl: Int = DEFAULT_BOOT_TTL,
        hourTtl: Int = 0,
        maxSessionSeconds: Int = 0,
        disable: Boolean = false,
    ): Boolean = lockdownCoordinator.submitPassphrase(passphrase, bootTtl, hourTtl, maxSessionSeconds, disable)

    fun sendLockNow(): Boolean = lockdownCoordinator.lockNow()

    fun clearLockdownState() {
        serviceRepository.clearLockdownState()
    }

    /** Emits events for mesh network send/receive activity. */
    val meshActivity: Flow<MeshActivity> = radioInterfaceService.meshActivity

    val currentDeviceAddressFlow: StateFlow<String?> = radioInterfaceService.currentDeviceAddressFlow

    val scrollToTopEventFlow: Flow<ScrollToTopEvent>
        field: MutableSharedFlow<ScrollToTopEvent> =
        MutableSharedFlow(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    fun emitScrollToTopEvent(event: ScrollToTopEvent) {
        scrollToTopEventFlow.tryEmit(event)
    }

    fun tracerouteMapAvailability(forwardRoute: List<Int>, returnRoute: List<Int>): TracerouteMapAvailability =
        evaluateTracerouteMapAvailability(
            forwardRoute = forwardRoute,
            returnRoute = returnRoute,
            positionedNodeNums =
            nodeDB.nodeDBbyNum.value.values.filter { it.validPosition != null }.map { it.num }.toSet(),
        )

    fun showAlert(
        title: String? = null,
        titleRes: StringResource? = null,
        message: String? = null,
        messageRes: StringResource? = null,
        composableMessage: ComposableContent? = null,
        html: String? = null,
        onConfirm: (() -> Unit)? = {},
        onDismiss: (() -> Unit)? = null,
        confirmText: String? = null,
        confirmTextRes: StringResource? = null,
        dismissText: String? = null,
        dismissTextRes: StringResource? = null,
        choices: Map<String, () -> Unit> = emptyMap(),
    ) {
        alertManager.showAlert(
            title = title,
            titleRes = titleRes,
            message = message,
            messageRes = messageRes,
            composableMessage = composableMessage,
            html = html,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
            confirmText = confirmText,
            confirmTextRes = confirmTextRes,
            dismissText = dismissText,
            dismissTextRes = dismissTextRes,
            choices = choices,
        )
    }

    fun dismissAlert() {
        alertManager.dismissAlert()
    }

    fun showSnackbar(message: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        snackbarManager.showSnackbar(message = message, actionLabel = actionLabel, onAction = onAction)
    }

    fun setDeviceAddress(address: String) {
        safeLaunch(tag = "setDeviceAddress") { radioController.setDeviceAddress(address) }
    }

    val unreadMessageCount =
        packetRepository.getUnreadCountTotal().map { it.coerceAtLeast(0) }.stateInWhileSubscribed(initialValue = 0)

    // hardware info about our local device (can be null)
    val myNodeInfo: StateFlow<MyNodeInfo?>
        get() = nodeDB.myNodeInfo

    init {
        serviceRepository.errorMessage
            .filterNotNull()
            .onEach {
                showAlert(
                    titleRes = Res.string.client_notification,
                    message = it,
                    onConfirm = { serviceRepository.clearErrorMessage() },
                )
            }
            .launchIn(viewModelScope)

        serviceRepository.clientNotification
            .filterNotNull()
            .onEach { notification ->
                val firmwareUpdateStatus = firmwareUpdateStatusRepository.status.value
                if (notification.isOtaStatusNotification() && firmwareUpdateStatus.isOtaUpdateActive) {
                    Logger.i { "Suppressing OTA status ClientNotification generic alert during firmware update" }
                    if (!firmwareUpdateStatus.isAwaitingOtaStatus) {
                        clearClientNotification(notification)
                    }
                    return@onEach
                }
                val isCompromised = notification.low_entropy_key != null || notification.duplicated_public_key != null
                showAlert(
                    titleRes = Res.string.client_notification,
                    message =
                    if (isCompromised) getStringSuspend(Res.string.compromised_keys) else notification.message,
                    onConfirm = {
                        // Action for compromised keys should be handled via a callback or event
                        clearClientNotification(notification)
                    },
                    onDismiss = { clearClientNotification(notification) },
                )
            }
            .launchIn(viewModelScope)

        Logger.d { "UIViewModel created" }
    }

    val sharedContactRequested: StateFlow<SharedContact?> = pendingRequests.sharedContact

    fun setSharedContactRequested(contact: SharedContact?) {
        pendingRequests.setSharedContact(contact)
        if (contact != null) notifyImportPendingIfNotConnected(Res.string.import_pending_contact_connect)
    }

    /**
     * The import dialogs in `SharedDialogs` only render while [ConnectionState.Connected], so a QR scanned while
     * disconnected would otherwise queue silently with no feedback.
     */
    private fun notifyImportPendingIfNotConnected(messageRes: StringResource) {
        if (connectionState.value is ConnectionState.Connected) return
        safeLaunch(tag = "notifyImportPending") { snackbarManager.showSnackbar(message = getStringSuspend(messageRes)) }
    }

    /** Clears the pending shared contact request. */
    fun clearSharedContactRequested() {
        pendingRequests.setSharedContact(null)
    }

    /** Canonical app-level connection state, sourced from [ServiceRepository.connectionState]. */
    val connectionState
        get() = serviceRepository.connectionState

    val requestChannelSet: StateFlow<ChannelSet?> = pendingRequests.channelSet

    /** Identifies the pending channel request, distinct even when the same link arrives twice. */
    val requestChannelId: StateFlow<Int> = pendingRequests.channelRequestId

    fun setRequestChannelSet(channelSet: ChannelSet?) {
        pendingRequests.setChannelSet(channelSet)
    }

    val latestStableFirmwareRelease = firmwareReleaseRepository.stableRelease.mapNotNull { it?.asDeviceVersion() }

    /** Clears the pending channel set import request. */
    fun clearRequestChannelUrl() {
        pendingRequests.setChannelSet(null)
    }

    override fun onCleared() {
        super.onCleared()
        Logger.d { "UIViewModel cleared" }
    }

    val tracerouteResponse: Flow<TracerouteResponse?>
        get() = serviceRepository.tracerouteResponse

    fun clearTracerouteResponse() {
        serviceRepository.clearTracerouteResponse()
    }

    val neighborInfoResponse: StateFlow<String?> = serviceRepository.neighborInfoResponse

    fun clearNeighborInfoResponse() {
        serviceRepository.clearNeighborInfoResponse()
    }

    /** False until the node table's first load, which an empty table also completes. */
    val nodesLoaded: StateFlow<Boolean> = nodeDB.getNodes().map { true }.stateInWhileSubscribed(initialValue = false)

    val appIntroCompleted: StateFlow<Boolean> = uiPrefs.appIntroCompleted

    fun onAppIntroCompleted() {
        uiPrefs.setAppIntroCompleted(true)
    }

    companion object {
        private const val DEFAULT_BOOT_TTL = LockdownPassphraseStore.DEFAULT_BOOTS
    }
}

internal fun CommonUri.toSanitizedImportSummary(): String {
    val fragmentLength = fragment?.length ?: 0
    val hasFragment = !fragment.isNullOrBlank()
    // getQueryParameterNames throws on opaque URIs such as mailto:x
    val queryParameterCount = if (isOpaque) 0 else getQueryParameterNames().size
    // pathSegments values are not logged: a malformed channel URL can still leak structure (e.g.
    // a malformed "/e/" path). pathSegmentCount is enough to diagnose routing without exposing it.
    val schemeLength = scheme?.length ?: 0
    val meshtasticHost = host?.removePrefix("www.").equals(MESHTASTIC_HOST, ignoreCase = true)
    return "rawLength=${toString().length} schemeLength=$schemeLength " +
        "meshtasticHost=$meshtasticHost hostLength=${host?.length ?: 0} " +
        "pathSegmentCount=${pathSegments.size} hasFragment=$hasFragment " +
        "fragmentLength=$fragmentLength queryParameterCount=$queryParameterCount"
}
