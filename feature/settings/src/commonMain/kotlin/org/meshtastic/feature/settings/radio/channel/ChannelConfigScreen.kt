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
package org.meshtastic.feature.settings.radio.channel

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.model.Capabilities
import org.meshtastic.core.model.Channel
import org.meshtastic.core.model.util.withOnWirePrecision
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.add
import org.meshtastic.core.resources.cancel
import org.meshtastic.core.resources.channels
import org.meshtastic.core.resources.press_and_drag
import org.meshtastic.core.resources.send
import org.meshtastic.core.ui.component.MainAppBar
import org.meshtastic.core.ui.component.PreferenceFooter
import org.meshtastic.core.ui.component.dragContainer
import org.meshtastic.core.ui.component.dragDropItemsIndexed
import org.meshtastic.core.ui.component.rememberDragDropState
import org.meshtastic.core.ui.icon.Add
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.feature.settings.radio.RadioConfigViewModel
import org.meshtastic.feature.settings.radio.RebootBehavior
import org.meshtastic.feature.settings.radio.ResponseState
import org.meshtastic.feature.settings.radio.channel.component.ChannelCard
import org.meshtastic.feature.settings.radio.channel.component.ChannelConfigHeader
import org.meshtastic.feature.settings.radio.channel.component.ChannelLegend
import org.meshtastic.feature.settings.radio.channel.component.ChannelLegendDialog
import org.meshtastic.feature.settings.radio.channel.component.ChannelPskEditState
import org.meshtastic.feature.settings.radio.channel.component.EditChannelDialog
import org.meshtastic.feature.settings.radio.channel.component.MoveDirection
import org.meshtastic.feature.settings.radio.component.LoadingOverlay
import org.meshtastic.feature.settings.radio.component.PacketResponseStateDialog
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config

@Composable
fun ChannelConfigScreen(viewModel: RadioConfigViewModel, onBack: () -> Unit) {
    val state by viewModel.radioConfigState.collectAsStateWithLifecycle()

    Box(modifier = Modifier.fillMaxSize()) {
        ChannelConfigScreen(
            title = stringResource(Res.string.channels),
            onBack = onBack,
            settingsList = state.channelList,
            loraConfig = state.radioConfig.lora ?: Config.LoRaConfig.Builder().build(),
            maxChannels = viewModel.maxChannels,
            firmwareVersion = state.metadata?.firmware_version ?: "0.0.0",
            enabled = state.connected,
            isFetching = state.responseState is ResponseState.Loading,
            onPositiveClicked = { channelListInput -> viewModel.updateChannels(channelListInput, state.channelList) },
        )

        LoadingOverlay(state = state.responseState)

        if (state.responseState is ResponseState.Success || state.responseState is ResponseState.Error) {
            PacketResponseStateDialog(
                state = state.responseState,
                onDismiss = viewModel::clearPacketResponse,
                rebootBehavior = RebootBehavior.NEVER,
            )
        }
    }
}

