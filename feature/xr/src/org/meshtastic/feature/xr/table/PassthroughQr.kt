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
    private val channelPrefixes = listOf("https://meshtastic.org/e/", "https://www.meshtastic.org/e/")
    private val connectPrefixes = listOf("meshtastic://meshtastic/connections?", "https://meshtastic.org/connections?")

    /** The offer for one code's [data], or null for anything that is not a Meshtastic channel or connect link. */
    fun offerFor(data: String): QrOffer? {
        val text = data.trim()
        return when {
            channelPrefixes.any { text.startsWith(it, ignoreCase = true) } &&
                text.substringAfter('#', "").isNotEmpty() -> QrOffer.Join(text)

            connectPrefixes.any { text.startsWith(it, ignoreCase = true) } &&
                text.substringAfter('?').split('&').any { it.startsWith("address=") && it.length > ADDRESS_KEY } ->
                QrOffer.Connect(text)

            else -> null
        }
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

    private const val ADDRESS_KEY = "address=".length
}
