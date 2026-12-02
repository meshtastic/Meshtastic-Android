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
package org.meshtastic.feature.docs.navigation

import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.navigation3.ListDetailSceneStrategy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import dev.zacsweers.metrox.viewmodel.assistedMetroViewModel
import dev.zacsweers.metrox.viewmodel.metroViewModel
import org.meshtastic.core.common.util.currentLocaleCode
import org.meshtastic.core.navigation.SettingsRoute
import org.meshtastic.core.navigation.popUnlessRoot
import org.meshtastic.feature.docs.model.ModelReadiness
import org.meshtastic.feature.docs.ui.DocsBrowserScreen
import org.meshtastic.feature.docs.ui.DocsPageRouteScreen
import org.meshtastic.feature.docs.viewmodel.ChirpyViewModel
import org.meshtastic.feature.docs.viewmodel.DocsBrowserViewModel
import org.meshtastic.feature.docs.viewmodel.DocsPageViewModel

/** Registers docs navigation entries into the Settings navigation graph. */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
fun EntryProviderScope<NavKey>.docsEntries(backStack: NavBackStack<NavKey>) {
    entry<SettingsRoute.HelpDocs>(metadata = { ListDetailSceneStrategy.listPane() }) {
        val hasDetailSelected = remember(backStack) { backStack.any { it is SettingsRoute.HelpDocPage } }
        val chirpy = rememberChirpyState(backStack = backStack, currentPageId = null, showFab = !hasDetailSelected)
        DocsHelpScreen(backStack = backStack, chirpy = chirpy)
    }

    entry<SettingsRoute.HelpDocPage>(metadata = { ListDetailSceneStrategy.detailPane() }) { route ->
        val chirpy = rememberChirpyState(backStack = backStack, currentPageId = route.pageId, showFab = true)
        DocsPageScreen(
            pageId = route.pageId,
            backStack = backStack,
            chirpy = chirpy,
            viewModel =
            assistedMetroViewModel<DocsPageViewModel, DocsPageViewModel.Factory> { create(route.pageId) },
        )
    }
}

// ── Shared Chirpy state holder ──────────────────────────────────────────────────

/** All Chirpy UI state needed by screen composables. */
class ChirpyUiState(
    val isSupported: Boolean,
    val modelReadiness: ModelReadiness,
    val showFab: Boolean,
    val showSheet: Boolean,
    val sessionState: org.meshtastic.feature.docs.model.AIDocAssistantSessionState,
    val onToggle: () -> Unit,
    val onDismiss: () -> Unit,
    val onDraftChange: (String) -> Unit,
    val onSubmit: () -> Unit,
    val onNavigateToPage: (String) -> Unit,
)

@Composable
private fun rememberChirpyState(
    backStack: NavBackStack<NavKey>,
    currentPageId: String?,
    showFab: Boolean,
    viewModel: ChirpyViewModel = metroViewModel(),
): ChirpyUiState {
    val modelReadiness by viewModel.modelReadiness.collectAsStateWithLifecycle()
    val isSupported by viewModel.isSupported.collectAsStateWithLifecycle()

    // Auto-introduce Chirpy when the sheet first opens on a ready model. Only the trigger is scoped to this pane; the
    // request itself runs on the holder's scope, so an answer in flight survives the pane being disposed.
    LaunchedEffect(viewModel.showSheet, modelReadiness) {
        if (viewModel.showSheet && modelReadiness is ModelReadiness.Available) {
            viewModel.introduce()
        }
    }

    return ChirpyUiState(
        isSupported = isSupported,
        modelReadiness = modelReadiness,
        showFab = showFab,
        showSheet = viewModel.showSheet,
        sessionState = viewModel.sessionState,
        onToggle = viewModel::toggleSheet,
        onDismiss = viewModel::dismissSheet,
        onDraftChange = viewModel::onDraftChange,
        onSubmit = { viewModel.submit(currentPageId) },
        onNavigateToPage = { pageId ->
            viewModel.dismissSheet()
            backStack.add(SettingsRoute.HelpDocPage(pageId))
        },
    )
}

// ── Screen composables ──────────────────────────────────────────────────────────

@Composable
private fun DocsHelpScreen(
    backStack: NavBackStack<NavKey>,
    chirpy: ChirpyUiState,
    viewModel: DocsBrowserViewModel = metroViewModel(),
) {
    val pages by viewModel.pages.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()

    val backHandlerState = rememberNavigationEventState(NavigationEventInfo.None)
    // Outranks NavDisplay's own handler and stays alive during the exit crossfade; gate and guard it so
    // a rapid second back press cannot pop the tab root and hand NavDisplay an empty backstack.
    NavigationBackHandler(
        state = backHandlerState,
        isBackEnabled = backStack.size > 1,
        onBackCompleted = { backStack.popUnlessRoot() },
    )

    DocsBrowserScreen(
        pages = pages,
        isLoading = isLoading,
        searchQuery = searchQuery,
        onSearchQueryChange = viewModel::onSearchQueryChange,
        onSelectPage = { pageId -> backStack.add(SettingsRoute.HelpDocPage(pageId)) },
        onBack = { backStack.popUnlessRoot() },
        isAiSupported = chirpy.isSupported,
        modelReadiness = chirpy.modelReadiness,
        showFab = chirpy.showFab,
        showChirpy = chirpy.showSheet,
        chirpyState = chirpy.sessionState,
        onChirpyToggle = chirpy.onToggle,
        onChirpyDismiss = chirpy.onDismiss,
        onChirpyDraftChange = chirpy.onDraftChange,
        onChirpySubmit = chirpy.onSubmit,
        onChirpyNavigateToPage = chirpy.onNavigateToPage,
    )
}

@Composable
private fun DocsPageScreen(
    pageId: String,
    backStack: NavBackStack<NavKey>,
    chirpy: ChirpyUiState,
    viewModel: DocsPageViewModel,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val locale = currentLocaleCode()

    LaunchedEffect(locale) { viewModel.load(locale) }

    val backHandlerState = rememberNavigationEventState(NavigationEventInfo.None)
    // Outranks NavDisplay's own handler and stays alive during the exit crossfade; gate and guard it so
    // a rapid second back press cannot pop the tab root and hand NavDisplay an empty backstack.
    NavigationBackHandler(
        state = backHandlerState,
        isBackEnabled = backStack.size > 1,
        onBackCompleted = { backStack.popUnlessRoot() },
    )

    DocsPageRouteScreen(
        pageId = pageId,
        content = state.content,
        isLoading = state.isLoading,
        translationSource = state.translationSource,
        isNonEnglish = locale != "en",
        isAiSupported = chirpy.isSupported,
        modelReadiness = chirpy.modelReadiness,
        showChirpy = chirpy.showSheet,
        chirpyState = chirpy.sessionState,
        onChirpyToggle = chirpy.onToggle,
        onChirpyDismiss = chirpy.onDismiss,
        onChirpyDraftChange = chirpy.onDraftChange,
        onChirpySubmit = chirpy.onSubmit,
        onChirpyNavigateToPage = chirpy.onNavigateToPage,
        onBack = { backStack.popUnlessRoot() },
        onNavigateToPage = { targetPageId -> backStack.add(SettingsRoute.HelpDocPage(targetPageId)) },
    )
}
