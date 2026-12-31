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
package org.meshtastic.app

import android.app.PendingIntent
import android.app.TaskStackBuilder
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import android.nfc.NfcAdapter
import androidx.core.net.toUri
import org.meshtastic.core.common.util.PendingIntents
import org.meshtastic.core.navigation.shareMessageDeepLink

/** The parts of a launch [Intent] that decide where it goes, as plain values. */
internal data class LaunchIntentSpec(
    val action: String?,
    val data: String? = null,
    val streamUri: String? = null,
    val text: String? = null,
    val ndefFirstRecordUri: String? = null,
)

internal sealed interface LaunchAction {
    data object None : LaunchAction

    data class ImportMapFile(val uri: String) : LaunchAction

    data class OpenMeshtasticUri(val uri: String) : LaunchAction

    data class ComposeMessage(val text: String) : LaunchAction

    data object UsbAttached : LaunchAction

    data class Unexpected(val action: String?) : LaunchAction
}

/** A recreated activity gets its launch intent back; acting on it again would re-import or re-open it. */
internal fun routeLaunchIntent(spec: LaunchIntentSpec, recreated: Boolean = false): LaunchAction = when {
    recreated -> LaunchAction.None

    else ->
        when (spec.action) {
            Intent.ACTION_VIEW -> routeViewData(spec.data)

            // Android matched the intent filter on the first record only, so a later record is never routed.
            NfcAdapter.ACTION_NDEF_DISCOVERED ->
                (spec.data ?: spec.ndefFirstRecordUri)?.let { LaunchAction.OpenMeshtasticUri(it) }
                    ?: LaunchAction.None

            UsbManager.ACTION_USB_DEVICE_ATTACHED -> LaunchAction.UsbAttached

            Intent.ACTION_MAIN -> LaunchAction.None

            Intent.ACTION_SEND -> routeSend(spec)

            else -> LaunchAction.Unexpected(spec.action)
        }
}

private fun routeViewData(data: String?): LaunchAction {
    val scheme = data?.substringBefore(':', missingDelimiterValue = "")
    return when {
        data == null -> LaunchAction.None
        scheme == "content" || scheme == "file" -> LaunchAction.ImportMapFile(data)
        else -> LaunchAction.OpenMeshtasticUri(data)
    }
}

private fun routeSend(spec: LaunchIntentSpec): LaunchAction = when {
    spec.streamUri != null -> LaunchAction.ImportMapFile(spec.streamUri)

    spec.text != null ->
        sharedChannelUrl(spec.text)?.let { LaunchAction.OpenMeshtasticUri(it.toString()) }
            ?: LaunchAction.ComposeMessage(spec.text)

    else -> LaunchAction.None
}

/**
 * The web page an outgoing intent would open in a browser, or null when it opens something else. A TV must not launch a
 * browser, so [MainActivity] shows the page as a QR code there instead.
 */
internal fun browserUrl(action: String?, data: String?, targetsApp: Boolean): String? = data?.takeIf {
    val scheme = it.substringBefore(':', missingDelimiterValue = "").lowercase()
    action == Intent.ACTION_VIEW && !targetsApp && (scheme == "http" || scheme == "https")
}

/** What the share callback [Intent] carries; [createShareIntent] turns it into a real [PendingIntent]. */
internal data class ShareCallbackSpec(val action: String, val data: String, val flags: Int)

internal fun shareCallbackSpec(message: String) = ShareCallbackSpec(
    action = Intent.ACTION_VIEW,
    data = shareMessageDeepLink(message).toString(),
    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP,
)

internal fun Context.createShareIntent(message: String): PendingIntent {
    val spec = shareCallbackSpec(message)
    val startActivityIntent =
        Intent(spec.action, spec.data.toUri(), this, MainActivity::class.java).apply { flags = spec.flags }

    return TaskStackBuilder.create(this).run {
        addNextIntentWithParentStack(startActivityIntent)
        PendingIntents.taskStack(this, 0)
    }
}
