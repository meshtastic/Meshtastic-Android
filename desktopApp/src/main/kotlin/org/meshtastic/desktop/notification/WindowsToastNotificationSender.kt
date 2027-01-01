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
package org.meshtastic.desktop.notification

import co.touchlab.kermit.Logger
import org.meshtastic.core.repository.Notification
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The app ID Windows files the app's toasts under, registered by `desktopApp/packaging/windows/os-condition.wxf`. */
internal const val WINDOWS_APP_ID = "org.meshtastic.MeshtasticDesktop"

// Windows rejects a toast whose XML is over 5 KB; these keep the worst case, all escaped characters, under it.
private const val MAX_TITLE_CODE_POINTS = 100
private const val MAX_MESSAGE_CODE_POINTS = 500

// A contact key holds a node's own ID, which the node chooses. Windows hands `launch` back as it was given, so only
// a link made of these characters is put there; any other notification opens the app where it was.
private val LAUNCH_SAFE = Regex("[A-Za-z0-9/^!._~?=&%-]{1,150}")

/**
 * Shows Windows toasts. Returns false, leaving the notification to the tray icon, whenever one cannot be shown. A
 * clicked toast calls [onClick] with its [Notification.deepLink], on a thread Windows owns, for as long as the app
 * runs.
 *
 * Every [bridge] call runs on one thread of this sender's own, so the apartment the bridge gives it is nobody else's.
 */
class WindowsToastNotificationSender
internal constructor(
    private val bridge: WindowsToastBridge,
    private val callTimeout: Duration = 5.seconds,
    private val onClick: (deepLink: String?) -> Unit = {},
) : NativeNotificationSender {
    constructor(onClick: (deepLink: String?) -> Unit) : this(WinRtToastBridge(), onClick = onClick)

    private val thread by lazy {
        Executors.newSingleThreadExecutor { Thread(it, "windows-toast").apply { isDaemon = true } }
    }

    // Set for good by a call that outlives callTimeout: its notification is already in the tray, so it must not show.
    @Volatile private var isTimedOut = false

    private val shownTags = ConcurrentHashMap.newKeySet<String>()

    private val isReady: Boolean by lazy {
        attempt("setup") { bridge.prepare(WINDOWS_APP_ID) { launch -> onClick(launch.ifEmpty { null }) } }
    }

    override fun send(notification: Notification): Boolean {
        if (isTimedOut || !isReady) return false
        val tag = notification.tag.orEmpty()
        val isUpdate = notification.onlyAlertOnce && tag in shownTags
        val xml = toastXml(if (isUpdate) notification.copy(isSilent = true) else notification)
        val isShown =
            xml != null &&
                attempt("send") {
                    val toast = Toast(WINDOWS_APP_ID, xml, tag, notification.category.name, suppressPopup = isUpdate)
                    bridge.show(toast) { !isTimedOut }
                }
        if (isShown && tag.isNotEmpty()) shownTags.add(tag)
        return isShown
    }

    private fun attempt(step: String, block: () -> Boolean): Boolean = runCatching {
        thread.submit(Callable(block)).get(callTimeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)
    }
        .onFailure {
            if (it is TimeoutException) isTimedOut = true
            if (it is InterruptedException) Thread.currentThread().interrupt()
            Logger.w(it) { "Windows toast $step failed" }
        }
        .getOrDefault(false)
}

internal data class Toast(
    val appId: String,
    val xml: String,
    val tag: String,
    val group: String,
    /** Goes to the notification center without popping up. */
    val suppressPopup: Boolean,
)

/** The calls [WindowsToastNotificationSender] makes into Windows. */
internal interface WindowsToastBridge {
    /**
     * Gets the calling thread ready to show toasts; false when Windows would not show this app's. From then on a
     * clicked toast calls [onClick] with its `launch` attribute, empty when it has none, on a thread Windows owns.
     */
    fun prepare(appId: String, onClick: (launch: String) -> Unit): Boolean

    /**
     * Shows [toast], replacing the showing one with the same non-empty tag and group. Asks [isStillWanted] as late as
     * it can, and returns false without showing when it says no.
     */
    fun show(toast: Toast, isStillWanted: () -> Boolean): Boolean
}

/**
 * The only place mesh text enters a toast. Null when neither title nor message has anything to show. The `launch`
 * attribute is the [Notification.deepLink], which Windows hands back when the toast is clicked, left out when it holds
 * a character outside [LAUNCH_SAFE].
 */
internal fun toastXml(notification: Notification): String? {
    val texts =
        listOf(
            toastText(notification.title, MAX_TITLE_CODE_POINTS),
            toastText(notification.message, MAX_MESSAGE_CODE_POINTS),
        )
            .filter { it.isNotEmpty() }
    if (texts.isEmpty()) return null
    val lines = texts.joinToString("") { "<text>$it</text>" }
    val audio = if (notification.isSilent) """<audio silent="true"/>""" else ""
    val launch =
        notification.deepLink
            ?.takeIf(LAUNCH_SAFE::matches)
            ?.let { """ launch="${it.replace("&", "&amp;")}"""" }
            .orEmpty()
    return """<toast$launch><visual><binding template="ToastGeneric">$lines</binding></visual>$audio</toast>"""
}

/** Cuts to [maxCodePoints], drops what XML 1.0 cannot hold, which would make Windows reject the toast, and escapes. */
private fun toastText(text: String, maxCodePoints: Int): String {
    val kept = text.codePoints().filter(::isXmlCharacter).limit(maxCodePoints.toLong()).toArray()
    return String(kept, 0, kept.size)
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}

@Suppress("MagicNumber") // The Char production of XML 1.0.
private fun isXmlCharacter(codePoint: Int): Boolean =
    when (codePoint) {
        0x9,
        0xA,
        0xD,
        in 0x20..0xD7FF,
        in 0xE000..0xFFFD,
        in 0x10000..0x10FFFF,
        -> true

        else -> false
    }
