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

package org.meshtastic.core.ui.im4

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.im4_image
import org.meshtastic.core.resources.im4_image_with_text
import org.meshtastic.core.resources.im4_invalid
import org.meshtastic.core.resources.im4_unsupported
import org.meshtastic.core.ui.theme.LocalMonospaceFontFamily
import org.meshtastic.kim4.Im4Document
import org.meshtastic.kim4.Im4FontFamily
import org.meshtastic.kim4.Im4Result

/**
 * An im4 image at the width the parent offers, keeping its shape; bound the height with [modifier] to shrink it. A
 * document without a background stays transparent. What can't be decoded shows a line of text instead.
 */
@Composable
fun Im4Image(result: Im4Result, modifier: Modifier = Modifier) {
    when (result) {
        is Im4Result.Decoded -> Im4Canvas(result.document, modifier)
        is Im4Result.Invalid -> Im4Fallback(stringResource(Res.string.im4_invalid), modifier)
        is Im4Result.Unsupported -> Im4Fallback(stringResource(Res.string.im4_unsupported), modifier)
    }
}

/** An im4 document already in hand, drawn as [Im4Image] draws a decoded one. */
@Composable
fun Im4Image(document: Im4Document, modifier: Modifier = Modifier) {
    Im4Canvas(document, modifier)
}

@Composable
private fun Im4Fallback(message: String, modifier: Modifier = Modifier) {
    Text(
        text = message,
        modifier = modifier,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun Im4Canvas(document: Im4Document, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val sans = MaterialTheme.typography.bodyMedium.fontFamily ?: FontFamily.SansSerif
    val monospace = LocalMonospaceFontFamily.current
    val description =
        if (document.texts.isEmpty()) {
            stringResource(Res.string.im4_image)
        } else {
            stringResource(Res.string.im4_image_with_text, document.texts.joinToString(" "))
        }
    Spacer(
        modifier
            .aspectRatio(document.width.toFloat() / document.height)
            .semantics {
                contentDescription = description
                role = Role.Image
            }
            .drawWithCache {
                val draws =
                    im4Draws(document, scale = size.width / document.width, measurer = measurer) { family ->
                        when (family) {
                            Im4FontFamily.Sans -> sans
                            Im4FontFamily.Serif -> FontFamily.Serif
                            Im4FontFamily.Monospace -> monospace
                        }
                    }
                onDrawBehind { clipRect { draws.forEach { it() } } }
            },
    )
}
