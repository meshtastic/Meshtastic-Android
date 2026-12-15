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
@file:Suppress("MagicNumber")

package org.meshtastic.core.model

import org.meshtastic.proto.Config.LoRaConfig
import org.meshtastic.proto.Config.LoRaConfig.ModemPreset
import org.meshtastic.proto.Config.LoRaConfig.RegionCode

/**
 * The SNR (in dB) at or above which a packet sent with this modem preset can still be demodulated — i.e. the
 * spreading-factor-determined demodulation floor. Signal quality should be judged relative to this limit, since the
 * same SNR means very different things per preset: -15 dB is excellent on LongSlow (SF12) yet unusable on ShortFast
 * (SF7).
 *
 * Values follow the Semtech SF -> SNR floor (SF7 -7.5 dB, stepping -2.5 dB per spreading factor up to SF12 -20 dB).
 * Unknown/unset presets fall back to [ChannelOption.DEFAULT] (LongFast).
 */
val ModemPreset?.snrLimit: Float
    get() = (ChannelOption.from(this) ?: ChannelOption.DEFAULT).snrLimit

/**
 * The demodulation floor of the radio running this LoRa config: its preset's with `use_preset` on, else its own
 * `spread_factor`'s ([effectiveSpreadingFactor]). A null config (none received yet) falls back to LongFast.
 */
val LoRaConfig?.snrLimit: Float
    get() = snrLimitForSpreadingFactor(this?.effectiveSpreadingFactor ?: ChannelOption.DEFAULT.spreadingFactor)

/**
 * The spreading factor the radio uses with this config, as firmware's `applyModemConfig` picks it: the preset's with
 * `use_preset` on (LongFast's for a preset it doesn't know), else `spread_factor` ([validSpreadingFactor]).
 */
val LoRaConfig.effectiveSpreadingFactor: Int
    get() =
        if (use_preset) {
            (ChannelOption.from(modem_preset) ?: ChannelOption.DEFAULT).spreadingFactor
        } else {
            validSpreadingFactor(spread_factor)
        }

/**
 * The SNR (in dB) a packet sent with [spreadingFactor] needs to be demodulated: -7.5 dB at SF7, 2.5 dB lower per step.
 * Bandwidth does not move it: a narrower channel lets in less noise, which already raises the SNR the radio reports. A
 * spreading factor firmware would not run counts as the one it runs instead ([validSpreadingFactor]).
 */
fun snrLimitForSpreadingFactor(spreadingFactor: Int): Float =
    SNR_FLOOR_SF7_DB - SNR_FLOOR_PER_SF_DB * (validSpreadingFactor(spreadingFactor) - SNR_FLOOR_ANCHOR_SF)

/** [spreadingFactor] as firmware runs it: 5 through 12, anything else as 11 (firmware's `clampSpreadFactor`). */
private fun validSpreadingFactor(spreadingFactor: Int): Int =
    if (spreadingFactor in MIN_SPREADING_FACTOR..MAX_SPREADING_FACTOR) spreadingFactor else DEFAULT_SPREADING_FACTOR

/** SF7's demodulation floor, the anchor for [snrLimitForSpreadingFactor]. */
private const val SNR_FLOOR_SF7_DB = -7.5f

/** Each spreading-factor step doubles the symbol length, buying 2.5 dB of demodulation floor. */
private const val SNR_FLOOR_PER_SF_DB = 2.5f

/** The spreading factor [SNR_FLOOR_SF7_DB] describes. */
private const val SNR_FLOOR_ANCHOR_SF = 7

/** Firmware's spreading-factor range (`LORA_SF_MIN`, `LORA_SF_MAX`) and its fallback outside it (`LORA_SF_DEFAULT`). */
private const val MIN_SPREADING_FACTOR = 5
private const val MAX_SPREADING_FACTOR = 12
private const val DEFAULT_SPREADING_FACTOR = 11

/**
 * With `use_preset` on, keeps `coding_rate` only while it raises the preset's own coding rate, and stores 0 ("use the
 * preset's") otherwise, so a value firmware ignores never sits in the config looking like it applies. A manual config,
 * or a preset with no [ChannelOption], comes back unchanged.
 */
fun LoRaConfig.normalizeCodingRateOverride(): LoRaConfig {
    val normalized = ChannelOption.from(modem_preset)?.takeIf { use_preset }?.codingRateOverride(coding_rate)
    return if (normalized == null || normalized == coding_rate) {
        this
    } else {
        newBuilder().also { wb -> wb.coding_rate = normalized }.build()
    }
}

