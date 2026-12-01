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
package org.meshtastic.core.ui.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import org.meshtastic.core.common.util.LocaleUnitsProvider
import org.meshtastic.core.repository.FileService
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.RadioConfigRepository

/** Graph entry points for composables in :core:ui commonMain that have no ViewModel to hold their dependencies. */
@ContributesTo(AppScope::class)
interface CoreUiCommonAccessors {
    val fileService: FileService
    val localeUnitsProvider: LocaleUnitsProvider
    val nodeRepository: NodeRepository
    val radioConfigRepository: RadioConfigRepository
}
