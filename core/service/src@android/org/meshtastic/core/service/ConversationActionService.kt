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

import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.RemoteInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.meshtastic.core.common.di.graphAccessor
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.MeshNotificationManager
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.usecase.SendMessageUseCase
import org.meshtastic.core.service.di.CoreServiceAndroidAccessors

/**
 * Runs a conversation notification's reply, mark-as-read and thumbs-up actions, which open no UI.
 *
 * A Service rather than a receiver because Android Auto's notification-messaging contract has these actions handled by
 * a Service; the platform allowlists the app to start one from a notification action. A successful action re-posts or
 * cancels the conversation, which is the only feedback the phone, a watch or a car gets. A failed reply cancels it so
 * the reply field never hangs; a failed thumbs-up has nothing pending and leaves the conversation in the tray.
 */
class ConversationActionService : Service() {

    private val accessors: CoreServiceAndroidAccessors by lazy { graphAccessor<CoreServiceAndroidAccessors>() }
    private val sendMessageUseCase: SendMessageUseCase by lazy { accessors.sendMessageUseCase }
    private val packetRepository: PacketRepository by lazy { accessors.packetRepository }
    private val radioController: RadioController by lazy { accessors.radioController }
    private val serviceNotifications: MeshNotificationManager by lazy { accessors.meshNotificationManager }
    private val dispatchers: CoroutineDispatchers by lazy { accessors.coroutineDispatchers }
    private val scope by lazy { CoroutineScope(SupervisorJob() + dispatchers.io) }

    // stopSelf(startId) is a no-op unless startId is the newest start, so the service only stops once the last
    // outstanding action has finished, however the actions interleave.
    private var running = 0
    private var newestStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        synchronized(this) {
            running++
            newestStartId = startId
        }
        scope.launch {
            try {
                if (intent != null) handle(intent)
            } finally {
                finishedStartId()?.let(::stopSelf)
            }
        }
        return START_NOT_STICKY
    }

    /** The start id to stop with once the last outstanding action is done, or null while others still run. */
    private fun finishedStartId(): Int? = synchronized(this) {
        running--
        if (running == 0) newestStartId else null
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun handle(intent: Intent) {
        ConversationActionHandler(
            sendMessageUseCase = sendMessageUseCase,
            radioController = radioController,
            notifications = serviceNotifications,
            clearUnreadCount = packetRepository::clearUnreadCount,
            reactionSource = packetRepository::activeSource,
        )
            .handle(
                action = intent.action,
                contactKey = intent.getStringExtra(EXTRA_CONTACT_KEY),
                replyText = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_TEXT_REPLY)?.toString(),
                emoji = intent.getStringExtra(EXTRA_EMOJI),
                replyId = intent.getIntExtra(EXTRA_REPLY_ID, 0),
            )
    }

    companion object {
        const val ACTION_REPLY = ConversationActionHandler.ACTION_REPLY
        const val ACTION_MARK_AS_READ = ConversationActionHandler.ACTION_MARK_AS_READ
        const val ACTION_REACT = ConversationActionHandler.ACTION_REACT
        const val EXTRA_CONTACT_KEY = "contact_key"
        const val EXTRA_REPLY_ID = "reply_id"
        const val EXTRA_EMOJI = "emoji"
        const val KEY_TEXT_REPLY = "key_text_reply"
    }
}
