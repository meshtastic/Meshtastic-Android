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
package org.meshtastic.feature.settings.radio.channel.component

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.delete
import org.meshtastic.core.resources.move_down
import org.meshtastic.core.resources.move_up
import org.meshtastic.core.ui.component.ChannelItem
import org.meshtastic.core.ui.component.SecurityIcon
import org.meshtastic.core.ui.icon.Close
import org.meshtastic.core.ui.icon.KeyboardArrowDown
import org.meshtastic.core.ui.icon.KeyboardArrowUp
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.util.LocalTvMode
import org.meshtastic.core.ui.util.requestFocusAfterLayout
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config

/**
 * One channel in the editable list. On a TV the delete and reorder actions sit beside the card: D-pad search never
 * enters a clickable card's children, and dragging needs touch. [onMoveUp] and [onMoveDown] are null at the list ends.
 */
@Composable
internal fun ChannelCard(
    index: Int,
    title: String,
    enabled: Boolean,
    channelSettings: ChannelSettings,
    loraConfig: Config.LoRaConfig,
    onEditClick: () -> Unit,
    onDeleteClick: () -> Unit,
    sharesLocation: Boolean,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    focusAfterMove: MoveDirection? = null,
    onFocusMove: () -> Unit = {},
) {
    val statusIcons: @Composable RowScope.() -> Unit = {
        ChannelStatusIcons(channelSettings = channelSettings, loraConfig = loraConfig, sharesLocation = sharesLocation)
    }
    if (LocalTvMode.current) {
        val upFocus = remember { FocusRequester() }
        val downFocus = remember { FocusRequester() }
        val canMoveUp = onMoveUp != null
        val canMoveDown = onMoveDown != null
        val currentOnFocusMove by rememberUpdatedState(onFocusMove)
        // Rows are positional, so after a move the focused button belongs to the swapped-in channel; follow the moved
        // one instead, falling back to the other arrow when it has reached an end of the list.
        LaunchedEffect(focusAfterMove) {
            when (focusAfterMove) {
                MoveDirection.Up -> (if (canMoveUp) upFocus else downFocus).requestFocusAfterLayout()
                MoveDirection.Down -> (if (canMoveDown) downFocus else upFocus).requestFocusAfterLayout()
                null -> return@LaunchedEffect
            }
            currentOnFocusMove()
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            ChannelItem(
                index = index,
                title = title,
                enabled = enabled,
                modifier = Modifier.weight(1f),
                onClick = onEditClick,
                content = statusIcons,
            )
            ChannelActionButton(
                MeshtasticIcons.KeyboardArrowUp,
                stringResource(Res.string.move_up),
                onMoveUp,
                Modifier.focusRequester(upFocus),
            )
            ChannelActionButton(
                MeshtasticIcons.KeyboardArrowDown,
                stringResource(Res.string.move_down),
                onMoveDown,
                Modifier.focusRequester(downFocus),
            )
            ChannelActionButton(MeshtasticIcons.Close, stringResource(Res.string.delete), onDeleteClick)
        }
    } else {
        ChannelItem(index = index, title = title, enabled = enabled, onClick = onEditClick) {
            statusIcons()
            Spacer(modifier = Modifier.width(10.dp))
            ChannelActionButton(MeshtasticIcons.Close, stringResource(Res.string.delete), onDeleteClick)
        }
    }
}

@Composable
private fun ChannelActionButton(
    icon: ImageVector,
    description: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    IconButton(onClick = { onClick?.invoke() }, enabled = onClick != null, modifier = modifier) {
        Icon(imageVector = icon, contentDescription = description, modifier = Modifier.wrapContentSize())
    }
}

/** Which way a channel was just moved, so its card can take focus back on the matching arrow. */
internal enum class MoveDirection {
    Up,
    Down,
}

@Composable
private fun RowScope.ChannelStatusIcons(
    channelSettings: ChannelSettings,
    loraConfig: Config.LoRaConfig,
    sharesLocation: Boolean,
) {
    if (sharesLocation) {
        Icon(
            imageVector = vectorResource(ChannelIcons.LOCATION.icon),
            contentDescription = stringResource(ChannelIcons.LOCATION.descriptionResId),
            modifier = Modifier.wrapContentSize().padding(horizontal = 5.dp),
        )
    }
    if (channelSettings.uplink_enabled) {
        Icon(
            imageVector = vectorResource(ChannelIcons.UPLINK.icon),
            contentDescription = stringResource(ChannelIcons.UPLINK.descriptionResId),
            modifier = Modifier.wrapContentSize().padding(horizontal = 5.dp),
        )
    }
    if (channelSettings.downlink_enabled) {
        Icon(
            imageVector = vectorResource(ChannelIcons.DOWNLINK.icon),
            contentDescription = stringResource(ChannelIcons.DOWNLINK.descriptionResId),
            modifier = Modifier.wrapContentSize().padding(horizontal = 5.dp),
        )
    }
    SecurityIcon(channelSettings, loraConfig)
}