/**
 * The firmware release that introduced the EU Lite/Narrow and amateur-band ITU regions and the LITE/NARROW/TINY/
 * MEDIUM_TURBO presets. NB: the LITE/NARROW *enum values* were vendored into v2.7.23's protobufs, but the radio support
 * (`modemPresetToParams` cases, preset tables, EU regions — firmware#10120) is untagged and ships in 2.8.
 */
private val FIRMWARE_2_8 = DeviceVersion("2.8.0")

/** The firmware release that introduced the LONG_TURBO preset (firmware#8985). */
private val FIRMWARE_2_7_17 = DeviceVersion("2.7.17")

/** The first firmware release without VERY_LONG_SLOW in its preset table (firmware#6486). */
private val FIRMWARE_2_6_5 = DeviceVersion("2.6.5")

/**
 * Regulatory regions for radio usage
 *
 * @property regionCode The region code
 * @property description A human readable description of the region
 * @property minFirmware The first firmware release whose region table contains this region, or null for regions all
 *   supported firmware knows; [Capabilities.supportsRegion] gates the picker with it
 * @see
 *   [LoRaWAN Regional Parameters](https://lora-alliance.org/wp-content/uploads/2020/11/lorawan_regional_parameters_v1.0.3reva_0.pdf)
 */
@Suppress("MagicNumber")
enum class RegionInfo(val regionCode: RegionCode, val description: String, val minFirmware: DeviceVersion? = null) {
    /**
     * United States
     *
     * @see [Springer Link](https://link.springer.com/content/pdf/bbm%3A978-1-4842-4357-2%2F1.pdf)
     * @see [The Things Network](https://www.thethingsnetwork.org/docs/lorawan/regional-parameters/)
     */
    US(RegionCode.US, "United States"),

    /** European Union 433MHz */
    EU_433(RegionCode.EU_433, "European Union 433MHz"),

    /**
     * European Union 868MHz
     *
     * Special Note: The link above describes LoRaWAN's band plan, stating a power limit of 16 dBm. This is their own
     * suggested specification, we do not need to follow it. The European Union regulations clearly state that the power
     * limit for this frequency range is 500 mW, or 27 dBm. It also states that we can use interference avoidance and
     * spectrum access techniques (such as LBT + AFA) to avoid a duty cycle. (Please refer to line P page 22 of this
     * document.)
     *
     * @see
     *   [ETSI EN 300 220-2 V3.1.1](https://www.etsi.org/deliver/etsi_en/300200_300299/30022002/03.01.01_60/en_30022002v030101p.pdf)
     */
    EU_868(RegionCode.EU_868, "European Union 868MHz"),

    /** China */
    CN(RegionCode.CN, "China"),

    /**
     * Japan
     *
     * @see [ARIB STD-T108](https://www.arib.or.jp/english/html/overview/doc/5-STD-T108v1_5-E1.pdf)
     * @see [Qiita](https://qiita.com/ammo0613/items/d952154f1195b64dc29f)
     */
    JP(RegionCode.JP, "Japan"),

    /**
     * Australia / New Zealand
     *
     * @see [IoT Spectrum Fact Sheet](https://www.iot.org.au/wp/wp-content/uploads/2016/12/IoTSpectrumFactSheet.pdf)
     * @see
     *   [IoT Spectrum in NZ Briefing Paper](https://iotalliance.org.nz/wp-content/uploads/sites/4/2019/05/IoT-Spectrum-in-NZ-Briefing-Paper.pdf)
     */
    ANZ(RegionCode.ANZ, "Australia / Brazil / New Zealand"),

    /**
     * Korea
     *
     * @see [Law.go.kr](https://www.law.go.kr/LSW/admRulLsInfoP.do?admRulId=53943&efYd=0)
     * @see
     *   [LoRaWAN Regional Parameters](https://resources.lora-alliance.org/technical-specifications/rp002-1-0-4-regional-parameters)
     */
    KR(RegionCode.KR, "Korea"),

    /**
     * Taiwan, 920-925Mhz, limited to 0.5W indoor or coastal, 1.0W outdoor. 5.8.1 in the Low-power Radio-frequency
     * Devices Technical Regulations
     *
     * @see [NCC Taiwan](https://www.ncc.gov.tw/english/files/23070/102_5190_230703_1_doc_C.PDF)
     * @see [National Gazette](https://gazette.nat.gov.tw/egFront/e_detail.do?metaid=147283)
     */
    TW(RegionCode.TW, "Taiwan"),

    /**
     * Russia Note:
     * - We do LBT, so 100% is allowed.
     *
     * @see [Digital.gov.ru](https://digital.gov.ru/uploaded/files/prilozhenie-12-k-reshenyu-gkrch-18-46-03-1.pdf)
     */
    RU(RegionCode.RU, "Russia"),

