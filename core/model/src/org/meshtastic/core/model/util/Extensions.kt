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

package org.meshtastic.core.model.util

import org.meshtastic.proto.Channel
import org.meshtastic.proto.ClientNotification
import org.meshtastic.proto.Config
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.MyNodeInfo
import org.meshtastic.proto.Telemetry

/**
 * When printing strings to logs sometimes we want to print useful debugging information about users or positions. But
 * we don't want to leak things like usernames or locations. So this function if given a string, will return a string
 * which is a maximum of three characters long, taken from the tail of the string. Which should effectively hide real
 * usernames and locations, but still let us see if values were zero, empty or different.
 */
val Any?.anonymize: String
    get() = this.anonymize()

/** A version of anonymize that allows passing in a custom minimum length */
fun Any?.anonymize(maxLen: Int = 3) = if (this != null) "...${this.toString().takeLast(maxLen)}" else "null"

// A toString that makes sure all newlines are removed (for nice logging).
fun Any.toOneLineString() = this.toString().replace('\n', ' ')

// Wire toString uses field=value format. Compiled once: these run for every config frame.
private val CONFIG_SECRETS = Regex("""(wifi_psk|public_key|private_key|admin_key)=[^,}]+""")
private val MESH_PACKET_SECRETS = Regex("""(public_key|private_key|admin_key)=[^,}]+""")
private val CHANNEL_SECRETS = Regex("""(psk)=[^,}]+""")
private val MODULE_CONFIG_SECRETS = Regex("""(password|username)=[^,}]+""")
private val MY_NODE_INFO_SECRETS = Regex("""(device_id)=[^,}]+""")

private fun String.redactOneLine(fields: Regex): String =
    replace(fields) { "${it.groupValues[1]}=[REDACTED]" }.replace('\n', ' ')

fun Config.toOneLineString(): String = toString().redactOneLine(CONFIG_SECRETS)

fun MeshPacket.toOneLineString(): String = toString().redactOneLine(MESH_PACKET_SECRETS)

/** Redacts the channel preshared key. */
fun Channel.toOneLineString(): String = toString().redactOneLine(CHANNEL_SECRETS)

/** Redacts MQTT credentials. */
fun ModuleConfig.toOneLineString(): String = toString().redactOneLine(MODULE_CONFIG_SECRETS)

/** Redacts the hardware unique identifier. */
fun MyNodeInfo.toOneLineString(): String = toString().redactOneLine(MY_NODE_INFO_SECRETS)

fun Any.toPIIString() = if (!IS_DEBUG) {
    "<PII?>"
} else {
    this.toOneLineString()
}

private val loraTransports =
    setOf(
        MeshPacket.TransportMechanism.TRANSPORT_LORA.value,
        MeshPacket.TransportMechanism.TRANSPORT_LORA_ALT1.value,
        MeshPacket.TransportMechanism.TRANSPORT_LORA_ALT2.value,
        MeshPacket.TransportMechanism.TRANSPORT_LORA_ALT3.value,
    )

/** Returns true if this packet arrived via a LoRa transport mechanism. */
fun MeshPacket.isLora(): Boolean = isLoraTransport(transport_mechanism.value)

/** True when [transportMechanism] (a [MeshPacket.TransportMechanism] value) is one of the LoRa radios. */
fun isLoraTransport(transportMechanism: Int?): Boolean = transportMechanism in loraTransports

/**
 * True when a received packet's relay byte names the RF hop that delivered it. Firmware zeroes the byte on MQTT
 * downlink but keeps via_mqtt through later LoRa hops; before 2.7.5 it sent no transport, so via_mqtt decides alone.
 */
fun relayIsRfHop(transportMechanism: Int?, viaMqtt: Boolean): Boolean = isLoraTransport(transportMechanism) || !viaMqtt

/**
 * True for a packet the radio rebuilt from its own node DB and replayed after `config_complete_id`, not one it just
 * received. Firmware marks replays LoRa but never sets `rx_rssi`, which every hardware radio sets on a live reception;
 * SimRadio omits it too, so its packets read as replays. A replay's `rx_snr` is the stored reading (0 when there is
 * none), and an absent `rx_time` means the node was never heard on a trustworthy clock.
 */
fun MeshPacket.isNodeDbReplay(): Boolean = isLora() && rx_rssi == null

