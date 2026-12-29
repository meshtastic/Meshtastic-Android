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
import androidx.core.app.NotificationCompat
import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.resources.UiText
import kotlin.time.DurationUnit

/** What a notification does when tapped. */
internal sealed interface TapTarget {
    data object OpenApp : TapTarget

    /**
     * [uri] is opened in the main activity, whose router builds the back stack; [requestCode] only has to be stable.
     */
    data class DeepLink(val uri: String, val requestCode: Int) : TapTarget
}

internal enum class AvatarKind {
    /** Circular, node-colored avatar holding [AvatarSpec.label] verbatim. */
    Label,

    /** Rounded-square badge, for channels. */
    ChannelBadge,

    /** Pill with the first initial of [AvatarSpec.label]. */
    Initial,

    /** Full-bleed adaptive bitmap, which a bubble requires. */
    Adaptive,
}

internal data class AvatarSpec(val label: String, val background: Int, val foreground: Int, val kind: AvatarKind)

internal data class PersonSpec(
    val name: String,
    val key: String,
    val important: Boolean = false,
    val avatar: AvatarSpec? = null,
)

/** A null [person] is the device user, as MessagingStyle requires for the user's own messages. */
internal data class MessageSpec(val text: String, val timestamp: Long, val person: PersonSpec?, val historic: Boolean)

internal sealed interface StyleSpec {
    data class BigText(val text: String) : StyleSpec

    data class Inbox(val title: String, val lines: List<String>) : StyleSpec

    data class Messaging(
        val user: PersonSpec,
        val conversationTitle: String?,
        val isGroup: Boolean,
        val messages: List<MessageSpec>,
    ) : StyleSpec

    /** A null [percent] is indeterminate. */
    data class Progress(val percent: Int?) : StyleSpec
}

internal enum class IntentTarget {
    ConversationActionService,
    LiveUpdateStopReceiver,
}

/**
 * The data URI takes part in PendingIntent identity, so two conversations never share one even if their request codes
 * collide. [packetQuery] is appended to it as a `packet` query parameter.
 */
internal data class IntentSpec(
    val action: String,
    val target: IntentTarget,
    val dataUri: String? = null,
    val packetQuery: Int? = null,
    val contactKey: String? = null,
    val replyId: Int? = null,
    val emoji: String? = null,
)

internal enum class ActionKind {
    Reply,
    MarkAsRead,
    React,
    StopLiveUpdate,
}

internal data class ActionSpec(
    val kind: ActionKind,
    val label: String,
    val intent: IntentSpec,
    val requestCode: Int,
    val mutable: Boolean,
    val remoteInputLabel: String? = null,
    val allowGeneratedReplies: Boolean = true,
    val showsUserInterface: Boolean = false,
)

internal data class BubbleSpec(
    val deepLinkUri: String,
    val requestCode: Int,
    val activityClass: String,
    val mutable: Boolean,
    val desiredHeightDp: Int,
    val autoExpand: Boolean,
    val suppressNotification: Boolean,
    val icon: AvatarSpec,
)

internal data class ProgressBarSpec(val max: Int, val value: Int)

/** Everything a notification shows and does, as data; [NotificationPoster] turns it into a platform notification. */
internal data class NotificationSpec(
    val channel: NotificationChannelSpec,
    val tap: TapTarget = TapTarget.OpenApp,
    val title: String? = null,
    val text: String? = null,
    val subText: String? = null,
    val style: StyleSpec? = null,
    val category: String? = null,
    val visibility: Int = NotificationCompat.VISIBILITY_PUBLIC,
    val autoCancel: Boolean = false,
    val ongoing: Boolean = false,
    val onlyAlertOnce: Boolean = false,
    val silent: Boolean = false,
    val showWhen: Boolean? = null,
    val whenMillis: Long? = null,
    val timeoutAfterMillis: Long? = null,
    val countdownChronometer: Boolean = false,
    val foregroundImmediate: Boolean = false,
    val progressBar: ProgressBarSpec? = null,
    val requestPromotedOngoing: Boolean = false,
    val shortCriticalText: String? = null,
    val group: String? = null,
    val groupSummary: Boolean = false,
    val groupAlertChildrenOnly: Boolean = false,
    val shortcutId: String? = null,
    val people: List<PersonSpec> = emptyList(),
    val bubble: BubbleSpec? = null,
    val largeIcon: AvatarSpec? = null,
    val actions: List<ActionSpec> = emptyList(),
)

/** A posted notification reduced to what the group summary needs. */
internal data class ActiveNotification(
    val tag: String?,
    val id: Int,
    val group: String?,
    val isGroupSummary: Boolean,
    val latestMessage: LatestMessage?,
    val title: String?,
    val text: String?,
) {
    /** [sender] is null when the message carries no person. */
    data class LatestMessage(val sender: String?, val text: String)
}

internal data class ChannelLabel(val spec: NotificationChannelSpec, val name: String, val description: String)

internal data class GroupLabel(val spec: NotificationChannelGroupSpec, val name: String)

/** Posts and reads notifications. */
internal interface NotificationPoster {
    fun notify(tag: String?, id: Int, spec: NotificationSpec)

    fun cancel(tag: String?, id: Int)

    fun cancelAll()

    fun activeNotifications(): List<ActiveNotification>

    fun isActive(tag: String?, id: Int): Boolean

    /** The platform notification for [spec], for `startForeground`. */
    fun build(spec: NotificationSpec): Notification
}

/** Reads and writes the platform's notification channels. */
internal interface NotificationChannelRegistry {
    val applicationLabel: String

    fun notificationsEnabled(): Boolean

    fun isBlocked(channelId: String): Boolean

    fun hasChannel(channelId: String): Boolean

    fun removeChannels(channelIds: List<String>)

    fun createGroups(groups: List<GroupLabel>)

    fun createChannels(channels: List<ChannelLabel>)
}

/** Resolves user-visible text; the Compose resource loader reads Android `Resources`, which a JVM test has none of. */
internal interface NotificationText {
    suspend fun string(resource: StringResource): String

    suspend fun string(resource: StringResource, arg1: Any): String

    suspend fun string(resource: StringResource, arg1: Any, arg2: Any): String

    suspend fun string(resource: StringResource, arg1: Any, arg2: Any, arg3: Any): String

    suspend fun plural(resource: PluralStringResource, quantity: Int, arg1: Any): String

    suspend fun resolve(text: UiText): String

    suspend fun duration(totalSeconds: Long, smallest: DurationUnit = DurationUnit.SECONDS): String

    fun relativeTime(epochMillis: Long): String
}

/** The platform side of notifications, in one object so a test fakes both halves. */
internal interface NotificationSystem :
    NotificationPoster,
    NotificationChannelRegistry
