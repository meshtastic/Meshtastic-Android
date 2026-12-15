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
package org.meshtastic.core.navigation

import org.meshtastic.core.common.util.CommonUri

/**
 * The deep link that opens the composer with [message] to share, which [DeepLinkRouter] routes to
 * [ContactsRoute.Share].
 */
fun shareMessageDeepLink(message: String): CommonUri =
    CommonUri.parse("$DEEP_LINK_BASE_URI/share").buildUpon().appendQueryParameter("message", message).build()