/**
 * Arrival time in epoch seconds, or null when the radio had no clock at reception.
 *
 * Firmware that gained explicit presence omits the field; older firmware still sends 0 for the same state. Both mean
 * unknown — a 1970 arrival time is never a genuine reading. Folding 0 is safe here for exactly that reason; see
 * [snrOrNull] for the fields where it is not.
 */
fun MeshPacket.rxTimeOrNull(): Int? = rx_time?.takeIf { it != 0 }

/**
 * Signal-to-noise ratio in dB for this reception, or null when the packet carries no SNR measurement (it did not arrive
 * over LoRa, or the radio reported none).
 *
 * Deliberately does NOT fold 0 the way [rxTimeOrNull] does: 0 dB is a genuine, common reading — a signal at the noise
 * floor, comfortably demodulable on every preset — so treating it as "absent" would hide real measurements and, worse,
 * discard the only zero that can ever reach us. Under proto3 implicit presence a field at its zero value is never put
 * on the wire, so an SNR-less packet from firmware predating the optional conversion already decodes to null for free.
 * A 0 that survives to this accessor was written explicitly and means 0 dB.
 *
 * Presence cannot be inferred from [isLora] instead: `transport_mechanism` defaults to `TRANSPORT_INTERNAL` (0), so
 * firmware that never sets it would have every reading suppressed.
 */
fun MeshPacket.snrOrNull(): Float? = rx_snr

/** Returns true if this packet is a direct LoRa signal (not MQTT, and hop count matches). */
fun MeshPacket.isDirectSignal(): Boolean =
    rxTimeOrNull() != null && hop_start == hop_limit && via_mqtt != true && isLora()

/** Whether this carries any reading the environment log shows. An absent one is null, NaN or [Int.MIN_VALUE]. */
fun Telemetry.hasValidEnvironmentMetrics(): Boolean {
    val metrics = this.environment_metrics ?: return false
    val scalars =
        with(metrics) {
            listOf(
                temperature,
                relative_humidity,
                barometric_pressure?.takeIf { it > 0 },
                soil_temperature,
                gas_resistance,
                lux,
                uv_lux,
                voltage,
                current,
                radiation,
                wind_speed,
                wind_gust,
                wind_lull,
                rainfall_1h,
                rainfall_24h,
                lightning_distance_km,
            )
        }
    val counts = listOf(metrics.soil_moisture, metrics.iaq, metrics.lightning_strike_count_1h)
    return scalars.any { it?.isNaN() == false } ||
        counts.any { it != null && it != Int.MIN_VALUE } ||
        (0 until TELEMETRY_CHANNEL_COUNT).any {
            metrics.oneWireTemperature(it)?.isNaN() == false || metrics.adcVoltage(it)?.isNaN() == false
        }
}

/**
 * Given a human name, strip out the first letter of the first three words and return that as the initials for that
 * user, ignoring emojis. If the original name is only one word, strip vowels from the original name and if the result
 * is 3 or more characters, use the first three characters. If not, just take the first 3 characters of the original
 * name.
 */
@Suppress("MagicNumber")
fun getInitials(fullName: String): String {
    val maxInitialLength = 4
    val minWordCountForInitials = 2
    val name = fullName.trim().withoutEmojis()
    val words = name.split(Regex("\\s+")).filter { it.isNotEmpty() }

    val initials =
        when (words.size) {
            in 0 until minWordCountForInitials -> {
                val nameWithoutVowels =
                    if (name.isNotEmpty()) {
                        name.first() + name.drop(1).filterNot { c -> c.lowercase() in "aeiou" }
                    } else {
                        ""
                    }
                if (nameWithoutVowels.length >= maxInitialLength) nameWithoutVowels else name
            }

            else -> words.map { it.first() }.joinToString("")
        }
    return initials.take(maxInitialLength)
}

fun String.withoutEmojis(): String = filterNot { char -> char.isSurrogate() }

private val OTA_PATTERN = Regex("\\bOTA\\b", RegexOption.IGNORE_CASE)

/**
 * OTA-status detector matching the firmware update preflight gate's criterion: any ClientNotification whose message
 * contains "OTA" as a whole word (e.g. "Rebooting to BLE OTA", "Cannot start OTA: ...") is consumed by the firmware
 * update flow and suppressed as a generic alert. Uses word-boundary matching so unrelated messages containing the
 * substring (e.g. "ROTATE", "QUOTA") are not misclassified.
 */
fun ClientNotification.isOtaStatusNotification(): Boolean = message.isNotBlank() && OTA_PATTERN.containsMatchIn(message)
