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
package org.meshtastic.appshell

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import dev.zacsweers.metrox.viewmodel.metroViewModel
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.ui.component.MeshtasticNavDisplay
import org.meshtastic.core.ui.viewmodel.UIViewModel
import org.meshtastic.feature.settings.navigation.rememberSettingsRadioConfigViewModelProvider

/**
 * Every destination over one [backStack] of its own, for a screen shown outside the main window: an XR panel or a Home
 * Space window. [onBack] runs on back from its first screen; [onHandleDeepLink] takes the links its screens open.
 */
@Composable
fun PanelNavDisplay(
    backStack: NavBackStack<NavKey>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    uiViewModel: UIViewModel = metroViewModel(),
    onHandleDeepLink: (CommonUri, onInvalid: () -> Unit) -> Unit = uiViewModel::handleDeepLink,
) {
    val radioConfig = rememberSettingsRadioConfigViewModelProvider(backStack)
    val entries: EntryProviderScope<NavKey>.() -> Unit = {
        sharedNavGraph(backStack, uiViewModel, { backStack.add(it) }, radioConfig, onHandleDeepLink = onHandleDeepLink)
    }
    MeshtasticNavDisplay(
        backStack = backStack,
        entryProvider = entryProvider(builder = entries),
        modifier = modifier.fillMaxSize(),
        onBack = { if (backStack.size > 1) backStack.removeLastOrNull() else onBack() },
    )
}
