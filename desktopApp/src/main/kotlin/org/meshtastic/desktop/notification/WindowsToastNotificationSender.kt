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

/** The app ID Windows files the app's toasts under, registered by `desktopApp/packaging/windows/os-condition.wxf`. */
internal const val WINDOWS_APP_ID = "org.meshtastic.MeshtasticDesktop"

// Windows rejects a toast whose XML is over 5 KB; these keep the worst case, all escaped characters, under it.
private const val MAX_TITLE_CODE_POINTS = 100
private const val MAX_MESSAGE_CODE_POINTS = 500

/** Shows Windows toasts. Returns false, leaving the notification to the tray icon, whenever one cannot be shown. */
class WindowsToastNotificationSender internal constructor(private val bridge: WindowsToastBridge) :
    NativeNotificationSender {
    constructor() : this(WinRtToastBridge())

    private val isReady: Boolean by lazy { attempt("setup") { bridge.prepare(WINDOWS_APP_ID) } }

    override fun send(notification: Notification): Boolean = isReady &&
        attempt("send") {
            bridge.show(
                appId = WINDOWS_APP_ID,
                xml = toastXml(notification),
                tag = notification.tag.orEmpty(),
                group = notification.category.name,
            )
        }

    // runCatching, because a failed native lookup or link can throw an Error rather than an Exception.
    private fun attempt(step: String, block: () -> Boolean): Boolean =
        runCatching(block).onFailure { Logger.w(it) { "Windows toast $step failed" } }.getOrDefault(false)
}

/** The calls [WindowsToastNotificationSender] makes into Windows. */
internal interface WindowsToastBridge {
    /** Gets the process ready to show toasts; false when Windows would not show this app's. */
    fun prepare(appId: String): Boolean

    /** Shows [xml]. A toast replaces the showing one with the same non-empty [tag] and [group]. */
    fun show(appId: String, xml: String, tag: String, group: String): Boolean
}

/** The only place mesh text enters a toast. */
internal fun toastXml(notification: Notification): String {
    val texts =
        listOf(
            toastText(notification.title, MAX_TITLE_CODE_POINTS),
            toastText(notification.message, MAX_MESSAGE_CODE_POINTS),
        )
            .filter { it.isNotEmpty() }
            .joinToString("") { "<text>$it</text>" }
    val audio = if (notification.isSilent) """<audio silent="true"/>""" else ""
    return """<toast><visual><binding template="ToastGeneric">$texts</binding></visual>$audio</toast>"""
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