    /** India */
    IN(RegionCode.IN, "India"),

    /**
     * New Zealand 865MHz
     *
     * @see [RSM NZ](https://rrf.rsm.govt.nz/smart-web/smart/page/-smart/domain/licence/LicenceSummary.wdk?id=219752)
     * @see
     *   [IoT Spectrum in NZ Briefing Paper](https://iotalliance.org.nz/wp-content/uploads/sites/4/2019/05/IoT-Spectrum-in-NZ-Briefing-Paper.pdf)
     */
    NZ_865(RegionCode.NZ_865, "New Zealand 865MHz"),

    /** Thailand */
    TH(RegionCode.TH, "Thailand"),

    /**
     * Ukraine 433MHz 433,05-434,7 Mhz 10 mW
     *
     * @see [NKZRZI](https://nkrzi.gov.ua/images/upload/256/5810/PDF_UUZ_19_01_2016.pdf)
     */
    UA_433(RegionCode.UA_433, "Ukraine 433MHz"),

    /**
     * Malaysia 433MHz 433 - 435 MHz at 100mW, no restrictions.
     *
     * @see [MCMC](https://www.mcmc.gov.my/skmmgovmy/media/General/pdf/Short-Range-Devices-Specification.pdf)
     */
    MY_433(RegionCode.MY_433, "Malaysia 433MHz"),

    /**
     * Malaysia 919MHz 919 - 923 Mhz at 500mW, no restrictions. 923 - 924 MHz at 500mW with 1% duty cycle OR frequency
     * hopping. Frequency hopping is used for 919 - 923 MHz.
     *
     * @see [MCMC](https://www.mcmc.gov.my/skmmgovmy/media/General/pdf/Short-Range-Devices-Specification.pdf)
     */
    MY_919(RegionCode.MY_919, "Malaysia 919MHz"),

    /**
     * Singapore 923MHz SG_923 Band 30d: 917 - 925 MHz at 100mW, no restrictions.
     *
     * @see
     *   [IMDA](https://www.imda.gov.sg/-/media/imda/files/regulation-licensing-and-consultations/ict-standards/telecommunication-standards/radio-comms/imdatssrd.pdf)
     */
    SG_923(RegionCode.SG_923, "Singapore 923MHz"),

    /**
     * Philippines 433MHz 433 - 434.7 MHz <10 mW erp, NTC approved device required
     *
     * @see [Firmware Issue #4948](https://github.com/meshtastic/firmware/issues/4948#issuecomment-2394926135)
     */
    PH_433(RegionCode.PH_433, "Philippines 433MHz"),

    /**
     * Philippines 868MHz 868 - 869.4 MHz <25 mW erp, NTC approved device required
     *
     * @see [Firmware Issue #4948](https://github.com/meshtastic/firmware/issues/4948#issuecomment-2394926135)
     */
    PH_868(RegionCode.PH_868, "Philippines 868MHz"),

    /**
     * Philippines 915MHz 915 - 918 MHz <250 mW EIRP, no external antenna allowed
     *
     * @see [Firmware Issue #4948](https://github.com/meshtastic/firmware/issues/4948#issuecomment-2394926135)
     */
    PH_915(RegionCode.PH_915, "Philippines 915MHz"),

    /** 2.4 GHZ WLAN Band equivalent. Only for SX128x chips. */
    LORA_24(RegionCode.LORA_24, "2.4 GHz"),

    /**
     * Australia / New Zealand 433MHz 433.05 - 434.79 MHz, 25mW EIRP max, No duty cycle restrictions
     *
     * @see [ACMA](https://www.acma.gov.au/licences/low-interference-potential-devices-lipd-class-licence)
     * @see [NZ Gazette](https://gazette.govt.nz/notice/id/2022-go3100)
     */
    ANZ_433(RegionCode.ANZ_433, "Australia / New Zealand 433MHz"),

    /**
     * Kazakhstan 433MHz 433.075 - 434.775 MHz <10 mW EIRP, Low Powered Devices (LPD)
     *
     * @see [Firmware Issue #7204](https://github.com/meshtastic/firmware/issues/7204)
     */
    KZ_433(RegionCode.KZ_433, "Kazakhstan 433MHz"),

    /**
     * Kazakhstan 863MHz 863 - 868 MHz <25 mW EIRP, 500kHz channels allowed, must not be used at airfields
     *
     * @see [Firmware Issue #7204](https://github.com/meshtastic/firmware/issues/7204)
     */
    KZ_863(RegionCode.KZ_863, "Kazakhstan 863MHz"),

