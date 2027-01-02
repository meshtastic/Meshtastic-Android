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
@file:Suppress("PreviewPublic")

package org.meshtastic.core.ui.component

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.PreviewLightDark
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.core.ui.viewmodel.KeyVerificationUiState
import org.meshtastic.sdk.KeyVerificationOutcome
import org.meshtastic.sdk.KeyVerificationPeer
import org.meshtastic.sdk.KeyVerificationState
import org.meshtastic.sdk.NodeId
import org.meshtastic.sdk.NumberCheck

private val previewPeer = KeyVerificationPeer(NodeId(0x0B0B_0B0B), "Ridge Base")

@Composable
private fun PreviewStep(step: KeyVerificationState, peerId: String? = "!0b0b0b0b") {
    AppTheme {
        Surface {
            KeyVerificationContent(
                state = KeyVerificationUiState(step, peerName = "Ridge Base", peerId = peerId),
                onSubmitNumber = { _, _ -> },
                onConfirm = { _, _ -> },
                onRetry = {},
                onClose = {},
            )
        }
    }
}

@PreviewLightDark
@Composable
fun KeyVerificationWaitingPreview() = PreviewStep(KeyVerificationState.WaitingForPeer(previewPeer))

@PreviewLightDark
@Composable
fun KeyVerificationShowNumberPreview() = PreviewStep(
    KeyVerificationState.ShowNumber(KeyVerificationPeer(null, "Ridge Base"), securityNumber = 17_387, nonce = 1),
    peerId = null,
)

@PreviewLightDark
@Composable
fun KeyVerificationEnterNumberPreview() =
    PreviewStep(KeyVerificationState.EnterNumber(previewPeer, NumberCheck.Wrong, nonce = 1))

@PreviewLightDark
@Composable
fun KeyVerificationComparePreview() =
    PreviewStep(KeyVerificationState.Compare(previewPeer, "`:MV PGZf", isInitiator = true, nonce = 1))

@PreviewLightDark
@Composable
fun KeyVerificationVerifiedPreview() =
    PreviewStep(KeyVerificationState.Finished(previewPeer, KeyVerificationOutcome.Verified))

@PreviewLightDark
@Composable
fun KeyVerificationMismatchPreview() =
    PreviewStep(KeyVerificationState.Finished(previewPeer, KeyVerificationOutcome.CodesDiffer))
