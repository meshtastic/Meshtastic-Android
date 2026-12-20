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
package org.meshtastic.feature.xr

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.xr.arcore.QrCode
import androidx.xr.arcore.TrackingState
import androidx.xr.compose.platform.LocalSession
import androidx.xr.runtime.Config
import androidx.xr.runtime.QrCodeTrackingMode
import androidx.xr.runtime.Session
import androidx.xr.runtime.SessionConfigureSuccess
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.di.graphAccessor
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_int_qr_connect
import org.meshtastic.core.resources.xr_int_qr_denied
import org.meshtastic.core.resources.xr_int_qr_join
import org.meshtastic.core.resources.xr_int_qr_scan
import org.meshtastic.core.resources.xr_int_qr_unopened
import org.meshtastic.feature.xr.di.FeatureXrAccessors
import org.meshtastic.feature.xr.scene.mainExecutor
import org.meshtastic.feature.xr.table.PassthroughQr
import org.meshtastic.feature.xr.table.QrOffer

/**
 * Watches passthrough for Meshtastic QR codes: a channel link offers to join, a radio label offers to connect. Taking
 * the offer hands the link to the app's own deep-link handling, which shows its usual confirmation. QR tracking needs
 * scene understanding; until it is granted a chip asks for it, and asks again after a denial.
 */
internal object PassthroughQrOverlay : TableOverlay {
    @Composable
    override fun parts(): TableOverlayParts {
        val context = LocalContext.current
        val session = LocalSession.current
        var offer by remember { mutableStateOf<QrOffer?>(null) }
        var taken by remember { mutableStateOf(emptySet<String>()) }
        var seen by remember { mutableStateOf(emptyList<String>()) }
        val grant = rememberSceneUnderstandingGrant(settingsFallback = true)
        var granted by remember { mutableStateOf(grant.granted) }
        var denied by remember { mutableStateOf(false) }
        var unopened by remember { mutableStateOf(false) }
        // A grant from the settings page arrives while the app is paused.
        LifecycleResumeEffect(grant) {
            granted = grant.granted
            if (granted) denied = false
            onPauseOrDispose {}
        }
        val scope = rememberCoroutineScope()
        LaunchedEffect(session, granted) {
            if (session == null || !granted) return@LaunchedEffect
            SessionQrCodes.tracked(session).collect { codes ->
                seen = codes
                val (next, still) = PassthroughQr.next(seen, taken)
                offer = next
                taken = still
            }
        }
        return TableOverlayParts(
            chip = {
                if (session != null && !granted) {
                    val label = if (denied) Res.string.xr_int_qr_denied else Res.string.xr_int_qr_scan
                    ToggleChip(stringResource(label), false) {
                        scope.launch {
                            granted = grant.request()
                            denied = !granted
                        }
                    }
                }
                offer?.let { shown ->
                    val label =
                        when (shown) {
                            is QrOffer.Join -> stringResource(Res.string.xr_int_qr_join)
                            is QrOffer.Connect -> stringResource(Res.string.xr_int_qr_connect)
                        }
                    ToggleChip(label, false) {
                        taken = taken + shown.link
                        offer = PassthroughQr.next(seen, taken).first
                        unopened = !openLink(context, shown.link)
                    }
                }
                if (unopened) {
                    ToggleChip(stringResource(Res.string.xr_int_qr_unopened), false) { unopened = false }
                }
            },
            entities = { _, _ -> },
        )
    }
}

/** Hands [link] to the app's own deep-link activity; false when none of its activities takes it. */
private fun openLink(context: Context, link: String): Boolean {
    val intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(link))
            .setPackage(context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        context.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        Logger.w(e) { "No activity takes a scanned Meshtastic link" }
        false
    }
}

/** Lets go of [session]'s shared QR scan once the composition that owns the session leaves. */
@Composable
internal fun ReleaseQrCodesWith(session: Session) {
    DisposableEffect(session) { onDispose { SessionQrCodes.release(session) } }
}

/**
 * One QR scan per session, shared by every table that shows the overlay: tracking is switched on while anything
 * collects and given back as it was when the last stops.
 */
private object SessionQrCodes {
    private var session: Session? = null
    private var scope: CoroutineScope? = null
    private var codes: SharedFlow<List<String>>? = null

    /** The data of the QR codes the session is tracking now. Main thread only. */
    fun tracked(session: Session): SharedFlow<List<String>> {
        codes
            ?.takeIf { this.session === session }
            ?.let {
                return it
            }
        scope?.cancel()
        val app = graphAccessor<FeatureXrAccessors>().applicationScope
        val made = app + SupervisorJob(app.coroutineContext[Job]) + mainExecutor.asCoroutineDispatcher()
        val shared = scan(session).shareIn(made, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), replay = 1)
        this.session = session
        scope = made
        codes = shared
        return shared
    }

    /** Cancels and forgets the scan of [session], unless another session has replaced it. Main thread only. */
    fun release(session: Session) {
        if (this.session !== session) return
        scope?.cancel()
        scope = null
        codes = null
        this.session = null
    }

    private fun scan(session: Session): Flow<List<String>> = flow {
        val prior = session.config.qrCodeTracking
        if (configureForQr(session, QrCodeTrackingMode.DYNAMIC)) {
            try {
                collectCodes(session) { states ->
                    emit(states.filter { it.trackingState == TrackingState.TRACKING }.map { it.data })
                }
            } finally {
                configureForQr(session, prior)
            }
        } else {
            // A completed flow would stay cached for the session; staying open lets the next subscription retry.
            awaitCancellation()
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private suspend fun collectCodes(session: Session, onStates: suspend (List<QrCode.State>) -> Unit) =
    QrCode.subscribe(session)
        .flatMapLatest { codes ->
            if (codes.isEmpty()) flowOf(emptyList()) else combine(codes.map { it.state }) { it.toList() }
        }
        .collect { onStates(it) }

private fun configureForQr(session: Session, mode: QrCodeTrackingMode): Boolean = try {
    val config = Config.Builder(session.config).setQrCodeTracking(mode).build()
    session.configure(config) is SessionConfigureSuccess
} catch (e: SecurityException) {
    qrConfigFailed(e)
} catch (e: IllegalStateException) {
    qrConfigFailed(e)
} catch (e: UnsupportedOperationException) {
    qrConfigFailed(e)
}

private fun qrConfigFailed(error: Exception): Boolean {
    Logger.w(error) { "QR code tracking could not be configured" }
    return false
}
