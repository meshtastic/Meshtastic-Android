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
package org.meshtastic.core.testing.message

import org.meshtastic.core.repository.MessageFilter

/** [MessageFilter] that filters exactly the messages in [filtered], and counts [rebuildPatterns] calls. */
class FakeMessageFilter : MessageFilter {
    val filtered = mutableSetOf<String>()
    var rebuildCount = 0
        private set

    override fun shouldFilter(message: String, isFilteringDisabled: Boolean): Boolean =
        !isFilteringDisabled && message in filtered

    override fun rebuildPatterns() {
        rebuildCount++
    }
}
