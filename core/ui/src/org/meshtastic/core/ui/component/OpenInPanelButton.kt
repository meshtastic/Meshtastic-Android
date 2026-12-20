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

import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.navigation.PanelOpener
import org.meshtastic.core.navigation.PanelTarget
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_panel_open
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.OpenInFull

/** Opens [target] through this opener, or null while it cannot open one, so the caller hides its action. */
@Composable
fun PanelOpener?.openAction(target: PanelTarget): (() -> Unit)? {
    val opener = this ?: return null
    return if (opener.canOpen.value) ({ opener.open(target) }) else null
}

/** The top bar's "open in a panel" action; draws nothing when [onOpen] is null. */
@Composable
fun OpenInPanelButton(onOpen: (() -> Unit)?, modifier: Modifier = Modifier) {
    if (onOpen == null) return
    IconButton(onClick = onOpen, modifier = modifier) {
        Icon(MeshtasticIcons.OpenInFull, contentDescription = stringResource(Res.string.xr_panel_open))
    }
}
