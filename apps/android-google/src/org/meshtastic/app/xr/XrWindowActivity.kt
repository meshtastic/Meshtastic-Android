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
package org.meshtastic.app.xr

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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.rememberNavBackStack
import org.meshtastic.app.MainActivity
import org.meshtastic.app.MeshUtilApplication
import org.meshtastic.app.di.AndroidAppGraph
import org.meshtastic.appshell.PanelNavDisplay
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.navigation.DeepLinkRouter
import org.meshtastic.core.navigation.MeshtasticNavSavedStateConfig
import org.meshtastic.core.ui.component.AlertHost
import org.meshtastic.core.ui.component.SharedDialogs
import org.meshtastic.core.ui.di.MeshtasticDiRoot
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.core.ui.theme.MODE_DYNAMIC
import org.meshtastic.core.ui.viewmodel.UIViewModel

/**
 * A Home Space window on one screen, opened by "open in a window" on Android XR. It runs in a task of its own, so the
 * system shows it beside the main window, and its deep link rebuilds the screen when the window comes back.
 */
class XrWindowActivity : AppCompatActivity() {

    override val defaultViewModelProviderFactory: ViewModelProvider.Factory
        get() = graph.metroViewModelFactory

    private val graph: AndroidAppGraph
        get() = checkNotNull((application as MeshUtilApplication).graph) { "The app graph is not created" }

    private val model: UIViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val keys = intent?.dataString?.let { DeepLinkRouter.route(CommonUri.parse(it)) }.orEmpty()
        if (keys.isEmpty()) {
            finish()
            return
        }
        WindowCompat.enableEdgeToEdge(window)
        setContent {
            val theme by model.theme.collectAsStateWithLifecycle()
            val dark =
                when (theme) {
                    AppCompatDelegate.MODE_NIGHT_YES -> true
                    AppCompatDelegate.MODE_NIGHT_NO -> false
                    else -> isSystemInDarkTheme()
                }
            val backStack = rememberNavBackStack(MeshtasticNavSavedStateConfig, *keys.toTypedArray())
            MeshtasticDiRoot(graph.metroViewModelFactory) {
                AppTheme(dynamicColor = theme == MODE_DYNAMIC, darkTheme = dark) {
                    Box(Modifier.fillMaxSize().recalculateWindowInsets().safeDrawingPadding()) {
                        MapCompositionLocals {
                            PanelNavDisplay(
                                backStack = backStack,
                                onBack = ::finish,
                                uiViewModel = model,
                                onHandleDeepLink = ::handleDeepLink,
                            )
                        }
                        SharedDialogs(uiViewModel = model)
                        AlertHost(alertManager = model.alertManager)
                    }
                }
            }
        }
    }

    // A screen link goes to the main window, which comes forward and opens it; imports stay in this window.
    private fun handleDeepLink(uri: CommonUri, onInvalid: () -> Unit) {
        if (DeepLinkRouter.route(uri) == null) {
            model.handleDeepLink(uri, onInvalid)
            return
        }
        val main =
            Intent(Intent.ACTION_VIEW, uri.toString().toUri(), this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        startActivity(main)
    }
}
