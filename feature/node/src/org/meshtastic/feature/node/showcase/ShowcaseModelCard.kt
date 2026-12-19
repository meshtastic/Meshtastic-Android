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
package org.meshtastic.feature.node.showcase

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.model.DeviceLink
import org.meshtastic.core.model.label
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.close
import org.meshtastic.core.resources.device_links_affiliate_disclosure
import org.meshtastic.core.resources.device_links_open_in_browser
import org.meshtastic.core.resources.firmware_update_architecture
import org.meshtastic.core.resources.showcase_model_also
import org.meshtastic.core.resources.showcase_model_made_by
import org.meshtastic.core.resources.showcase_model_ownership
import org.meshtastic.core.resources.showcase_model_pick_up
import org.meshtastic.core.resources.showcase_model_where_to_buy
import org.meshtastic.core.ui.icon.Close
import org.meshtastic.core.ui.icon.Language
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Verified

/** The card beside a model on a Showcase table: what it is, who makes it, and where to buy one. */
@Composable
fun ShowcaseModelCard(state: ShowcaseModelCardState, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier = modifier.width(CARD_WIDTH), shape = MaterialTheme.shapes.large) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = state.title,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        text = stringResource(Res.string.showcase_model_made_by, state.makerName),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(imageVector = MeshtasticIcons.Close, contentDescription = stringResource(Res.string.close))
                }
            }
            ModelFacts(state)
            Text(text = stringResource(Res.string.showcase_model_pick_up), style = MaterialTheme.typography.bodySmall)
            if (state.links.isNotEmpty()) PurchaseLinks(state.links)
            Text(
                text = stringResource(Res.string.showcase_model_ownership, state.makerName),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ColumnScope.ModelFacts(state: ShowcaseModelCardState) {
    if (state.otherDeviceNames.isNotEmpty()) {
        Text(
            text = stringResource(Res.string.showcase_model_also, state.otherDeviceNames.joinToString()),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    state.architecture?.let {
        Text(
            text = stringResource(Res.string.firmware_update_architecture, it),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PurchaseLinks(links: List<DeviceLink>) {
    val uriHandler = LocalUriHandler.current
    val openLabel = stringResource(Res.string.device_links_open_in_browser)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(Res.string.showcase_model_where_to_buy),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(Res.string.device_links_affiliate_disclosure),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        links.forEach { link ->
            OutlinedButton(
                onClick = { uriHandler.openUri(link.url) },
                modifier = Modifier.fillMaxWidth().semantics { onClick(label = openLabel, action = null) },
            ) {
                Icon(
                    imageVector = if (link.isVendor) MeshtasticIcons.Verified else MeshtasticIcons.Language,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(text = link.label, modifier = Modifier.weight(1f))
            }
        }
    }
}

private val CARD_WIDTH = 300.dp