@Suppress("LongMethod", "CyclomaticComplexMethod")
@Composable
private fun ChannelConfigScreen(
    title: String,
    onBack: () -> Unit,
    settingsList: List<ChannelSettings>,
    loraConfig: Config.LoRaConfig,
    maxChannels: Int = 8,
    firmwareVersion: String,
    enabled: Boolean,
    isFetching: Boolean = false,
    onPositiveClicked: (List<ChannelSettings>) -> Unit,
) {
    val primarySettings = settingsList.getOrNull(0) ?: return
    val modemPresetName = remember(loraConfig) { Channel(loraConfig = loraConfig).name }
    val capabilities = remember(firmwareVersion) { Capabilities(firmwareVersion) }
    val primaryChannel =
        remember(primarySettings, loraConfig, capabilities) {
            primaryChannelForConfig(primarySettings, loraConfig, capabilities)
        }

    val focusManager = LocalFocusManager.current
    val settingsListInput =
        rememberSaveable(saver = listSaver(save = { it.toList() }, restore = { it.toMutableStateList() })) {
            settingsList.toMutableStateList()
        }
    val pskEditStatesInput =
        rememberSaveable(saver = channelPskEditStatesSaver) {
            List(settingsListInput.size) { ChannelPskEditState() }.toMutableStateList()
        }

    // A remote channel fetch streams channels in one response at a time AFTER the editor first composes
    // (composition starts as soon as channel 0 lands), so the one-shot seed above goes stale and the list
    // would only show the channels present at seed time (#6317 — the footer Cancel's replaceWith was the
    // accidental workaround). Adopt the authoritative list while the fetch is in flight: the loading
    // overlay blocks input during the fetch, so there are no user edits to clobber.
    LaunchedEffect(settingsList, isFetching) {
        if (isFetching) {
            settingsListInput.replaceWith(settingsList)
            pskEditStatesInput.replaceAll(settingsList.size, ChannelPskEditState())
        }
    }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    // A row off screen is not composed, so it could not take the focus that follows a moved channel; channels are the
    // list's first items, so a channel's index is its list index.
    fun showMoved(target: Int) {
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == target }) {
            scope.launch { listState.scrollToItem(target) }
        }
    }
    // The row a TV Move up/down just sent a channel to, and which way, so focus can follow it.
    var pendingMoveFocus by remember { mutableStateOf<Pair<Int, MoveDirection>?>(null) }
    val dragDropState =
        rememberDragDropState(listState) { fromIndex, toIndex ->
            if (toIndex in settingsListInput.indices && fromIndex in settingsListInput.indices) {
                settingsListInput.move(fromIndex, toIndex)
                pskEditStatesInput.move(fromIndex, toIndex)
            }
        }

    val isEditing: Boolean =
        settingsList.size != settingsListInput.size ||
            settingsList.zip(settingsListInput).any { (item1, item2) -> item1 != item2 }

    var showEditChannelDialog: Int? by rememberSaveable { mutableStateOf(null) }
    var showChannelLegendDialog by rememberSaveable { mutableStateOf(false) }

    if (showEditChannelDialog != null) {
        val index = showEditChannelDialog ?: return
        EditChannelDialog(
            channelSettings = settingsListInput.getOrNull(index) ?: ChannelSettings.Builder().build(),
            modemPresetName = modemPresetName,
            initialPskEditState = pskEditStatesInput.getOrElse(index) { ChannelPskEditState() },
            primarySettings = settingsListInput.primaryFor(index),
            onAddClick = { settings, pskEditState ->
                if (settingsListInput.size > index) {
                    settingsListInput[index] = settings
                    pskEditStatesInput[index] = pskEditState
                } else {
                    settingsListInput.add(settings)
                    pskEditStatesInput.add(pskEditState)
                }
                showEditChannelDialog = null
            },
            onDismissRequest = { showEditChannelDialog = null },
        )
    }

    if (showChannelLegendDialog) {
        ChannelLegendDialog(capabilities) { showChannelLegendDialog = false }
    }

    Scaffold(
        topBar = {
            MainAppBar(
                title = title,
                canNavigateUp = true,
                onNavigateUp = onBack,
                ourNode = null,
                showNodeChip = false,
                actions = {},
                onClickChip = {},
            )
        },
        floatingActionButton = {
            if (maxChannels > settingsListInput.size) {
                FloatingActionButton(
                    onClick = {
                        if (maxChannels > settingsListInput.size) {
                            settingsListInput.add(Channel.default.settings)
                            pskEditStatesInput.add(ChannelPskEditState(canGeneratePskForName = true))
                            showEditChannelDialog = settingsListInput.lastIndex
                        }
                    },
                    modifier = Modifier.padding(16.dp),
                ) {
                    Icon(MeshtasticIcons.Add, stringResource(Res.string.add))
                }
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            Column {
                ChannelConfigHeader(
                    frequency = primaryChannel.frequencyPlan.frequencyMHz ?: 0f,
                    slot =
                    if (loraConfig.channel_num != 0) {
                        loraConfig.channel_num
                    } else {
                        primaryChannel.frequencyPlan.slot ?: 0
                    },
                    isAutoSlot = loraConfig.channel_num == 0 && loraConfig.override_frequency == 0f,
                )
                Text(
                    text = stringResource(Res.string.press_and_drag),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 16.dp),
                )

                ChannelLegend { showChannelLegendDialog = true }

                val locationChannel = determineLocationSharingChannel(capabilities, settingsListInput.toList())

                LazyColumn(
                    modifier =
                    Modifier.dragContainer(dragDropState = dragDropState, haptics = LocalHapticFeedback.current),
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 16.dp),
                ) {
                    dragDropItemsIndexed(items = settingsListInput, dragDropState = dragDropState) {
                            index,
                            channel,
                            isDragging,
                        ->
                        ChannelCard(
                            index = index,
                            title = channel.name.ifEmpty { modemPresetName },
                            enabled = enabled,
                            channelSettings = channel,
                            loraConfig = loraConfig,
                            onEditClick = { showEditChannelDialog = index },
                            onDeleteClick = {
                                settingsListInput.removeAt(index)
                                pskEditStatesInput.removeAt(index)
                            },
                            sharesLocation = locationChannel == index,
                            onMoveUp =
                            if (index > 0) {
                                {
                                    settingsListInput.move(index, index - 1)
                                    pskEditStatesInput.move(index, index - 1)
                                    pendingMoveFocus = index - 1 to MoveDirection.Up
                                    showMoved(index - 1)
                                }
                            } else {
                                null
                            },
                            onMoveDown =
                            if (index < settingsListInput.lastIndex) {
                                {
                                    settingsListInput.move(index, index + 1)
                                    pskEditStatesInput.move(index, index + 1)
                                    pendingMoveFocus = index + 1 to MoveDirection.Down
                                    showMoved(index + 1)
                                }
                            } else {
                                null
                            },
                            focusAfterMove = pendingMoveFocus?.takeIf { it.first == index }?.second,
                            onFocusMove = { pendingMoveFocus = null },
                        )
                    }
                    item { Spacer(modifier = Modifier.weight(1f)) }
                    item {
                        PreferenceFooter(
                            enabled = enabled && isEditing,
                            negativeText = stringResource(Res.string.cancel),
                            onNegativeClicked = {
                                focusManager.clearFocus()
                                settingsListInput.replaceWith(settingsList)
                                pskEditStatesInput.replaceAll(settingsList.size, ChannelPskEditState())
                            },
                            positiveText = stringResource(Res.string.send),
                            onPositiveClicked = {
                                focusManager.clearFocus()
                                // A key edit on the primary changes which keyless secondaries are public.
                                val committedSettings = settingsListInput.toList().withOnWirePrecision()
                                onPositiveClicked(committedSettings)
                                settingsListInput.replaceWith(committedSettings)
                                pskEditStatesInput.replaceAll(committedSettings.size, ChannelPskEditState())
                            },
                        )
                    }
                }
            }
        }
    }
}

