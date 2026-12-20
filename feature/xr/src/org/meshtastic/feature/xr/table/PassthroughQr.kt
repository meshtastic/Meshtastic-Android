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
package org.meshtastic.feature.xr.table

import co.touchlab.kermit.Logger
import org.meshtastic.core.model.InterfaceId
import org.meshtastic.core.model.isLinkableAddress

/** What a QR code seen through passthrough offers: joining the channels in a channel link, or connecting to a radio. */
sealed interface QrOffer {
    /** The link as read; the app's own deep-link handling validates it and asks before applying anything. */
    val link: String

    /** A `meshtastic.org/e/` channel link. */
    data class Join(override val link: String) : QrOffer

    /** A `connections` link with an address, as printed on a radio's label. */
    data class Connect(override val link: String) : QrOffer
}

/**
 * Turns the QR codes in view into at most one offer, holding back codes the user already took until they leave view.
 */
object PassthroughQr {
    // The first prefix of each list is the form the app's manifest filter matches; the others are read as it.
    private val channelPrefixes = listOf("https://meshtastic.org/e/", "https://www.meshtastic.org/e/")
    private val connectPrefixes =
        listOf(
            "meshtastic://meshtastic/connections?",
            "https://meshtastic.org/connections?",
            "https://www.meshtastic.org/connections?",
        )

    /**
     * The offer for one code's [data], its link rewritten to the scheme, host and path case the manifest matches, or
     * null for anything that is not a Meshtastic channel link or a connect link with an address the app can connect to.
     */
    fun offerFor(data: String): QrOffer? {
        val text = data.trim()
        val channel = canonical(text, channelPrefixes)?.takeIf { it.substringAfter('#', "").isNotEmpty() }
        val connect = canonical(text, connectPrefixes)?.takeIf(::connectable)
        return when {
            channel != null -> QrOffer.Join(channel)
            connect != null -> QrOffer.Connect(connect)
            else -> null
        }
    }

    private fun canonical(text: String, prefixes: List<String>): String? = prefixes
        .firstOrNull { text.startsWith(it, ignoreCase = true) }
        ?.let { prefixes.first() + text.substring(it.length) }

    /** Whether [link]'s `address` is one the app connects to: [isLinkableAddress], and never the disconnect address. */
    private fun connectable(link: String): Boolean {
        val address =
            link
                .substringBefore('#')
                .substringAfter('?')
                .split('&')
                .firstOrNull { it.startsWith(ADDRESS) }
                ?.removePrefix(ADDRESS)
                ?.let(::decoded)
        val kind = address?.firstOrNull()?.let(InterfaceId::forIdChar)
        return kind != null && kind != InterfaceId.NOP && isLinkableAddress(address, virtualAllowed = false)
    }

    private fun decoded(value: String): String? {
        val out = StringBuilder()
        var i = 0
        while (i < value.length) {
            if (value[i] != '%') {
                out.append(value[i++])
                continue
            }
            val code = value.takeIf { i + HEX_ESCAPE <= it.length }?.substring(i + 1, i + HEX_ESCAPE)?.toIntOrNull(HEX)
            if (code == null) {
                Logger.d { "Scanned link has a malformed percent escape" }
                return null
            }
            out.append(code.toChar())
            i += HEX_ESCAPE
        }
        return out.toString()
    }

    /**
     * The offer to show for the codes in view, [seen] most recent first, and the taken links still in view. A code the
     * user [taken] stays quiet while it is in view, and offers again once it has left and come back.
     */
    fun next(seen: List<String>, taken: Set<String>): Pair<QrOffer?, Set<String>> {
        val offers = seen.mapNotNull(::offerFor)
        val stillTaken = taken.filterTo(LinkedHashSet()) { link -> offers.any { it.link == link } }
        return offers.firstOrNull { it.link !in stillTaken } to stillTaken
    }

    private const val ADDRESS = "address="
    private const val HEX = 16
    private const val HEX_ESCAPE = 3
}
