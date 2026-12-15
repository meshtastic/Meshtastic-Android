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
package org.meshtastic.core.di

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainCoroutineDispatcher
import kotlinx.coroutines.SupervisorJob

/** Wrapper around `Dispatchers` to allow for easier testing when using dispatchers in injected classes. */
data class CoroutineDispatchers(
    val io: CoroutineDispatcher,
    val main: CoroutineDispatcher,
    val default: CoroutineDispatcher,
)

/**
 * The scope a ViewModel passes to its `ViewModel(viewModelScope)` constructor so `viewModelScope` runs on [main]. The
 * app's `Dispatchers.Main` resolves to `Main.immediate`, matching the default `viewModelScope`; a test dispatcher is
 * used as is.
 */
fun CoroutineDispatchers.toViewModelScope(): CoroutineScope =
    CoroutineScope(SupervisorJob() + ((main as? MainCoroutineDispatcher)?.immediate ?: main))
