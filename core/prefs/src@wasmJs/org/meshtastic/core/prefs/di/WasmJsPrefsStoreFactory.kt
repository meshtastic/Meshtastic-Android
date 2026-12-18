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
package org.meshtastic.core.prefs.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import org.meshtastic.core.prefs.store.LocalStoragePrefsStore
import org.meshtastic.core.prefs.store.PrefsStore

/**
 * Browser [PrefsStoreFactory]: one `localStorage` namespace per domain, named by [PrefsNames.web]. Nothing to migrate
 * from, and `localStorage` is synchronous, so there is no scope or dispatcher.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class WasmJsPrefsStoreFactory : PrefsStoreFactory {
    override fun create(names: PrefsNames): PrefsStore = LocalStoragePrefsStore(names.web)
}