    /**
     * Nepal 865Mhz 865 - 868 Mhz
     *
     * @see [Firmware Issue #7380](https://github.com/meshtastic/firmware/pull/7380)
     */
    NP_865(RegionCode.NP_865, "Nepal 865MHz"),

    /**
     * Brazil 902MHz 902 - 907.5 MHz
     *
     * @see [Firmware Issue #7399](https://github.com/meshtastic/firmware/pull/7399)
     */
    BR_902(RegionCode.BR_902, "Brazil 902MHz"),

    /**
     * European Union 865-868MHz (Lite): four 600 kHz slots at 865.7/866.3/866.9/867.5 MHz, 2.5% duty cycle.
     *
     * @see
     *   [ETSI EN 300 220-2 V3.1.1](https://www.etsi.org/deliver/etsi_en/300200_300299/30022002/03.01.01_60/en_30022002v030101p.pdf)
     */
    EU_866(
        RegionCode.EU_866,
        "European Union 866MHz",
        minFirmware = FIRMWARE_2_8,
    ),

    /** European Union 868MHz using the narrow presets; same band as [EU_868]. */
    EU_N_868(
        RegionCode.EU_N_868,
        "European Union 868MHz (Narrow)",
        minFirmware = FIRMWARE_2_8,
    ),

    /**
     * ITU Region 1 (Europe, Africa, Middle East, former USSR) amateur 2m allocation. Licensed operators only.
     *
     * @see [IARU Region 1 Band Plan](https://www.iaru-r1.org/on-the-air/band-plans/)
     */
    ITU1_2M(
        RegionCode.ITU1_2M,
        "ITU Region 1 / Amateur 2m",
        minFirmware = FIRMWARE_2_8,
    ),

    /**
     * ITU Region 2 (Americas) amateur 2m allocation. Licensed operators only.
     *
     * @see [ARRL Band Plan](https://www.arrl.org/band-plan)
     */
    ITU2_2M(
        RegionCode.ITU2_2M,
        "ITU Region 2 / Amateur 2m",
        minFirmware = FIRMWARE_2_8,
    ),

    /**
     * ITU Region 3 (Asia/Pacific) amateur 2m allocation. Licensed operators only.
     *
     * @see
     *   [IARU Region 3 Band Plan](https://www.iaru.org/wp-content/uploads/2020/01/R3-004-IARU-Region-3-Bandplan-rev.2.pdf)
     */
    ITU3_2M(
        RegionCode.ITU3_2M,
        "ITU Region 3 / Amateur 2m",
        minFirmware = FIRMWARE_2_8,
    ),

    /**
     * ITU Region 2 (Americas) amateur 1.25m '125cm' allocation. Licensed operators only. Some countries do not allocate
     * 220-222 MHz (e.g. USA, Canada) — check local law.
     */
    ITU2_125CM(
        RegionCode.ITU2_125CM,
        "ITU Region 2 / Amateur 1.25m",
        minFirmware = FIRMWARE_2_8,
    ),

    /** ITU Region 1 (Europe, Africa, Middle East, former USSR) amateur 70cm allocation. Licensed operators only. */
    ITU1_70CM(
        RegionCode.ITU1_70CM,
        "ITU Region 1 / Amateur 70cm",
        minFirmware = FIRMWARE_2_8,
    ),

    /**
     * ITU Region 2 (Americas) amateur 70cm allocation. Licensed operators only. Some countries do not allocate 420-430
     * MHz or 440-450 MHz — check local law.
     */
    ITU2_70CM(
        RegionCode.ITU2_70CM,
        "ITU Region 2 / Amateur 70cm",
        minFirmware = FIRMWARE_2_8,
    ),

    /**
     * ITU Region 3 (Asia/Pacific) amateur 70cm allocation. Licensed operators only. Some countries do not allocate
     * 440-450 MHz — check local law.
     */
    ITU3_70CM(
        RegionCode.ITU3_70CM,
        "ITU Region 3 / Amateur 70cm",
        minFirmware = FIRMWARE_2_8,
    ),

    /** This needs to be last. */
    UNSET(RegionCode.UNSET, "Please set a region"),
    ;

    companion object {
        fun fromRegionCode(regionCode: RegionCode): RegionInfo? = entries.find { it.regionCode == regionCode }
    }
}

