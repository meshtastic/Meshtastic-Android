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
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.TaskStackBuilder
import android.content.ContentResolver.SCHEME_ANDROID_RESOURCE
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.LocusIdCompat
import androidx.core.content.getSystemService
import androidx.core.graphics.drawable.IconCompat
import androidx.core.net.toUri
import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.common.util.DateFormatter
import org.meshtastic.core.common.util.PendingIntents
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.formatDurationSuspend
import org.meshtastic.core.resources.getPluralStringSuspend
import org.meshtastic.core.resources.getStringSuspend
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.DurationUnit

/** Turns [NotificationSpec]s into platform notifications and posts them; the only place that touches the framework. */
@Suppress("TooManyFunctions")
internal class AndroidNotificationSystem(private val context: Context) : NotificationSystem {

    private val manager by lazy {
        checkNotNull(context.getSystemService<NotificationManager>()) { "NotificationManager not found" }
    }

    private val iconCache = ConcurrentHashMap<AvatarSpec, IconCompat>()

    override val applicationLabel: String by lazy {
        context.applicationInfo.loadLabel(context.packageManager).toString().ifBlank { context.packageName }
    }

    override fun notify(tag: String?, id: Int, spec: NotificationSpec) = manager.notify(tag, id, build(spec))

    override fun cancel(tag: String?, id: Int) = manager.cancel(tag, id)

    override fun cancelAll() = manager.cancelAll()

    override fun activeNotifications(): List<ActiveNotification> = manager.activeNotifications.map { sbn ->
        val notification = sbn.notification
        val latest =
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
                ?.messages
                ?.lastOrNull()
                ?.let { message ->
                    val text = message.text?.toString()
                    val sender = message.person?.name?.toString()
                    text?.let { ActiveNotification.LatestMessage(sender, it) }
                }
        ActiveNotification(
            tag = sbn.tag,
            id = sbn.id,
            group = notification.group,
            isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0,
            latestMessage = latest,
            title = notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            text = notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
        )
    }

    override fun isActive(tag: String?, id: Int): Boolean =
        manager.activeNotifications.any { it.tag == tag && it.id == id }

    override fun notificationsEnabled(): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    override fun isBlocked(channelId: String): Boolean =
        manager.getNotificationChannel(channelId)?.importance == NotificationManager.IMPORTANCE_NONE

    override fun hasChannel(channelId: String): Boolean = manager.getNotificationChannel(channelId) != null

    override fun removeChannels(channelIds: List<String>) {
        channelIds.filter(::hasChannel).forEach(manager::deleteNotificationChannel)
    }

    override fun createGroups(groups: List<GroupLabel>) {
        manager.createNotificationChannelGroups(groups.map { NotificationChannelGroup(it.spec.id, it.name) })
    }

    override fun createChannels(channels: List<ChannelLabel>) {
        manager.createNotificationChannels(channels.map { it.spec.toChannel(context, it.name, it.description) })
    }

    @Suppress("LongMethod", "CyclomaticComplexMethod")
    override fun build(spec: NotificationSpec): Notification {
        val builder =
            NotificationCompat.Builder(context, spec.channel.id)
                .setSmallIcon(AppRes.notificationIcon(context))
                .setColor(NOTIFICATION_COLOR)
                .setVisibility(spec.visibility)
                .setContentIntent(contentIntent(spec.tap))
                .setAutoCancel(spec.autoCancel)
                .setOngoing(spec.ongoing)
                .setOnlyAlertOnce(spec.onlyAlertOnce)
        if (spec.silent) builder.setSilent(true)
        spec.category?.let(builder::setCategory)
        spec.title?.let(builder::setContentTitle)
        spec.text?.let(builder::setContentText)
        spec.subText?.let(builder::setSubText)
        spec.style?.let { builder.setStyle(style(it)) }
        spec.showWhen?.let(builder::setShowWhen)
        spec.whenMillis?.let(builder::setWhen)
        spec.timeoutAfterMillis?.let(builder::setTimeoutAfter)
        if (spec.countdownChronometer) builder.setUsesChronometer(true).setChronometerCountDown(true)
        if (spec.foregroundImmediate) {
            builder.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        }
        spec.progressBar?.let { builder.setProgress(it.max, it.value, false) }
        if (spec.requestPromotedOngoing) builder.setRequestPromotedOngoing(true)
        spec.shortCriticalText?.let(builder::setShortCriticalText)
        spec.group?.let(builder::setGroup)
        if (spec.groupSummary) builder.setGroupSummary(true)
        if (spec.groupAlertChildrenOnly) builder.setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
        spec.shortcutId?.let { builder.setShortcutId(it).setLocusId(LocusIdCompat(it)) }
        spec.people.forEach { builder.addPerson(person(it)) }
        spec.bubble?.let { builder.setBubbleMetadata(bubble(it)) }
        spec.largeIcon?.let { builder.setLargeIcon(icon(it).toIcon(context)) }
        spec.actions.forEach { builder.addAction(action(it)) }
        return builder.build()
    }

