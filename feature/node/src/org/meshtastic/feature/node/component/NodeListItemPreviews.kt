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
@file:Suppress("TooManyFunctions", "MagicNumber", "PreviewPublic")

package org.meshtastic.feature.node.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.model.Node
import org.meshtastic.core.ui.component.NodeItem
import org.meshtastic.core.ui.component.NodeItemCompact
import org.meshtastic.core.ui.component.preview.NodePreviewParameterProvider
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.feature.node.list.UnheardNodesBanner
import org.meshtastic.sdk.ConnectionState

// ---------------------------------------------------------------------------
// Sample data for previews
// ---------------------------------------------------------------------------

private val previewNodes = NodePreviewParameterProvider()

// ---------------------------------------------------------------------------
// NodeItem (Complete density) previews
// ---------------------------------------------------------------------------

@PreviewLightDark
@Composable
fun NodeItemCompletePreview() {
    AppTheme {
        Surface {
            Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                NodeItem(
                    thisNode = previewNodes.mickeyMouse,
                    thatNode = previewNodes.minnieMouse,
                    distanceUnits = MeasurementSystem.METRIC,
                    tempInFahrenheit = false,
                    connectionState = ConnectionState.Connected,
                )
            }
        }
    }
}

@PreviewLightDark
@Composable
fun NodeItemCompleteActivePreview() {
    AppTheme {
        Surface {
            Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                NodeItem(
                    thisNode = previewNodes.mickeyMouse,
                    thatNode = previewNodes.mickeyMouse,
                    distanceUnits = MeasurementSystem.METRIC,
                    tempInFahrenheit = false,
                    connectionState = ConnectionState.Connected,
                    isActive = true,
                )
            }
        }
    }
}

@PreviewLightDark
@Composable
fun NodeItemUnheardPreview() {
    // Heard recently enough to count as online, but not on the LoRa config the radio is using now. The unheard
    // marker has to win over the online tint here: green would claim it is reachable.
    val unheardNode =
        previewNodes.minnieMouse.copy(
            lastHeard = (org.meshtastic.core.common.util.nowSeconds - 300).toInt(),
            heardOnCurrentLora = false,
        )
    AppTheme {
        Surface {
            Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                NodeItem(
                    thisNode = previewNodes.mickeyMouse,
                    thatNode = unheardNode,
                    distanceUnits = MeasurementSystem.METRIC,
                    tempInFahrenheit = false,
                    connectionState = ConnectionState.Connected,
                )
            }
        }
    }
}

@PreviewLightDark
@Composable
fun UnheardNodesBannerPreview() {
    AppTheme {
        Surface {
            Column(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                UnheardNodesBanner(unheardNodes = List(27) { Node(num = it + 1) }, onKeep = {}, onRemoveAll = {})
                UnheardNodesBanner(unheardNodes = listOf(Node(num = 1)), onKeep = {}, onRemoveAll = {})
            }
        }
    }
}

@PreviewLightDark
@Composable
fun NodeItemCompactUnheardPreview() {
    val unheardNode =
        previewNodes.minnieMouse.copy(
            lastHeard = (org.meshtastic.core.common.util.nowSeconds - 300).toInt(),
            heardOnCurrentLora = false,
        )
    AppTheme {
        Surface {
            Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                NodeItemCompact(
                    thisNode = previewNodes.mickeyMouse,
                    thatNode = unheardNode,
                    distanceUnits = MeasurementSystem.METRIC,
                )
            }
        }
    }
}

@PreviewLightDark
@Composable
fun NodeItemSignedPreview() {
    // A node that signs its broadcasts (XEdDSA) AND has a PKC key — green lock + green shield in the security chip.
    val signedNode = previewNodes.minnieMouse.copy(signsPackets = true, publicKey = ByteArray(32) { 1 }.toByteString())
    AppTheme {
        Surface {
            Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                NodeItem(
                    thisNode = previewNodes.mickeyMouse,
                    thatNode = signedNode,
                    distanceUnits = MeasurementSystem.METRIC,
                    tempInFahrenheit = false,
                    connectionState = ConnectionState.Connected,
                )
            }
        }
    }
}

@PreviewLightDark
@Composable
fun NodeItemUnknownPreview() {
    // A node heard before its NodeInfo arrived — placeholder identity, italic name, incomplete badge (design#16).
    AppTheme {
        Surface {
            Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                NodeItem(
                    thisNode = previewNodes.mickeyMouse,
                    thatNode = previewNodes.unknown,
                    distanceUnits = MeasurementSystem.METRIC,
                    tempInFahrenheit = false,
                    connectionState = ConnectionState.Connected,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// NodeItemCompact previews
// ---------------------------------------------------------------------------

@PreviewLightDark
@Composable
fun NodeItemCompactUnknownPreview() {
    AppTheme {
        Surface {
            Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                NodeItemCompact(
                    thisNode = previewNodes.mickeyMouse,
                    thatNode = previewNodes.unknown,
                    distanceUnits = MeasurementSystem.METRIC,
                )
            }
        }
    }
}

@PreviewLightDark
@Composable
fun NodeItemCompactAllFieldsPreview() {
    AppTheme {
        Surface {
            Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                NodeItemCompact(
                    thisNode = previewNodes.mickeyMouse,
                    thatNode = previewNodes.minnieMouse,
                    distanceUnits = MeasurementSystem.METRIC,
                )
            }
        }
    }
}

@PreviewLightDark
@Composable
fun NodeItemCompactMinimalPreview() {
    AppTheme {
        Surface {
            Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                NodeItemCompact(
                    thisNode = previewNodes.mickeyMouse,
                    thatNode = previewNodes.minnieMouse,
                    distanceUnits = MeasurementSystem.METRIC,
                    showPower = false,
                    showLastHeard = false,
                    showLocation = false,
                    showHops = false,
                    showSignal = false,
                    showChannel = false,
                    showRole = false,
                    showTelemetry = false,
                )
            }
        }
    }
}

@PreviewLightDark
@Composable
fun NodeItemCompactActivePreview() {
    AppTheme {
        Surface {
            Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                NodeItemCompact(
                    thisNode = previewNodes.mickeyMouse,
                    thatNode = previewNodes.mickeyMouse,
                    distanceUnits = MeasurementSystem.METRIC,
                    isActive = true,
                )
            }
        }
    }
}

@PreviewLightDark
@Composable
fun NodeItemCompactOnlineRemotePreview() {
    val onlineNode =
        previewNodes.minnieMouse.copy(lastHeard = (org.meshtastic.core.common.util.nowSeconds - 300).toInt())
    AppTheme {
        Surface {
            Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                NodeItemCompact(
                    thisNode = previewNodes.mickeyMouse,
                    thatNode = onlineNode,
                    distanceUnits = MeasurementSystem.METRIC,
                )
            }
        }
    }
}

@PreviewLightDark
@Composable
fun NodeItemCompleteOnlineRemotePreview() {
    val onlineNode =
        previewNodes.minnieMouse.copy(lastHeard = (org.meshtastic.core.common.util.nowSeconds - 300).toInt())
    AppTheme {
        Surface {
            Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                NodeItem(
                    thisNode = previewNodes.mickeyMouse,
                    thatNode = onlineNode,
                    distanceUnits = MeasurementSystem.METRIC,
                    tempInFahrenheit = false,
                    connectionState = ConnectionState.Connected,
                )
            }
        }
    }
}
