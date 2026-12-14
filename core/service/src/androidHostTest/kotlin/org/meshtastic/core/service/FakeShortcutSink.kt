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

/** The platform's dynamic shortcuts; like the platform's builder, it rejects a shortcut with a blank label. */
internal class FakeShortcutSink(var max: Int = DEFAULT_MAX) : ShortcutSink {
    private val published = linkedMapOf<String, ShortcutSpec>()
    val shortcuts: Map<String, ShortcutSpec>
        get() = published

    val removed = mutableListOf<String>()

    /** A shortcut left over from an earlier session. */
    fun seed(id: String, label: String) {
        published[id] = ShortcutSpec(id, label, rank = null, person = PersonSpec(label, id))
    }

    override fun maxShortcuts(): Int = max

    override fun dynamicIds(): List<String> = published.keys.toList()

    override fun remove(ids: List<String>) {
        removed += ids
        published.keys.removeAll(ids.toSet())
    }

    override fun push(spec: ShortcutSpec) {
        require(spec.label.isNotBlank()) { "Shortcut must have a non-empty label" }
        published[spec.id] = spec
    }

    private companion object {
        const val DEFAULT_MAX = 10
    }
}