enum class ChannelOption(
    val modemPreset: ModemPreset,
    val spreadingFactor: Int,
    /** The coding-rate denominator the preset uses, 5 through 8 for 4/5 through 4/8. */
    val codingRate: Int,
    val minFirmware: DeviceVersion? = null,
    val removedInFirmware: DeviceVersion? = null,
) {
    // Grouped by range and speed for better readability.
    // Spreading factor and coding rate mirror firmware's modemPresetToParams (src/mesh/MeshRadio.h).
    // minFirmware = first firmware release whose preset table has the entry, removedInFirmware = first release
    // without it ([Capabilities.supportsPreset]); firmware silently falls back to LONG_FAST when sent a preset its
    // table lacks.

    // Historical parameters for firmware predating the removal of VERY_LONG_SLOW.
    VERY_LONG_SLOW(
        ModemPreset.VERY_LONG_SLOW,
        spreadingFactor = 12,
        codingRate = 8,
        removedInFirmware = FIRMWARE_2_6_5,
    ),
    LONG_TURBO(ModemPreset.LONG_TURBO, spreadingFactor = 11, codingRate = 8, minFirmware = FIRMWARE_2_7_17),
    LONG_FAST(ModemPreset.LONG_FAST, spreadingFactor = 11, codingRate = 5),
    LONG_MODERATE(ModemPreset.LONG_MODERATE, spreadingFactor = 11, codingRate = 8),
    LONG_SLOW(ModemPreset.LONG_SLOW, spreadingFactor = 12, codingRate = 8),
    MEDIUM_FAST(ModemPreset.MEDIUM_FAST, spreadingFactor = 9, codingRate = 5),
    MEDIUM_SLOW(ModemPreset.MEDIUM_SLOW, spreadingFactor = 10, codingRate = 5),
    MEDIUM_TURBO(ModemPreset.MEDIUM_TURBO, spreadingFactor = 9, codingRate = 5, minFirmware = FIRMWARE_2_8),
    SHORT_FAST(ModemPreset.SHORT_FAST, spreadingFactor = 7, codingRate = 5),
    SHORT_SLOW(ModemPreset.SHORT_SLOW, spreadingFactor = 8, codingRate = 5),
    SHORT_TURBO(ModemPreset.SHORT_TURBO, spreadingFactor = 7, codingRate = 5),
    LITE_FAST(ModemPreset.LITE_FAST, spreadingFactor = 9, codingRate = 5, minFirmware = FIRMWARE_2_8),
    LITE_SLOW(ModemPreset.LITE_SLOW, spreadingFactor = 10, codingRate = 5, minFirmware = FIRMWARE_2_8),
    NARROW_FAST(ModemPreset.NARROW_FAST, spreadingFactor = 7, codingRate = 6, minFirmware = FIRMWARE_2_8),
    NARROW_SLOW(ModemPreset.NARROW_SLOW, spreadingFactor = 8, codingRate = 6, minFirmware = FIRMWARE_2_8),
    TINY_FAST(ModemPreset.TINY_FAST, spreadingFactor = 7, codingRate = 5, minFirmware = FIRMWARE_2_8),
    TINY_SLOW(ModemPreset.TINY_SLOW, spreadingFactor = 8, codingRate = 6, minFirmware = FIRMWARE_2_8),
    ;

    /** This preset's demodulation floor ([snrLimitForSpreadingFactor]). */
    val snrLimit: Float
        get() = snrLimitForSpreadingFactor(spreadingFactor)

    /**
     * The coding rates `coding_rate` can raise this preset to while `use_preset` is on. Firmware applies it over the
     * preset only when it is higher than [codingRate] ([Capabilities.supportsCodingRateOverride]), so nothing at or
     * below that is offered, and a preset already at 4/8 has none.
     */
    val codingRateOverrides: IntRange
        get() = (codingRate + 1)..MAX_CODING_RATE

    /** [stored] as firmware applies it over this preset: the override while it raises [codingRate], else 0. */
    fun codingRateOverride(stored: Int): Int = if (stored in codingRateOverrides) stored else 0

    /** The coding rate the radio uses on this preset with [stored] in `coding_rate`. */
    fun effectiveCodingRate(stored: Int): Int = codingRateOverride(stored).takeIf { it != 0 } ?: codingRate

    companion object {
        /** The most redundant LoRa coding rate, 4/8. */
        const val MAX_CODING_RATE = 8

        /** The default channel option for new configurations. */
        val DEFAULT = LONG_FAST

        /** Finds the ChannelOption corresponding to the given ModemPreset. Returns null if no match is found. */
        fun from(modemPreset: ModemPreset?): ChannelOption? {
            if (modemPreset == null) return null
            // The `entries` property is preferred over `values()` since Kotlin 1.9
            return entries.find { it.modemPreset == modemPreset }
        }
    }
}
