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
package org.meshtastic.feature.map.maplibre

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.awt.ComposeWindow
import org.jetbrains.skiko.GraphicsApi

/**
 * Checks maps in [content] against [window]'s renderer each time one composes. Catches a fallback at window start, not
 * one Skiko makes while a map is already drawing; that case still reaches the map's failure overlay.
 */
@Composable
fun ProvideMapRendererCheck(window: ComposeWindow, content: @Composable () -> Unit) {
    val mismatch =
        remember(window) {
            val osName = System.getProperty("os.name").orEmpty()
            val check: () -> String? = { rendererMismatch(osName, window.renderApi) }
            check
        }
    CompositionLocalProvider(LocalMapRendererMismatch provides mismatch, content = content)
}

internal fun rendererMismatch(osName: String, actual: GraphicsApi): String? {
    val (os, expected) = mapHostRenderer(osName) ?: return null
    return if (actual == expected) null else "Skiko renderApi=$actual; the map host on $os needs $expected"
}

/** The renderer maplibre-compose's AWT host requires, with the OS matched the way its `HostOperatingSystem` does. */
private fun mapHostRenderer(osName: String): Pair<String, GraphicsApi>? {
    val os = osName.lowercase()
    return when {
        "linux" in os -> "Linux" to GraphicsApi.OPENGL
        "mac" in os -> "macOS" to GraphicsApi.METAL
        "windows" in os -> "Windows" to GraphicsApi.DIRECT3D
        else -> null
    }
}
