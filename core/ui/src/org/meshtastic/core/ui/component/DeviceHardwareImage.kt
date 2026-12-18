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
package org.meshtastic.core.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import org.jetbrains.compose.resources.painterResource
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.heroImageUrl
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.img_hw_unknown

/**
 * The flasher's illustration of [deviceHardware], falling back to the generic board while it loads, when it fails, or
 * when the hardware has none. Pass a [contentDescription] only where the radio is not already named beside the picture.
 */
@Composable
fun DeviceHardwareImage(
    deviceHardware: DeviceHardware,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
    contentDescription: String? = null,
) {
    val fallbackPainter = painterResource(Res.drawable.img_hw_unknown)
    AsyncImage(
        model =
        ImageRequest.Builder(LocalPlatformContext.current)
            .data(deviceHardware.heroImageUrl)
            .crossfade(true)
            .build(),
        contentScale = contentScale,
        contentDescription = contentDescription,
        placeholder = fallbackPainter,
        error = fallbackPainter,
        fallback = fallbackPainter,
        modifier = modifier,
    )
}
