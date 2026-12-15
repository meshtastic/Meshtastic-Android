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
@file:Suppress("TooManyFunctions")

package org.meshtastic.feature.node.component

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isSensitiveData
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.MetricFormatter
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.NodeSecurityIndicator
import org.meshtastic.core.model.hiddenLongName
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.a11y_label_value
import org.meshtastic.core.resources.copy
import org.meshtastic.core.resources.details
import org.meshtastic.core.resources.encryption_error
import org.meshtastic.core.resources.error
import org.meshtastic.core.resources.formatDuration
import org.meshtastic.core.resources.hops_away
import org.meshtastic.core.resources.key_mismatch_collision_text
import org.meshtastic.core.resources.key_mismatch_text
import org.meshtastic.core.resources.long_name
import org.meshtastic.core.resources.no_public_key
import org.meshtastic.core.resources.no_public_key_text
import org.meshtastic.core.resources.node_id
import org.meshtastic.core.resources.node_number
import org.meshtastic.core.resources.node_sort_last_heard
import org.meshtastic.core.resources.public_key
import org.meshtastic.core.resources.public_key_new
import org.meshtastic.core.resources.public_key_on_file
import org.meshtastic.core.resources.request_user_info
import org.meshtastic.core.resources.role
import org.meshtastic.core.resources.rssi
import org.meshtastic.core.resources.security
import org.meshtastic.core.resources.short_name
import org.meshtastic.core.resources.snr
import org.meshtastic.core.resources.status_message
import org.meshtastic.core.resources.transport
import org.meshtastic.core.resources.uptime
import org.meshtastic.core.resources.user_id
import org.meshtastic.core.ui.component.Glyph
import org.meshtastic.core.ui.component.NodeSecurityDialog
import org.meshtastic.core.ui.component.determineSignalQuality
import org.meshtastic.core.ui.component.label
import org.meshtastic.core.ui.component.title
import org.meshtastic.core.ui.component.transportInfo
import org.meshtastic.core.ui.icon.ArrowCircleUp
import org.meshtastic.core.ui.icon.DeviceNumbers
import org.meshtastic.core.ui.icon.History
import org.meshtastic.core.ui.icon.HopCount
import org.meshtastic.core.ui.icon.KeyOff
import org.meshtastic.core.ui.icon.Lock
import org.meshtastic.core.ui.icon.LockOpen
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Notes
import org.meshtastic.core.ui.icon.Person
import org.meshtastic.core.ui.icon.Rssi
import org.meshtastic.core.ui.icon.Snr
import org.meshtastic.core.ui.icon.role
import org.meshtastic.core.ui.theme.LocalMonospaceFontFamily
import org.meshtastic.core.ui.theme.StatusColors.StatusYellow
import org.meshtastic.core.ui.util.LocalNoiseFloor
import org.meshtastic.core.ui.util.LocalSnrLimit
import org.meshtastic.core.ui.util.createClipEntry
import org.meshtastic.core.ui.util.formatAgo
import org.meshtastic.proto.MeshPacket.TransportMechanism
import kotlin.io.encoding.Base64

@Composable
fun NodeDetailsSection(
    node: Node,
    modifier: Modifier = Modifier,
    deviceHardware: DeviceHardware? = null,
    reportedTarget: String? = null,
    isLocal: Boolean = false,
    onRequestUserInfo: (() -> Unit)? = null,
    hasDeviceModel: Boolean = false,
    onOpenDeviceModel: ((DeviceHardware) -> Unit)? = null,
) {
    SectionCard(title = Res.string.details, modifier = modifier) {
        Column(modifier = Modifier.animateContentSize()) {
            if (node.mismatchKey) {
                MismatchKeyWarning(isCollision = node.isKeyCollision, modifier = Modifier.padding(horizontal = 16.dp))
                Spacer(Modifier.height(16.dp))
            }
            if (deviceHardware != null) {
                DeviceHeroSection(
                    bgColor = node.colors.second.toLong(),
                    deviceHardware = deviceHardware,
                    reportedTarget = reportedTarget,
                    onOpenDeviceModel =
                    onOpenDeviceModel?.takeIf { hasDeviceModel }?.let { open -> { open(deviceHardware) } },
                )
                SectionDivider()
            }
            MainNodeDetails(node, isLocal, onRequestUserInfo)
        }
    }
}

