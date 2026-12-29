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
package org.meshtastic.feature.firmware

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.model.FirmwareReleaseType
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.firmware_update_reconnect_needs_selection
import org.meshtastic.core.resources.firmware_update_reset_not_applied
import org.meshtastic.core.resources.firmware_update_stage_done
import org.meshtastic.core.resources.firmware_update_success_reset_not_applied
import org.meshtastic.core.resources.firmware_update_success_reset_unconfirmed
import org.meshtastic.core.resources.firmware_update_success_wiped
import org.meshtastic.core.resources.firmware_update_verification_failed
import org.meshtastic.core.resources.getString
import org.meshtastic.core.ui.theme.AppTheme
import kotlin.test.Test

/**
 * Renders the update outcome states the way the screen does, through [OtherStateContent], and asserts the text each
 * flag combination produces: a dropped argument at the call site or a swapped precedence between the reset outcomes
 * fails here, not only in the state machine tests.
 */
@OptIn(ExperimentalTestApi::class)
class FirmwareUpdateOutcomeUiTest {

    @Test
    fun `a refused restore names the selection instead of the timeout`() = runComposeUiTest {
        setOutcomeContent(FirmwareUpdateState.VerificationFailed(restoreRefused = true))

        onNodeWithText(getString(Res.string.firmware_update_reconnect_needs_selection)).assertIsDisplayed()
        onNodeWithText(getString(Res.string.firmware_update_verification_failed)).assertDoesNotExist()
    }

    @Test
    fun `a verification failure without a refused restore keeps the timeout text alone`() = runComposeUiTest {
        setOutcomeContent(FirmwareUpdateState.VerificationFailed())

        onNodeWithText(getString(Res.string.firmware_update_verification_failed)).assertIsDisplayed()
        onNodeWithText(getString(Res.string.firmware_update_reconnect_needs_selection)).assertDoesNotExist()
    }

    @Test
    fun `a failed verification with a refused reset reports it as not applied`() = runComposeUiTest {
        setOutcomeContent(
            FirmwareUpdateState.VerificationFailed(
                restoreRefused = true,
                factoryResetNotApplied = true,
            ),
        )

        onNodeWithText(getString(Res.string.firmware_update_reconnect_needs_selection)).assertIsDisplayed()
        onNodeWithText(getString(Res.string.firmware_update_reset_not_applied)).assertIsDisplayed()
        onNodeWithText(getString(Res.string.firmware_update_success_reset_not_applied)).assertDoesNotExist()
    }

    @Test
    fun `a success with a refused reset reports it as not applied`() = runComposeUiTest {
        setOutcomeContent(
            FirmwareUpdateState.Success(deviceWasWiped = false, factoryResetNotApplied = true),
        )

        onNodeWithText(getString(Res.string.firmware_update_stage_done)).assertIsDisplayed()
        onNodeWithText(getString(Res.string.firmware_update_success_reset_not_applied)).assertIsDisplayed()
        onNodeWithText(getString(Res.string.firmware_update_success_reset_unconfirmed)).assertDoesNotExist()
    }

    @Test
    fun `a success with an unconfirmable reset outcome reports it as unconfirmed`() = runComposeUiTest {
        setOutcomeContent(
            FirmwareUpdateState.Success(deviceWasWiped = false, factoryResetUnconfirmed = true),
        )

        onNodeWithText(getString(Res.string.firmware_update_stage_done)).assertIsDisplayed()
        onNodeWithText(getString(Res.string.firmware_update_success_reset_unconfirmed)).assertIsDisplayed()
        onNodeWithText(getString(Res.string.firmware_update_success_reset_not_applied)).assertDoesNotExist()
    }

    @Test
    fun `a success with both reset outcomes reports the refusal over the uncertainty`() = runComposeUiTest {
        setOutcomeContent(
            FirmwareUpdateState.Success(factoryResetNotApplied = true, factoryResetUnconfirmed = true),
        )

        onNodeWithText(getString(Res.string.firmware_update_stage_done)).assertIsDisplayed()
        onNodeWithText(getString(Res.string.firmware_update_success_reset_not_applied)).assertIsDisplayed()
        onNodeWithText(getString(Res.string.firmware_update_success_reset_unconfirmed)).assertDoesNotExist()
    }

    @Test
    fun `an ordinary success shows neither reset outcome`() = runComposeUiTest {
        setOutcomeContent(FirmwareUpdateState.Success())

        onNodeWithText(getString(Res.string.firmware_update_stage_done)).assertIsDisplayed()
        onNodeWithText(getString(Res.string.firmware_update_success_reset_not_applied)).assertDoesNotExist()
        onNodeWithText(getString(Res.string.firmware_update_success_reset_unconfirmed)).assertDoesNotExist()
    }

    @Test
    fun `a failed update reports a refused reset beside its failure`() = runComposeUiTest {
        setOutcomeContent(
            FirmwareUpdateState.Error(
                error = UiText.DynamicString("bootloader not upgraded"),
                firmwareReinstalled = true,
                factoryResetNotApplied = true,
            ),
        )

        onNodeWithText("bootloader not upgraded").assertIsDisplayed()
        onNodeWithText(getString(Res.string.firmware_update_reset_not_applied)).assertIsDisplayed()
    }

    @Test
    fun `a failed update without a wipe opt-in shows no reset outcome`() = runComposeUiTest {
        setOutcomeContent(FirmwareUpdateState.Error(UiText.DynamicString("bootloader not upgraded")))

        onNodeWithText("bootloader not upgraded").assertIsDisplayed()
        onNodeWithText(getString(Res.string.firmware_update_reset_not_applied)).assertDoesNotExist()
    }

    @Test
    fun `a wiped success reports the wipe over any reset outcome`() = runComposeUiTest {
        setOutcomeContent(
            FirmwareUpdateState.Success(
                deviceWasWiped = true,
                factoryResetNotApplied = true,
                factoryResetUnconfirmed = true,
            ),
        )

        onNodeWithText(getString(Res.string.firmware_update_success_wiped)).assertIsDisplayed()
        onNodeWithText(getString(Res.string.firmware_update_success_reset_not_applied)).assertDoesNotExist()
        onNodeWithText(getString(Res.string.firmware_update_success_reset_unconfirmed)).assertDoesNotExist()
    }

    /** Wraps the production routing in the app theme; each test renders exactly one state, one setContent. */
    private fun ComposeUiTest.setOutcomeContent(state: FirmwareUpdateState) {
        setContent {
            AppTheme {
                OtherStateContent(
                    state = state,
                    selectedReleaseType = FirmwareReleaseType.STABLE,
                    actions = noopUpdateActions,
                    detailsExpanded = false,
                    onDetailsExpandedChange = {},
                )
            }
        }
    }
}

private val noopUpdateActions =
    FirmwareUpdateActions(
        onReleaseTypeSelect = {},
        onStartUpdate = {},
        onPickFile = {},
        onSaveFile = null,
        onPickVolume = {},
        onBootloaderUpgrade = {},
        onBleBootloaderUpgrade = {},
        onConfirmBootloaderUpgrade = {},
        onSkipBootloaderUpgrade = {},
        onConfirmLocalFile = {},
        onDismissLocalFile = {},
        onRetry = {},
        onRetryVerification = {},
        onCancel = {},
        onPlayChirpyHop = {},
        onDone = {},
        onDismissBootloaderWarning = {},
        onOpenBluetoothSettings = {},
    )