    private fun style(style: StyleSpec): NotificationCompat.Style = when (style) {
        is StyleSpec.BigText -> NotificationCompat.BigTextStyle().bigText(style.text)

        is StyleSpec.Inbox ->
            NotificationCompat.InboxStyle().setBigContentTitle(style.title).also { inbox ->
                style.lines.forEach(inbox::addLine)
            }

        is StyleSpec.Progress ->
            NotificationCompat.ProgressStyle().setProgressIndeterminate(style.percent == null).also { progress ->
                style.percent?.let { progress.setProgress(it) }
            }

        is StyleSpec.Messaging ->
            NotificationCompat.MessagingStyle(person(style.user))
                .setGroupConversation(style.isGroup)
                .setConversationTitle(style.conversationTitle)
                .also { messaging ->
                    style.messages.forEach { message ->
                        val compat =
                            NotificationCompat.MessagingStyle.Message(
                                message.text,
                                message.timestamp,
                                message.person?.let(::person),
                            )
                        if (message.historic) messaging.addHistoricMessage(compat) else messaging.addMessage(compat)
                    }
                }
    }

    private fun person(spec: PersonSpec): Person = Person.Builder()
        .setName(spec.name)
        .setKey(spec.key)
        .setImportant(spec.important)
        .apply { spec.avatar?.let { setIcon(icon(it)) } }
        .build()

    private fun icon(avatar: AvatarSpec): IconCompat = iconCache.getOrPut(avatar) { avatar.createIcon() }

    private fun contentIntent(tap: TapTarget): PendingIntent = when (tap) {
        TapTarget.OpenApp -> openAppIntent
        is TapTarget.DeepLink -> deepLinkIntent(tap)
    }

    private val openAppIntent: PendingIntent by lazy {
        val intent =
            Intent(context, Class.forName(MAIN_ACTIVITY_CLASS)).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
        PendingIntents.activity(context, 0, intent, updateCurrent = true)
    }

    /** Each link is its own PendingIntent because the URI takes part in intent equality. */
    private fun deepLinkIntent(target: TapTarget.DeepLink): PendingIntent {
        val intent =
            Intent(Intent.ACTION_VIEW, target.uri.toUri(), context, Class.forName(MAIN_ACTIVITY_CLASS)).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
        return TaskStackBuilder.create(context).run {
            addNextIntentWithParentStack(intent)
            PendingIntents.taskStack(this, target.requestCode, updateCurrent = true)
        }
    }

    /**
     * The intent carries no task flags, because the platform applies FLAG_ACTIVITY_NEW_DOCUMENT and
     * FLAG_ACTIVITY_MULTIPLE_TASK for a bubble itself; setting them here launches outside the bubble and collapses it.
     */
    private fun bubble(spec: BubbleSpec): NotificationCompat.BubbleMetadata {
        val intent = Intent(Intent.ACTION_VIEW, spec.deepLinkUri.toUri(), context, Class.forName(spec.activityClass))
        return NotificationCompat.BubbleMetadata.Builder(
            PendingIntents.activity(
                context,
                spec.requestCode,
                intent,
                updateCurrent = true,
                mutableReason = BUBBLE_MUTABLE_REASON.takeIf { spec.mutable },
            ),
            icon(spec.icon),
        )
            .setDesiredHeight(spec.desiredHeightDp)
            .setAutoExpandBubble(spec.autoExpand)
            .setSuppressNotification(spec.suppressNotification)
            .build()
    }

    private fun action(spec: ActionSpec): NotificationCompat.Action {
        val builder =
            when (spec.kind) {
                ActionKind.StopLiveUpdate -> {
                    val pending =
                        PendingIntents.broadcast(
                            context,
                            spec.requestCode,
                            intent(spec.intent),
                            updateCurrent = true,
                            mutableReason = ACTION_MUTABLE_REASON.takeIf { spec.mutable },
                        )
                    NotificationCompat.Action.Builder(
                        android.R.drawable.ic_menu_close_clear_cancel,
                        spec.label,
                        pending,
                    )
                }

                else -> {
                    val pending =
                        PendingIntents.service(
                            context,
                            spec.requestCode,
                            intent(spec.intent),
                            updateCurrent = true,
                            mutableReason = ACTION_MUTABLE_REASON.takeIf { spec.mutable },
                        )
                    val iconRes =
                        when (spec.kind) {
                            ActionKind.Reply -> android.R.drawable.ic_menu_send
                            ActionKind.MarkAsRead -> android.R.drawable.ic_menu_view
                            else -> android.R.drawable.ic_menu_add
                        }
                    NotificationCompat.Action.Builder(iconRes, spec.label, pending)
                }
            }
        spec.remoteInputLabel?.let {
            builder.addRemoteInput(RemoteInput.Builder(ConversationActionService.KEY_TEXT_REPLY).setLabel(it).build())
        }
        when (spec.kind) {
            ActionKind.Reply -> builder.setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            ActionKind.MarkAsRead -> builder.setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            ActionKind.React -> builder.setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_THUMBS_UP)
            ActionKind.StopLiveUpdate -> Unit
        }
        return builder
            .setShowsUserInterface(spec.showsUserInterface)
            .setAllowGeneratedReplies(spec.allowGeneratedReplies)
            .build()
    }

    private fun intent(spec: IntentSpec): Intent {
        val component =
            when (spec.target) {
                IntentTarget.ConversationActionService -> ConversationActionService::class.java
                IntentTarget.LiveUpdateStopReceiver -> LiveUpdateStopReceiver::class.java
            }
        val data =
            spec.dataUri?.toUri()?.buildUpon()?.apply {
                spec.packetQuery?.let { appendQueryParameter("packet", it.toString()) }
            }
        return Intent(spec.action, data?.build(), context, component).apply {
            spec.contactKey?.let { putExtra(ConversationActionService.EXTRA_CONTACT_KEY, it) }
            spec.replyId?.let { putExtra(ConversationActionService.EXTRA_REPLY_ID, it) }
            spec.emoji?.let { putExtra(ConversationActionService.EXTRA_EMOJI, it) }
        }
    }

    private companion object {
        const val BUBBLE_MUTABLE_REASON =
            "the platform adds its bubble task flags to the intent, which needs a mutable one"
        const val ACTION_MUTABLE_REASON = "Android Auto and Wear fill the RemoteInput reply into the intent"
        const val MAIN_ACTIVITY_CLASS = "org.meshtastic.app.MainActivity"
    }
}

