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

import org.meshtastic.core.model.FirmwareRelease
import org.meshtastic.core.model.FirmwareReleaseType
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.firmware_update_stage_preparing
import org.meshtastic.core.resources.firmware_update_stage_restarting
import org.meshtastic.core.resources.firmware_update_stage_sending
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FirmwareUpdateStateTest {

    @Test
    fun `ProgressState defaults are correct`() {
        val state = ProgressState()
        assertTrue(state.message is UiText.DynamicString)
        assertEquals(0f, state.progress)
        assertEquals(null, state.details)
    }

    @Test
    fun `ProgressState can be instantiated with values`() {
        val state = ProgressState(UiText.DynamicString("Downloading"), 0.5f, UiText.DynamicString("1MB/s"))
        assertTrue(state.message is UiText.DynamicString)
        assertEquals(0.5f, state.progress)
        assertEquals(UiText.DynamicString("1MB/s"), state.details)
    }

    @Test
    fun `stripFormatArgs removes positional format argument`() {
        assertEquals("Battery low", "Battery low: %1\$d%".stripFormatArgs())
    }

    @Test
    fun `stripFormatArgs removes format arg without colon prefix`() {
        assertEquals("Battery low", "Battery low %1\$d".stripFormatArgs())
    }

    @Test
    fun `stripFormatArgs leaves string without format args unchanged`() {
        assertEquals("No args here", "No args here".stripFormatArgs())
    }

    @Test
    fun `stripFormatArgs handles empty string`() {
        assertEquals("", "".stripFormatArgs())
    }

    @Test
    fun `writing and downloading report a percent the notification can show`() {
        val message = UiText.DynamicString("Writing")

        assertEquals(42, FirmwareUpdateState.Updating(ProgressState(message, 0.42f)).toUpdateProgress()?.percent)
        assertEquals(100, FirmwareUpdateState.Downloading(ProgressState(message, 1.3f)).toUpdateProgress()?.percent)
    }

    @Test
    fun `the notification names the plain step and never the transport phase`() {
        val phase = UiText.DynamicString("Enabling DFU mode...")
        fun title(state: FirmwareUpdateState) = state.toUpdateProgress()?.message

        assertEquals(
            UiText.Resource(Res.string.firmware_update_stage_preparing),
            title(FirmwareUpdateState.Downloading(ProgressState(phase, 0.1f))),
        )
        assertEquals(
            UiText.Resource(Res.string.firmware_update_stage_sending),
            title(FirmwareUpdateState.Updating(ProgressState(phase, 0.5f))),
        )
        assertEquals(
            UiText.Resource(Res.string.firmware_update_stage_restarting),
            title(FirmwareUpdateState.Processing(ProgressState(phase), FirmwareUpdateStage.Restarting)),
        )
        assertEquals(UiText.Resource(Res.string.firmware_update_stage_restarting), title(FirmwareUpdateState.Verifying))
    }

    @Test
    fun `waits report no percent and states the user acts on report nothing`() {
        val message = UiText.DynamicString("Waiting for reboot")

        assertEquals(
            null,
            FirmwareUpdateState.Processing(ProgressState(message, 0.9f), FirmwareUpdateStage.Preparing)
                .toUpdateProgress()
                ?.percent,
        )
        assertEquals(null, FirmwareUpdateState.Verifying.toUpdateProgress()?.percent)
        assertEquals(
            null,
            FirmwareUpdateState.Processing(
                ProgressState(message),
                FirmwareUpdateStage.CheckingFile,
                beforeConfirmation = true,
            )
                .toUpdateProgress(),
        )
        assertEquals(null, FirmwareUpdateState.AwaitingFileSave(uf2Artifact = null, fileName = null).toUpdateProgress())
        assertEquals(null, FirmwareUpdateState.Idle.toUpdateProgress())
    }

    @Test
    fun `an unverified success still reports progress until verification ends`() {
        assertEquals(
            FirmwareUpdateState.Verifying.toUpdateProgress(),
            FirmwareUpdateState.Success(verified = false).toUpdateProgress(),
        )
        assertEquals(null, FirmwareUpdateState.Success(verified = true).toUpdateProgress())
    }

    private val release = FirmwareRelease(id = "v2.7.15.567b8ea", title = "Meshtastic Firmware 2.7.15.567b8ea")

    private fun status(current: String?, release: FirmwareRelease? = this.release) =
        radioUpdateStatus(current, release, FirmwareReleaseType.STABLE)

    @Test
    fun `a radio behind the selected release is offered that version`() {
        assertEquals(RadioUpdateStatus.Available("2.7.15"), status("2.7.14.d8b1b0e"))
    }

    @Test
    fun `a radio on the same build is up to date`() {
        assertEquals(RadioUpdateStatus.UpToDate, status("2.7.15.567b8ea"))
    }

    @Test
    fun `a radio ahead of the selected release is told which older version it would install`() {
        assertEquals(RadioUpdateStatus.Older("2.7.15"), status("2.8.0.a1b2c3d"))
    }

    @Test
    fun `a radio whose version has no build hash is up to date on that version`() {
        assertEquals(RadioUpdateStatus.UpToDate, status("2.7.15"))
    }

    @Test
    fun `another build of the same version is offered by its full id`() {
        val nightly = FirmwareRelease(id = "v2.7.15.9f00d1e")
        assertEquals(RadioUpdateStatus.Available("2.7.15.9f00d1e"), status("2.7.15.567b8ea", nightly))
    }

    @Test
    fun `a radio whose firmware is unknown is still offered the release`() {
        assertEquals(RadioUpdateStatus.Available("2.7.15"), status(null))
    }

    @Test
    fun `a release id without a version falls back to its title`() {
        val unparsed = FirmwareRelease(id = "nightly", title = "Nightly")
        assertEquals(RadioUpdateStatus.Available("Nightly"), status("2.7.14", unparsed))
    }

    @Test
    fun `a local file or a release still loading makes no version claim`() {
        assertEquals(RadioUpdateStatus.LocalFile, radioUpdateStatus("2.7.14", null, FirmwareReleaseType.LOCAL))
        assertEquals(null, status("2.7.14", release = null))
    }
}
