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
package org.meshtastic.web.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import org.meshtastic.core.ui.viewmodel.UIViewModel
import org.meshtastic.feature.intro.AppIntroductionScreen
import org.meshtastic.feature.intro.IntroViewModel

/** Shows the onboarding flow until it has been completed once, then [content], as the Android activity does. */
@Suppress("ViewModelForwarding")
@Composable
fun WebIntroGate(uiViewModel: UIViewModel, content: @Composable () -> Unit) {
    val appIntroCompleted by uiViewModel.appIntroCompleted.collectAsStateWithLifecycle()
    if (appIntroCompleted) {
        content()
    } else {
        AppIntroductionScreen(onDone = uiViewModel::onAppIntroCompleted, viewModel = metroViewModel<IntroViewModel>())
    }
}
