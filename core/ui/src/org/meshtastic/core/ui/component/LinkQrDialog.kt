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

import androidx.compose.foundation.Image
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.close
import org.meshtastic.core.resources.open_link_on_phone
import org.meshtastic.core.resources.qr_code
import org.meshtastic.core.ui.util.fitsQrCode
import org.meshtastic.core.ui.util.rememberQrCodePainter

/** Fits a 540 dp tall TV screen with the title, address and button. */
private val QR_SIZE = 220.dp

/** Offers [url] as a QR code to open on a phone, for a device with no browser. */
@Composable
fun LinkQrDialog(url: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val showsQr = remember(url) { fitsQrCode(url) }
    val renderSizePx = with(LocalDensity.current) { QR_SIZE.roundToPx() }
    MeshtasticDialog(
        modifier = modifier,
        titleRes = Res.string.open_link_on_phone,
        dismissTextRes = Res.string.close,
        onDismiss = onDismiss,
        text = {
            Column(
                // An address too long for a QR code can be taller than the screen; focus lets a TV remote scroll it.
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).focusable(enabled = !showsQr),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (showsQr) {
                    Image(
                        painter = rememberQrCodePainter(url, renderSizePx),
                        contentDescription = stringResource(Res.string.qr_code),
                        modifier = Modifier.size(QR_SIZE),
                    )
                }
                Text(text = url, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            }
        },
    )
}
