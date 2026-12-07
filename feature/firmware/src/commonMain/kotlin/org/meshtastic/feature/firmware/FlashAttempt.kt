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

import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.FirmwareReleaseType
import org.meshtastic.core.repository.PlatformAnalytics
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.firmware_update_bootloader_mismatch
import org.meshtastic.core.resources.firmware_update_bootloader_not_upgraded
import org.meshtastic.core.resources.firmware_update_may_have_no_firmware
import org.meshtastic.core.resources.firmware_update_ota_unsupported_reason
import kotlin.math.roundToInt

/**
 * One firmware update attempt, reported with the event and attribute names the web flasher and iOS use, so one query
 * counts updates from every client. Creating it sends `flash_start`; the first outcome reported wins and later ones are
 * dropped, so a retry needs a new attempt ([next]).
 */
internal class FlashAttempt
private constructor(
    private val analytics: PlatformAnalytics,
    val method: FlashMethod,
    private val attributes: MutableMap<String, Any>,
) {
    var isFinished: Boolean = false
        private set

    private var percentDone = 0

    init {
        attributes[KEY_METHOD] = method.wireName
        analytics.trackAction(EVENT_START, attributes.toMap())
    }

    /** Adds an attribute every later event of this attempt carries, e.g. what the update drive reported. */
    fun addDetail(key: String, value: String) {
        attributes[key] = value
    }

    fun recordProgress(fraction: Float) {
        if (fraction.isNaN()) return
        percentDone = (fraction.coerceIn(0f, 1f) * PERCENT).roundToInt()
    }

    fun succeeded() {
        if (finish()) return
        val outcome = attributes + (KEY_OUTCOME_SOURCE to method.outcomeSource)
        analytics.trackAction(EVENT_SUCCESS, outcome)
        analytics.trackAction(EVENT_LEGACY_SUCCESS, attributes.toMap())
        analytics.trackLog(
            LOG_SUCCESS,
            warning = false,
            attributes = outcome + (KEY_EVENT_TYPE to EVENT_LEGACY_SUCCESS),
        )
    }

    /** @param message Sent truncated; pass it only when it cannot carry a file path, URI or URL. */
    fun failed(errorClass: String, message: String = "") = fail(KIND_FAILED, errorClass, message)

    /** The user stopped the update or left the screen. */
    fun cancelled() = fail(KIND_CANCELLED, CLASS_CANCELLED, "")

    /** Ends the attempt with nothing to do, such as a bootloader that is already current; not a failure. */
    fun notNeeded(errorClass: String) = fail(KIND_NOT_NEEDED, errorClass, "")

    /** A fresh attempt with the same radio and release details, for a retry or a change of [method]. */
    fun next(method: FlashMethod = this.method): FlashAttempt {
        val carried = attributes.toMutableMap()
        // The retry may target another drive, and a refused one is never read; its board id comes from its own read.
        carried.remove(KEY_BOARD_ID)
        if (method != FlashMethod.NrfBootloader) carried.remove(KEY_BOOTLOADER_VERSION)
        // A different method writes a different image, or none of its own.
        if (method != this.method) carried.remove(KEY_UF2_FILE)
        return FlashAttempt(analytics, method, carried)
    }

    private fun fail(kind: String, errorClass: String, message: String) {
        if (finish()) return
        val failure =
            attributes +
                mapOf(
                    KEY_ERROR_KIND to kind,
                    KEY_ERROR_CLASS to errorClass,
                    KEY_ERROR_MESSAGE to message.take(MAX_ERROR_MESSAGE),
                    KEY_PERCENT_DONE to percentDone,
                )
        analytics.trackAction(EVENT_ERROR, failure)
        analytics.trackLog(LOG_FAILURE, warning = true, attributes = failure + (KEY_EVENT_TYPE to EVENT_ERROR))
    }

    /** @return true when an outcome was already reported. */
    private fun finish(): Boolean {
        if (isFinished) return true
        isFinished = true
        return false
    }

    companion object {
        fun start(
            analytics: PlatformAnalytics,
            method: FlashMethod,
            hardware: DeviceHardware,
            releaseId: String?,
            channel: FirmwareReleaseType,
            cleanInstall: Boolean,
        ): FlashAttempt {
            val attributes =
                mutableMapOf<String, Any>(
                    "hw_model" to hardware.hwModel,
                    "hw_model_slug" to hardware.hwModelSlug,
                    "platformio_target" to hardware.platformioTarget,
                    "architecture" to hardware.architecture,
                    "firmware_channel" to channel.wireName(),
                    "clean_install" to cleanInstall,
                )
            hardware.supportLevel?.let { attributes["support_level"] = it }
            releaseId?.let { attributes["firmware_version"] = it }
            return FlashAttempt(analytics, method, attributes)
        }
    }
}

