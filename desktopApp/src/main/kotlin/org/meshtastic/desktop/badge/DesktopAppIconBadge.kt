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
package org.meshtastic.desktop.badge

import co.touchlab.kermit.Logger
import org.meshtastic.core.common.util.safeCatchingAll
import org.meshtastic.core.repository.AppIconBadge
import java.awt.Taskbar

/**
 * The count on the app's dock or taskbar icon through [Taskbar]. Platforms whose taskbar has no numeric badge (Windows,
 * most Linux desktops) show nothing.
 */
class DesktopAppIconBadge : AppIconBadge {
    // A broken native taskbar peer reports through Error, not Exception.
    private val taskbar: Taskbar? = safeCatchingAll {
        if (Taskbar.isTaskbarSupported()) {
            Taskbar.getTaskbar().takeIf { it.isSupported(Taskbar.Feature.ICON_BADGE_NUMBER) }
        } else {
            null
        }
    }
        .getOrNull()

    override fun show(count: Int) {
        val target = taskbar ?: return
        safeCatchingAll { target.setIconBadge(if (count > 0) count.toString() else null) }
            .onFailure { Logger.w(it) { "Could not set the dock badge" } }
    }
}
