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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.meshtastic.core.common.di.asServiceScope
import org.meshtastic.core.common.state.RadioOperationLock
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.Node
import org.meshtastic.core.repository.FirmwareUpdateStatusRepository
import org.meshtastic.core.repository.SERVICE_NOTIFY_ID
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.platform.FakeLocaleUnitsProvider
import org.meshtastic.core.testing.prefs.FakeLiveUpdatePrefs
import org.meshtastic.core.testing.prefs.FakeMeshPrefs
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.proto.User
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

/** A manager over the fakes, the way every notification test builds it. */
internal class NotificationHarness(scope: CoroutineScope) {
    val system = FakeNotificationSystem()
    val nodes = FakeNodeRepository()
    val packets = ScriptedPacketRepository()
    val radioConfig = FakeRadioConfigRepository()
    val shortcuts = FakeShortcutSink()
    val firmwareUpdateStatus = FirmwareUpdateStatusRepository()
    val liveUpdatePrefs = FakeLiveUpdatePrefs()
    val newNodeClock = TestTimeSource()

    private val publisher =
        ConversationShortcutPublisher(
            sink = shortcuts,
            strings = KeyedNotificationText,
            nodeRepository = nodes,
            packetRepository = packets,
            radioConfigRepository = radioConfig,
            dispatchers =
            CoroutineDispatchers(
                io = Dispatchers.Unconfined,
                main = Dispatchers.Unconfined,
                default = Dispatchers.Unconfined,
            ),
        )

    val manager =
        MeshNotificationManagerImpl(
            system = system,
            strings = KeyedNotificationText,
            packetRepository = lazy { packets },
            nodeRepository = lazy { nodes },
            conversationShortcutPublisher = lazy { publisher },
            radioConfigRepository = lazy { radioConfig },
            radioOperationLock = RadioOperationLock(),
            firmwareUpdateStatusRepository = firmwareUpdateStatus,
            liveUpdatePrefs = liveUpdatePrefs,
            meshPrefs = FakeMeshPrefs(),
            localeUnitsProvider = FakeLocaleUnitsProvider(),
            scope = scope.asServiceScope(),
            newNodeClock = newNodeClock,
        )

    fun serviceSpec(): NotificationSpec? = system.active[FakeNotificationSystem.Slot(null, SERVICE_NOTIFY_ID)]

    fun serviceBigText(): String? = (serviceSpec()?.style as? StyleSpec.BigText)?.text
}

/** Runs everything due now plus the Live Update throttle that follows a first emission. */
internal suspend fun TestScope.settle() {
    runCurrent()
    advanceTimeBy(THROTTLE_PASS)
    runCurrent()
}

private val THROTTLE_PASS = 3.seconds

internal fun message(sender: Node, text: String, read: Boolean, receivedTime: Long): Message = Message(
    uuid = receivedTime,
    receivedTime = receivedTime,
    node = sender,
    text = text,
    fromLocal = false,
    time = "",
    read = read,
    status = null,
    routingError = 0,
    packetId = receivedTime.toInt(),
    emojis = emptyList(),
    snr = 0f,
    rssi = 0,
    hopsAway = 0,
    replyId = null,
)

internal fun namedNode(num: Int, id: String, longName: String, shortName: String) = Node(
    num = num,
    user =
    User.Builder()
        .also { wb ->
            wb.id = id
            wb.long_name = longName
            wb.short_name = shortName
        }
        .build(),
)