private val channelPskEditStatesSaver =
    listSaver<SnapshotStateList<ChannelPskEditState>, Int>(
        save = { states -> states.map { it.toSaveableFlags() } },
        restore = { flags -> flags.map { it.toChannelPskEditState() }.toMutableStateList() },
    )

internal fun <T> MutableList<T>.move(fromIndex: Int, toIndex: Int) {
    add(toIndex, removeAt(fromIndex))
}

internal fun primaryChannelForConfig(
    primarySettings: ChannelSettings,
    loraConfig: Config.LoRaConfig,
    capabilities: Capabilities,
): Channel = Channel(primarySettings, loraConfig, capabilities.supportsJpAribSlotGrid)

/** The primary channel a secondary at [index] inherits an unset key from, or null for the primary itself. */
internal fun List<ChannelSettings>.primaryFor(index: Int): ChannelSettings? = firstOrNull().takeIf { index > 0 }

internal fun <T> MutableList<T>.replaceWith(values: List<T>) {
    clear()
    addAll(values)
}

internal fun MutableList<ChannelPskEditState>.replaceAll(size: Int, value: ChannelPskEditState) {
    clear()
    repeat(size) { add(value) }
}

internal fun ChannelPskEditState.toSaveableFlags(): Int {
    var flags = 0
    if (canGeneratePskForName) flags = flags or CAN_GENERATE_PSK_FOR_NAME_FLAG
    if (generatedPskForName) flags = flags or GENERATED_PSK_FOR_NAME_FLAG
    if (pskExplicitlyEdited) flags = flags or PSK_EXPLICITLY_EDITED_FLAG
    return flags
}

internal fun Int.toChannelPskEditState(): ChannelPskEditState = ChannelPskEditState(
    canGeneratePskForName = this and CAN_GENERATE_PSK_FOR_NAME_FLAG != 0,
    generatedPskForName = this and GENERATED_PSK_FOR_NAME_FLAG != 0,
    pskExplicitlyEdited = this and PSK_EXPLICITLY_EDITED_FLAG != 0,
)

private const val CAN_GENERATE_PSK_FOR_NAME_FLAG = 1
private const val GENERATED_PSK_FOR_NAME_FLAG = 1 shl 1
private const val PSK_EXPLICITLY_EDITED_FLAG = 1 shl 2

/**
 * Determines what [Channel] if any is enabled to conduct automatic location sharing.
 *
 * @param capabilities of the connected node.
 * @param settingsList Current list of channels on the node.
 * @return the index of the channel within `settingsList`.
 */
internal fun determineLocationSharingChannel(capabilities: Capabilities, settingsList: List<ChannelSettings>): Int {
    var output = -1
    if (capabilities.supportsSecondaryChannelLocation) {
        /* Essentially the first index with the setting enabled */
        for ((i, settings) in settingsList.withIndex()) {
            if ((settings.module_settings?.position_precision ?: 0) > 0) {
                output = i
                break
            }
        }
    } else {
        /* Only the primary channel at index 0 can share locations automatically */
        val primary = settingsList.firstOrNull()
        if (primary != null && (primary.module_settings?.position_precision ?: 0) > 0) {
            output = 0
        }
    }
    return output
}
