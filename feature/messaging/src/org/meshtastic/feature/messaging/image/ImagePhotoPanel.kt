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

package org.meshtastic.feature.messaging.image

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.image_compose_add_photo
import org.meshtastic.core.resources.image_compose_adjust
import org.meshtastic.core.resources.image_compose_alternative
import org.meshtastic.core.resources.image_compose_crop
import org.meshtastic.core.resources.image_compose_look
import org.meshtastic.core.resources.image_compose_look_auto
import org.meshtastic.core.resources.image_compose_look_black_and_white
import org.meshtastic.core.resources.image_compose_look_dithered
import org.meshtastic.core.resources.image_compose_look_graphic
import org.meshtastic.core.resources.image_compose_look_line_art
import org.meshtastic.core.resources.image_compose_look_photo
import org.meshtastic.core.resources.image_compose_more_color
import org.meshtastic.core.resources.image_compose_more_detail
import org.meshtastic.core.resources.image_compose_remove_photo
import org.meshtastic.core.resources.image_compose_replace_photo
import org.meshtastic.core.resources.overflow_menu
import org.meshtastic.core.ui.component.LabelTooltipIcon
import org.meshtastic.core.ui.icon.AddPhotoAlternate
import org.meshtastic.core.ui.icon.Check
import org.meshtastic.core.ui.icon.Delete
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.More
import org.meshtastic.core.ui.im4.Im4Image
import org.meshtastic.kim4.Im4Document
import org.meshtastic.kim4.Im4Encoding
import org.meshtastic.kim4.Im4Look

private val THUMBNAIL = 64.dp

private val LOOKS =
    mapOf(
        Im4Look.Automatic to Res.string.image_compose_look_auto,
        Im4Look.Photo to Res.string.image_compose_look_photo,
        Im4Look.Graphic to Res.string.image_compose_look_graphic,
        Im4Look.LineArt to Res.string.image_compose_look_line_art,
        Im4Look.BlackAndWhite to Res.string.image_compose_look_black_and_white,
        Im4Look.Dithered to Res.string.image_compose_look_dithered,
    )

private val GROUPS =
    mapOf(
        PhotoGroup.Look to Res.string.image_compose_look,
        PhotoGroup.Crop to Res.string.image_compose_crop,
        PhotoGroup.Adjust to Res.string.image_compose_adjust,
    )

/** Adding a photo, and what can be done with it, one group of controls at a time. */
@Composable
internal fun PhotoPanel(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    onPickPhoto: () -> Unit,
    atScreenStart: Boolean,
    modifier: Modifier = Modifier,
) {
    val photo = state.sketch.turnedPhoto()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (photo == null) {
            Button(onClick = onPickPhoto, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.image_compose_add_photo))
            }
            ShapeChoice(state.sketch.shape, onAction)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ConnectedChoice(
                    choices = GROUPS,
                    selected = state.photoGroup,
                    onSelect = { onAction(ImageAction.SelectPhotoGroup(it)) },
                    modifier = Modifier.weight(1f),
                )
                PhotoMenu(onPickPhoto) { onAction(ImageAction.RemovePhoto) }
            }
            AnimatedContent(state.photoGroup, contentAlignment = Alignment.TopStart) { group ->
                when (group) {
                    PhotoGroup.Look ->
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            LookChoice(state, onAction)
                            if (state.choices.isNotEmpty()) Alternatives(state.choices, state.marked, onAction)
                        }

                    PhotoGroup.Crop -> CropGroup(state.sketch, photo, onAction, atScreenStart)

                    PhotoGroup.Adjust -> AdjustGroup(state.sketch.adjust, onAction, atScreenStart)
                }
            }
        }
    }
}

/** Pictures of what else fits, each as it would arrive. Their numbers are only spoken. */
@Composable
private fun Alternatives(choices: List<Im4Encoding>, marked: Im4Encoding?, onAction: (ImageAction) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // The four bands share the width rather than scroll, so the marked one is always in sight.
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.SpaceBetween) {
            choices.forEach { choice ->
                val document = choice.document
                val label =
                    stringResource(
                        Res.string.image_compose_alternative,
                        document.width,
                        document.height,
                        choice.photoColors,
                    )
                Thumbnail(
                    document = document,
                    selected = choice === marked,
                    onClick = { onAction(ImageAction.Choose(choice)) },
                    modifier = Modifier.semantics { contentDescription = label },
                )
            }
        }
        // The row runs from few colors on a fine grid to many on a coarse one.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(Res.string.image_compose_more_detail), style = MaterialTheme.typography.labelSmall)
            Text(stringResource(Res.string.image_compose_more_color), style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** A picture to pick, or the room for one that is not made yet, with its [name] under it. */
@Composable
private fun Thumbnail(
    document: Im4Document?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    name: String? = null,
) {
    val shape = MaterialTheme.shapes.small
    val border =
        if (selected) {
            Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape)
        } else {
            Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
        }
    Column(
        modifier.selectable(selected, role = Role.RadioButton, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.clip(shape)
                .then(border)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .size(THUMBNAIL + 6.dp),
        ) {
            if (document != null) {
                Im4Image(document, Modifier.align(Alignment.Center).size(THUMBNAIL).clearAndSetSemantics {})
            }
            if (selected) {
                Icon(
                    imageVector = MeshtasticIcons.Check,
                    contentDescription = null,
                    modifier =
                    Modifier.align(Alignment.TopEnd)
                        .padding(6.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                        .size(18.dp),
                    tint = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
        if (name != null) {
            Text(
                text = name,
                style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(THUMBNAIL + 6.dp),
            )
        }
    }
}

/** The looks, each shown on this photo once its preview is made. */
@Composable
private fun LookChoice(state: ImageComposeUiState, onAction: (ImageAction) -> Unit) {
    val previews = state.looks.of(state.sketch)
    val group = stringResource(Res.string.image_compose_look)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup().semantics {
            contentDescription = group
        },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LOOKS.forEach { (look, name) ->
            Thumbnail(
                document = previews[look],
                selected = look == state.sketch.look,
                onClick = { onAction(ImageAction.SetLook(look)) },
                name = stringResource(name),
            )
        }
    }
}

@Composable
private fun PhotoMenu(onReplace: () -> Unit, onRemove: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            LabelTooltipIcon(MeshtasticIcons.More, stringResource(Res.string.overflow_menu))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.image_compose_replace_photo)) },
                leadingIcon = { Icon(MeshtasticIcons.AddPhotoAlternate, contentDescription = null) },
                onClick = {
                    open = false
                    onReplace()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.image_compose_remove_photo)) },
                leadingIcon = { Icon(MeshtasticIcons.Delete, contentDescription = null) },
                onClick = {
                    open = false
                    onRemove()
                },
            )
        }
    }
}
