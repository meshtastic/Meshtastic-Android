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
package org.meshtastic.core.ui.util

import androidx.compose.runtime.compositionLocalOf

/**
 * False while the font that draws emoji is still loading, which happens only on the web. Text drawn before then shows
 * boxes, so an image of text that is kept has to be drawn again when this turns true.
 */
@Suppress("CompositionLocalAllowlist") // a platform fact read deep in shared UI, instead of a flag on every screen
val LocalEmojiFontReady = compositionLocalOf { true }