/** Resolves text through the Compose resource loader. */
internal object ComposeNotificationText : NotificationText {
    override suspend fun string(resource: StringResource): String = getStringSuspend(resource)

    override suspend fun string(resource: StringResource, arg1: Any): String = getStringSuspend(resource, arg1)

    override suspend fun string(resource: StringResource, arg1: Any, arg2: Any): String =
        getStringSuspend(resource, arg1, arg2)

    override suspend fun string(resource: StringResource, arg1: Any, arg2: Any, arg3: Any): String =
        getStringSuspend(resource, arg1, arg2, arg3)

    override suspend fun plural(resource: PluralStringResource, quantity: Int, arg1: Any): String =
        getPluralStringSuspend(resource, quantity, arg1)

    override suspend fun resolve(text: UiText): String = text.resolve()

    override suspend fun duration(totalSeconds: Long, smallest: DurationUnit): String =
        formatDurationSuspend(totalSeconds, smallest)

    override fun relativeTime(epochMillis: Long): String = DateFormatter.formatRelativeTime(epochMillis)
}

private fun NotificationChannelSpec.toChannel(
    context: Context,
    name: String,
    description: String,
): NotificationChannel = NotificationChannel(id, name, importance).also { channel ->
    channel.description = description
    channel.group = group.id
    channel.lightColor = NOTIFICATION_COLOR
    channel.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
    channel.setShowBadge(true)
    when (this) {
        NotificationChannelSpec.Service -> {
            channel.lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            channel.setShowBadge(false)
        }

        NotificationChannelSpec.Alerts -> {
            channel.enableLights(true)
            channel.enableVibration(true)
            val alertSound =
                "$SCHEME_ANDROID_RESOURCE://${context.packageName}/${AppRes.alertSound(context)}".toUri()
            channel.setSound(alertSound, soundAttributes(AudioAttributes.USAGE_ALARM))
        }

        NotificationChannelSpec.LowBatteryRemote -> {
            channel.enableVibration(true)
            channel.setSound(defaultSound(), soundAttributes(AudioAttributes.USAGE_NOTIFICATION))
        }

        NotificationChannelSpec.DirectMessages,
        NotificationChannelSpec.Broadcasts,
        NotificationChannelSpec.Waypoints,
        NotificationChannelSpec.Reactions,
        NotificationChannelSpec.NewNodes,
        NotificationChannelSpec.LowBattery,
        NotificationChannelSpec.DeviceStatus,
        ->
            channel.setSound(defaultSound(), soundAttributes(AudioAttributes.USAGE_NOTIFICATION))

        NotificationChannelSpec.PublicAlertImportant ->
            channel.setSound(defaultSound(), soundAttributes(AudioAttributes.USAGE_NOTIFICATION))

        NotificationChannelSpec.PublicAlertEmergency -> {
            channel.enableLights(true)
            channel.enableVibration(true)
            channel.setSound(defaultSound(), soundAttributes(AudioAttributes.USAGE_ALARM))
        }

        NotificationChannelSpec.MeshBeacon,
        NotificationChannelSpec.Client,
        NotificationChannelSpec.PublicAlertRoutine,
        -> Unit
    }
}

private fun defaultSound(): Uri? = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

private fun soundAttributes(usage: Int): AudioAttributes =
    AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

internal fun AvatarSpec.createIcon(): IconCompat = when (kind) {
    AvatarKind.Label -> PersonIconFactory.createLabel(label, background, foreground, rounded = false)
    AvatarKind.ChannelBadge -> PersonIconFactory.createLabel(label, background, foreground, rounded = true)
    AvatarKind.Initial -> PersonIconFactory.create(label, background, foreground)
    AvatarKind.Adaptive -> PersonIconFactory.createAdaptive(label, background, foreground)
}