@Composable
private fun MismatchKeyWarning(isCollision: Boolean, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = MaterialTheme.shapes.large,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = MeshtasticIcons.KeyOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = stringResource(Res.string.encryption_error),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text =
                stringResource(
                    if (isCollision) Res.string.key_mismatch_collision_text else Res.string.key_mismatch_text,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun MainNodeDetails(node: Node, isLocal: Boolean, onRequestUserInfo: (() -> Unit)?) {
    Column {
        NameAndRoleRow(node)
        node.hiddenLongName?.let { broadcastName ->
            SectionDivider()
            InfoItem(
                label = stringResource(Res.string.long_name),
                value = broadcastName,
                icon = MeshtasticIcons.Person,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        node.nodeStatus?.let { status ->
            SectionDivider()
            StatusMessageRow(status)
        }
        SectionDivider()
        NodeIdentificationRow(node)
        SectionDivider()
        HearsAndHopsRow(node)
        SectionDivider()
        UserAndUptimeRow(node)
        if (node.hopsAway == 0 && !node.viaMqtt) {
            SectionDivider()
            SignalRow(node)
        }
        if (node.viaMqtt || node.lastTransport != TransportMechanism.TRANSPORT_INTERNAL.value) {
            SectionDivider()
            TransportRow(node)
        }
        SectionDivider()
        SecurityRow(node, isLocal)
        val publicKey = node.publicKey ?: node.user.public_key
        if (publicKey.size > 0) {
            SectionDivider()
            PublicKeyItem(
                publicKeyBytes = publicKey.toByteArray(),
                labelRes =
                if (node.mismatchKey && publicKey != Node.ERROR_BYTE_STRING) {
                    Res.string.public_key_on_file
                } else {
                    Res.string.public_key
                },
                isMismatch = node.mismatchKey,
            )
            val refusedKey = node.newPublicKey?.takeIf { node.mismatchKey && it.size > 0 }
            if (refusedKey != null) {
                SectionDivider()
                PublicKeyItem(
                    publicKeyBytes = refusedKey.toByteArray(),
                    labelRes = Res.string.public_key_new,
                    isMismatch = true,
                )
            }
        } else if (!isLocal) {
            // Our own missing key is not something Request User Info can fix, so the notice is for remote nodes only.
            SectionDivider()
            NoPublicKeyItem(onRequestUserInfo)
        }
    }
}

@Composable
private fun NameAndRoleRow(node: Node) {
    Row(modifier = Modifier.fillMaxWidth()) {
        InfoItem(
            label = stringResource(Res.string.short_name),
            value = node.user.short_name.ifEmpty { "???" },
            icon = MeshtasticIcons.Person,
            modifier = Modifier.weight(1f),
        )
        InfoItem(
            label = stringResource(Res.string.role),
            value = stringResource(node.user.role.label),
            icon = MeshtasticIcons.role(node.user.role),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun StatusMessageRow(status: String) {
    InfoItem(
        label = stringResource(Res.string.status_message),
        value = status,
        icon = MeshtasticIcons.Notes,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun NodeIdentificationRow(node: Node) {
    Row(modifier = Modifier.fillMaxWidth()) {
        InfoItem(
            label = stringResource(Res.string.node_id),
            value = NodeAddress.numToDefaultId(node.num),
            icon = MeshtasticIcons.DeviceNumbers,
            modifier = Modifier.weight(1f),
        )
        InfoItem(
            label = stringResource(Res.string.node_number),
            value = node.num.toUInt().toString(),
            icon = MeshtasticIcons.DeviceNumbers,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun HearsAndHopsRow(node: Node) {
    Row(modifier = Modifier.fillMaxWidth()) {
        InfoItem(
            label = stringResource(Res.string.node_sort_last_heard),
            value = formatAgo(node.lastHeard),
            icon = MeshtasticIcons.History,
            modifier = Modifier.weight(1f),
        )
        if (node.hopsAway >= 0) {
            InfoItem(
                label = stringResource(Res.string.hops_away),
                value = node.hopsAway.toString(),
                icon = MeshtasticIcons.HopCount,
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun UserAndUptimeRow(node: Node) {
    Row(modifier = Modifier.fillMaxWidth()) {
        val uptimeSeconds = node.deviceMetrics.uptime_seconds
        InfoItem(
            label = stringResource(Res.string.user_id),
            value = node.user.id,
            icon = MeshtasticIcons.Person,
            modifier = Modifier.weight(1f),
        )
        if (uptimeSeconds != null && uptimeSeconds > 0) {
            InfoItem(
                label = stringResource(Res.string.uptime),
                value = formatDuration(uptimeSeconds.toLong()),
                icon = MeshtasticIcons.ArrowCircleUp,
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun SignalRow(node: Node) {
    Row(modifier = Modifier.fillMaxWidth()) {
        val snr = node.snrOrNull
        val rssi = node.rssiOrNull
        if (snr != null) {
            val quality = determineSignalQuality(snr, LocalSnrLimit.current, rssi, LocalNoiseFloor.current)
            // Value-before-quality with " · " matches the node-list signal pill in SignalInfo.kt.
            InfoItem(
                label = stringResource(Res.string.snr),
                value = "${MetricFormatter.snr(snr)} · ${stringResource(quality.nameRes)}",
                valueColor = quality.color(),
                icon = MeshtasticIcons.Snr,
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        if (rssi != null) {
            // No quality word here: RSSI alone can't be rated without the noise floor - see determineSignalQuality.
            InfoItem(
                label = stringResource(Res.string.rssi),
                value = MetricFormatter.rssi(rssi),
                icon = MeshtasticIcons.Rssi,
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
    }
}

/** How this node was last heard — LoRa / MQTT / UDP / API. Hidden for internally-generated (own) packets. */
@Composable
private fun TransportRow(node: Node) {
    val (icon, label) = transportInfo(node.lastTransport, node.viaMqtt) ?: return
    Row(modifier = Modifier.fillMaxWidth()) {
        InfoItem(
            label = stringResource(Res.string.transport),
            value = label,
            icon = icon,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.weight(1f))
    }
}

/**
 * The node's security state, read through the same [NodeSecurityIndicator] the list row's glyph uses so the two can
 * never contradict each other (design#149, point 9). Tapping it opens the explanation and the full legend.
 */
@Composable
private fun SecurityRow(node: Node, isLocal: Boolean) {
    val indicator = NodeSecurityIndicator.of(node, isOwnNode = isLocal)
    var showDialog by remember { mutableStateOf(false) }
    if (showDialog) {
        NodeSecurityDialog(
            indicator = indicator,
            key = node.publicKey ?: node.user.public_key,
            onDismiss = { showDialog = false },
        )
    }
    Row(modifier = Modifier.fillMaxWidth()) {
        InfoItem(
            label = stringResource(Res.string.security),
            value = stringResource(indicator.title),
            modifier = Modifier.weight(1f),
            onClick = { showDialog = true },
        ) {
            indicator.Glyph(Modifier.size(20.dp))
        }
        Spacer(Modifier.weight(1f))
    }
}

@Suppress("LongMethod", "MagicNumber")
@Composable
private fun PublicKeyItem(publicKeyBytes: ByteArray, labelRes: StringResource, isMismatch: Boolean) {
    val clipboard: Clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    // Rows from before the app kept the trusted key hold this all-zero placeholder instead of a key.
    val isPlaceholder = publicKeyBytes.all { it == 0.toByte() } && publicKeyBytes.size == 32
    val publicKeyBase64 =
        if (isPlaceholder) {
            stringResource(Res.string.error)
        } else {
            Base64.Default.encode(publicKeyBytes).trim()
        }
    val label = stringResource(labelRes)
    val copyLabel = stringResource(Res.string.copy)
    val contentDescriptionText = stringResource(Res.string.a11y_label_value, label, publicKeyBase64)

    Column(
        modifier =
        Modifier.fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .combinedClickable(
                onLongClick = {
                    if (!isPlaceholder) {
                        coroutineScope.launch { clipboard.setClipEntry(createClipEntry(publicKeyBase64, label)) }
                    }
                },
                onLongClickLabel = copyLabel,
                onClick = {},
            )
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = contentDescriptionText
                isSensitiveData = true
            },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = MeshtasticIcons.Lock,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint =
                if (isMismatch) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)
                },
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmallEmphasized,
                color = if (isMismatch) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = publicKeyBase64,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalMonospaceFontFamily.current),
            color = if (isMismatch) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * Shown in place of [PublicKeyItem] when no public key is on file: either the node's NodeInfo has not arrived, or it
 * arrived carrying an empty key. Without a key the radio refuses a direct message outright, so the row states that and
 * offers the request that resolves it.
 */
@Composable
private fun NoPublicKeyItem(onRequestUserInfo: (() -> Unit)?) {
    val label = stringResource(Res.string.no_public_key)
    val body = stringResource(Res.string.no_public_key_text)
    val description = stringResource(Res.string.a11y_label_value, label, body)

    Column(
        modifier =
        Modifier.fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) { contentDescription = description },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = MeshtasticIcons.LockOpen,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.StatusYellow,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmallEmphasized,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(text = body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
        if (onRequestUserInfo != null) {
            TextButton(onClick = onRequestUserInfo, contentPadding = PaddingValues(0.dp)) {
                Text(stringResource(Res.string.request_user_info))
            }
        }
    }
}