/**
 * How an update reaches the radio, named as iOS names it. [outcomeSource] is `device` where the radio confirms the
 * write and `download` where the app hands a file to the radio's update drive and cannot see whether it took.
 */
internal enum class FlashMethod(val wireName: String, val outcomeSource: String) {
    Esp32Ble("esp32-ble", SOURCE_DEVICE),
    Esp32Wifi("esp32-wifi", SOURCE_DEVICE),
    NrfDfu("nrf-dfu", SOURCE_DEVICE),
    NrfDfuBootloader("nrf-dfu-bootloader", SOURCE_DEVICE),
    Uf2("uf2", SOURCE_DOWNLOAD),
    NrfBootloader("nrf-bootloader", SOURCE_DOWNLOAD),
    NrfFactoryErase("nrf-factory-erase", SOURCE_DOWNLOAD),
    Rp2040FactoryErase("rp2040-factory-erase", SOURCE_DOWNLOAD),
}

/** The method a plain update on [FirmwareUpdateState.Ready.updateMethod] takes, or null where there is none. */
internal fun FirmwareUpdateState.Ready.flashMethod(): FlashMethod? = when (updateMethod) {
    FirmwareUpdateMethod.Ble -> if (deviceHardware.isEsp32Arc) FlashMethod.Esp32Ble else FlashMethod.NrfDfu
    FirmwareUpdateMethod.Wifi -> FlashMethod.Esp32Wifi
    FirmwareUpdateMethod.Usb -> FlashMethod.Uf2
    FirmwareUpdateMethod.Unknown -> null
}

internal fun DeviceHardware.factoryEraseMethod(): FlashMethod =
    if (isNrf52Arc) FlashMethod.NrfFactoryErase else FlashMethod.Rp2040FactoryErase

/** The failure to report: the library's own text when the screen shows a plain message over it. */
internal fun FirmwareUpdateState.Error.reportedFailure(): UiText = details ?: error

/** The failing message's resource name: stable across releases and R8, unlike an exception's class name. */
internal fun UiText.flashErrorClass(): String = (reported() as? UiText.Resource)?.res?.key ?: CLASS_UNKNOWN

/**
 * Detail for the failures the radio itself explained during a transfer. Every other failure sends none: download, file
 * and drive errors can carry URLs, paths or content URIs.
 */
internal fun UiText.flashErrorMessage(): String {
    val resource = reported() as? UiText.Resource ?: return ""
    return if (resource.res in TRANSFER_FAILURES) resource.args.joinToString(" ") else ""
}

/** The failure itself, without the "may have no firmware" note wrapped around it. */
private fun UiText.reported(): UiText = (this as? UiText.Resource)
    ?.takeIf { it.res == Res.string.firmware_update_may_have_no_firmware }
    ?.args
    ?.firstOrNull() as? UiText ?: this

private val TRANSFER_FAILURES =
    setOf(
        Res.string.firmware_update_ota_unsupported_reason,
        Res.string.firmware_update_bootloader_mismatch,
        Res.string.firmware_update_bootloader_not_upgraded,
    )

private fun FirmwareReleaseType.wireName(): String = when (this) {
    FirmwareReleaseType.STABLE -> "stable"
    FirmwareReleaseType.ALPHA -> "alpha"
    FirmwareReleaseType.NIGHTLY -> "nightly"
    FirmwareReleaseType.LOCAL -> "local"
}

internal const val KEY_BOARD_ID = "board_id"
internal const val KEY_UF2_FILE = "uf2_file"
internal const val KEY_BOOTLOADER_VERSION = "bootloader_version"
internal const val KEY_BOOTLOADER_FAULT = "bootloader_fault"

private const val EVENT_START = "flash_start"
private const val EVENT_SUCCESS = "flash_success"
private const val EVENT_LEGACY_SUCCESS = "firmware_flash"
private const val EVENT_ERROR = "flash_error"
private const val LOG_SUCCESS = "Firmware flash completed"
private const val LOG_FAILURE = "Firmware flash failed"

private const val KEY_METHOD = "method"
private const val KEY_OUTCOME_SOURCE = "outcome_source"
private const val KEY_EVENT_TYPE = "event_type"
private const val KEY_ERROR_KIND = "error_kind"
private const val KEY_ERROR_CLASS = "error_class"
private const val KEY_ERROR_MESSAGE = "error_message"
private const val KEY_PERCENT_DONE = "flash_percent_done"

private const val KIND_FAILED = "flash_failed"
private const val KIND_CANCELLED = "user_cancelled"
private const val KIND_NOT_NEEDED = "not_needed"
private const val CLASS_CANCELLED = "Cancelled"
private const val CLASS_UNKNOWN = "Error"

private const val SOURCE_DEVICE = "device"
private const val SOURCE_DOWNLOAD = "download"
private const val PERCENT = 100
private const val MAX_ERROR_MESSAGE = 200
