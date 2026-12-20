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
package org.meshtastic.feature.xr

import androidx.compose.runtime.Immutable
import org.meshtastic.core.navigation.NotificationDeepLinks

/** A screen that opens beside the main panel in Full Space, or in a window of its own in Home Space. */
@Immutable
sealed interface PanelTarget {
    /** The path under the app's deep link base that opens this screen, and restores its window. */
    val deepLinkPath: String

    /** The 2D mesh map. */
    data object Map : PanelTarget {
        override val deepLinkPath: String = "map"
    }

    /** One conversation. */
    data class Chat(val contactKey: String) : PanelTarget {
        override val deepLinkPath: String = NotificationDeepLinks.conversation(contactKey)
    }

    /** One node's detail. */
    data class Node(val nodeNum: Int) : PanelTarget {
        override val deepLinkPath: String = NotificationDeepLinks.nodeDetail(nodeNum)
    }
}
