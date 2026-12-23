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

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.IntentCompat
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.meshtastic.core.common.di.graphAccessor
import org.meshtastic.core.service.di.CoreServiceAndroidAccessors

/**
 * Exported receiver for [SendTextContract.ACTION_SEND_TEXT], gated by `<applicationId>.permission.SEND_TEXT` in the
 * manifest and by the opt-in Settings toggle in [SendTextBroadcastHandler].
 */
class SendTextBroadcastReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != SendTextContract.ACTION_SEND_TEXT) return

        val resultPendingIntent =
            IntentCompat.getParcelableExtra(intent, SendTextContract.EXTRA_PENDING_INTENT, PendingIntent::class.java)
        val callback: ((SendTextCallbackEvent) -> Unit)? = resultPendingIntent?.let { pendingIntent ->
            val appContext = context.applicationContext
            { event -> deliverResult(appContext, pendingIntent, event) }
        }

        val accessors =
            try {
                graphAccessor<CoreServiceAndroidAccessors>()
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                Logger.e(e) { "SendTextBroadcastReceiver: app graph unavailable" }
                callback?.invoke(SendTextCallbackEvent.Failed(SendTextContract.ERROR_SEND_FAILED))
                return
            }

        val request = intent.toSendTextRequest()

        val handler =
            SendTextBroadcastHandler(
                uiPrefs = accessors.uiPrefs,
                serviceRepository = accessors.serviceRepository,
                nodeRepository = accessors.nodeRepository,
                packetRepository = accessors.packetRepository,
                sendMessageUseCase = accessors.sendMessageUseCase,
                rateLimiter = accessors.messageSendRateLimiter,
                deliveryTrackerScope = accessors.applicationCoroutineScope,
            )

        val pendingResult = goAsync()
        accessors.applicationCoroutineScope.launch {
            try {
                handler.handle(request, callback)
            } catch (e: CancellationException) {
                throw e
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                Logger.e(e) { "SendTextBroadcastReceiver: failed to handle broadcast" }
                callback?.invoke(SendTextCallbackEvent.Failed(SendTextContract.ERROR_SEND_FAILED))
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun deliverResult(context: Context, pendingIntent: PendingIntent, event: SendTextCallbackEvent) {
        val fillIn =
            Intent().apply {
                when (event) {
                    is SendTextCallbackEvent.Queued -> {
                        putExtra(SendTextContract.EXTRA_RESULT_STATUS, SendTextContract.STATUS_QUEUED)
                        putExtra(SendTextContract.EXTRA_RESULT_PACKET_ID, event.packetId)
                    }

                    is SendTextCallbackEvent.Acked -> {
                        putExtra(SendTextContract.EXTRA_RESULT_STATUS, SendTextContract.STATUS_ACKED)
                        putExtra(SendTextContract.EXTRA_RESULT_PACKET_ID, event.packetId)
                    }

                    is SendTextCallbackEvent.Failed -> {
                        putExtra(SendTextContract.EXTRA_RESULT_STATUS, SendTextContract.STATUS_FAILED)
                        putExtra(SendTextContract.EXTRA_RESULT_ERROR, event.error)
                        event.packetId?.let { putExtra(SendTextContract.EXTRA_RESULT_PACKET_ID, it) }
                        event.retryAfterSeconds?.let {
                            putExtra(SendTextContract.EXTRA_RESULT_RETRY_AFTER_SECONDS, it)
                        }
                    }
                }
            }
        try {
            pendingIntent.send(context, 0, fillIn)
        } catch (e: PendingIntent.CanceledException) {
            Logger.d(e) { "SendTextBroadcastReceiver: caller PendingIntent was canceled" }
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            Logger.w(e) { "SendTextBroadcastReceiver: failed to deliver callback PendingIntent" }
        }
    }
}

internal fun Intent.toSendTextRequest(): SendTextRequest = SendTextRequest(
    text = getStringExtra(SendTextContract.EXTRA_TEXT),
    channel =
    if (hasExtra(SendTextContract.EXTRA_CHANNEL)) getIntExtra(SendTextContract.EXTRA_CHANNEL, -1) else null,
    to = getStringExtra(SendTextContract.EXTRA_TO),
    wantAck = getBooleanExtra(SendTextContract.EXTRA_WANT_ACK, true),
    version = getIntExtra(SendTextContract.EXTRA_VERSION, SendTextContract.PROTOCOL_VERSION),
)
