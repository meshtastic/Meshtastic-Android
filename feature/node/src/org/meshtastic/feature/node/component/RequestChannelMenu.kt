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
package org.meshtastic.feature.node.component

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.request_channel_option
import org.meshtastic.core.resources.request_on_channel
import org.meshtastic.core.ui.icon.Channel
import org.meshtastic.core.ui.icon.Counter0
import org.meshtastic.core.ui.icon.Counter1
import org.meshtastic.core.ui.icon.Counter2
import org.meshtastic.core.ui.icon.Counter3
import org.meshtastic.core.ui.icon.Counter4
import org.meshtastic.core.ui.icon.Counter5
import org.meshtastic.core.ui.icon.Counter6
import org.meshtastic.core.ui.icon.Counter7
import org.meshtastic.core.ui.icon.Counter8
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.feature.node.model.SecondaryChannel

/** Triggers [onSecondaryClick] on a right-click / secondary pointer press when [enabled]. */
internal fun Modifier.onSecondaryClick(enabled: Boolean, onSecondaryClick: () -> Unit): Modifier = if (!enabled) {
    this
} else {
    pointerInput(onSecondaryClick) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                    event.changes.forEach { it.consume() }
                    onSecondaryClick()
                }
            }
        }
    }
}

/** Anchored context menu listing enabled secondary channels for channel-encrypted node requests. */
@Composable
internal fun RequestChannelDropdownMenu(
    expanded: Boolean,
    secondaryChannels: List<SecondaryChannel>,
    onSelectChannel: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    if (secondaryChannels.isEmpty()) return
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        Text(
            text = stringResource(Res.string.request_on_channel),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
        DropdownMenuGroup(shapes = MenuDefaults.groupShapes()) {
            secondaryChannels.forEach { channel ->
                val itemDescription = stringResource(Res.string.request_channel_option, channel.index, channel.name)
                DropdownMenuItem(
                    modifier = Modifier.semantics { contentDescription = itemDescription },
                    leadingIcon = { Icon(imageVector = channelIndexIcon(channel.index), contentDescription = null) },
                    text = { Text(text = channel.name) },
                    onClick = {
                        onSelectChannel(channel.index)
                        onDismiss()
                    },
                )
            }
        }
    }
}

@Composable
@Suppress("MagicNumber")
private fun channelIndexIcon(index: Int): ImageVector = when (index) {
    0 -> MeshtasticIcons.Counter0
    1 -> MeshtasticIcons.Counter1
    2 -> MeshtasticIcons.Counter2
    3 -> MeshtasticIcons.Counter3
    4 -> MeshtasticIcons.Counter4
    5 -> MeshtasticIcons.Counter5
    6 -> MeshtasticIcons.Counter6
    7 -> MeshtasticIcons.Counter7
    8 -> MeshtasticIcons.Counter8
    else -> MeshtasticIcons.Channel
}
