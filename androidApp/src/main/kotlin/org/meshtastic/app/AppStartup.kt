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

/**
 * The graph, or null on a device whose bundled SQLite can't load. Then the app's entry points are disabled and nothing
 * is built or [publish]ed, because every database open goes through that library.
 */
internal fun <G : Any> startGraph(
    sqliteLoads: () -> Boolean,
    disableEntryPoints: () -> Unit,
    createGraph: () -> G,
    publish: (G) -> Unit,
): G? {
    if (!sqliteLoads()) {
        disableEntryPoints()
        return null
    }
    return createGraph().also(publish)
}
