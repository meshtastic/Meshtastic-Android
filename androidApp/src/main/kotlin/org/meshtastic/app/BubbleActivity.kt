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

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.recalculateWindowInsets
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.meshtastic.app.di.AndroidAppGraph
import org.meshtastic.core.navigation.DEEP_LINK_BASE_URI
import org.meshtastic.core.navigation.NotificationDeepLinks
import org.meshtastic.core.ui.di.MeshtasticDiRoot
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.core.ui.theme.MODE_DYNAMIC
import org.meshtastic.core.ui.viewmodel.UIViewModel
import org.meshtastic.feature.messaging.MessageScreen
import org.meshtastic.feature.messaging.MessageViewModel

/**
 * Hosts a single conversation inside a notification bubble.
 *
 * Bubbles require their activity to be resizeable, embeddable and document-launched, which the launcher activity cannot
 * be without changing how the whole app behaves in recents — so this is a separate, deliberately small host rendering
 * only [MessageScreen].
 *
 * Anything that navigates out of the conversation hands off to the full app rather than just closing: a bubble that
 * vanished when you asked for node details would look like a crash. Only back — which for a bubble means "collapse me"
 * — finishes on its own.
 */
class BubbleActivity : AppCompatActivity() {

    override val defaultViewModelProviderFactory: ViewModelProvider.Factory
        get() = graph.metroViewModelFactory

    private val graph: AndroidAppGraph
        get() = checkNotNull((application as MeshUtilApplication).graph) { "The app graph is not created" }

    private val model: UIViewModel by viewModels()
    private val messageViewModel: MessageViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val contactKey = intent?.data?.lastPathSegment
        if (contactKey.isNullOrEmpty()) {
            finish()
            return
        }
        messageViewModel.setContactKey(contactKey)

        WindowCompat.enableEdgeToEdge(window)

        setContent {
            val theme by model.theme.collectAsStateWithLifecycle()
            val dark =
                when (theme) {
                    AppCompatDelegate.MODE_NIGHT_YES -> true
                    AppCompatDelegate.MODE_NIGHT_NO -> false
                    else -> isSystemInDarkTheme()
                }
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            MeshtasticDiRoot(graph.metroViewModelFactory) {
                AppTheme(dynamicColor = theme == MODE_DYNAMIC, darkTheme = dark) {
                    // Edge to edge, only this padding keeps the composer clear of the keyboard and the navigation bar.
                    Box(Modifier.fillMaxSize().recalculateWindowInsets().safeDrawingPadding()) {
                        MessageScreen(
                            contactKey = contactKey,
                            message = "",
                            viewModel = messageViewModel,
                            navigateToNodeDetails = { nodeNum -> openInApp("nodes/$nodeNum") },
                            // Quick chat and message filters have no deep link of their own, so the full app opens on
                            // this conversation, the screen those menu items live on.
                            navigateToQuickChatOptions = { openInApp(NotificationDeepLinks.conversation(contactKey)) },
                            navigateToFilterSettings = { openInApp(NotificationDeepLinks.conversation(contactKey)) },
                            onNavigateBack = { finish() },
                        )
                    }
                }
            }
        }
    }

    /** Opens [path] in the full app and collapses this bubble behind it. */
    private fun openInApp(path: String) {
        startActivity(
            Intent(Intent.ACTION_VIEW, "$DEEP_LINK_BASE_URI/$path".toUri(), this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
        )
        finish()
    }
}
