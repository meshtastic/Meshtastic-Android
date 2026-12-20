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
package org.meshtastic.core.ui.viewmodel

import androidx.lifecycle.ViewModel
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import org.meshtastic.core.navigation.NoPanelOpener
import org.meshtastic.core.navigation.PanelOpener

/** The phone default: no panels. Android XR and desktop replace it with `replaces = [DefaultPanelOpener::class]`. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class DefaultPanelOpener : PanelOpener by NoPanelOpener()

/** Hands the host's [PanelOpener] to the navigation graph, since composables reach bindings through ViewModels. */
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
class PanelViewModel(val opener: PanelOpener) : ViewModel()
