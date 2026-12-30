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
package org.meshtastic.core.model

import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.common.util.GPSFormat
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.common.util.MetricFormatter
import org.meshtastic.core.common.util.crc32
import org.meshtastic.core.model.util.onlineTimeThreshold
import org.meshtastic.core.model.util.toDistanceString
import org.meshtastic.proto.AirQualityMetrics
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.DeviceMetrics
import org.meshtastic.proto.EnvironmentMetrics
import org.meshtastic.proto.HardwareModel
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.Paxcount
import org.meshtastic.proto.Position
import org.meshtastic.proto.PowerMetrics
import org.meshtastic.proto.SoilWaterMetrics
import org.meshtastic.proto.User
import org.meshtastic.sdk.PositionUtils

/**
 * Domain model representing a node in the mesh network.
 *
 * This class aggregates user information, position data, and hardware metrics.
 */
@Suppress("MagicNumber")
data class Node(
    val num: Int,
    val metadata: DeviceMetadata? = null,
    val user: User = User.Builder().build(),
    val position: Position = Position.Builder().build(),
    val snr: Float = Float.MAX_VALUE,
    val rssi: Int = Int.MAX_VALUE,
    val lastHeard: Int = 0, // the last time we've seen this node in secs since 1970
    val deviceMetrics: DeviceMetrics = DeviceMetrics.Builder().build(),
    val channel: Int = 0,
    val viaMqtt: Boolean = false,
    val hopsAway: Int = -1,
    val isFavorite: Boolean = false,
    val isIgnored: Boolean = false,
    val isMuted: Boolean = false,
    val environmentMetrics: EnvironmentMetrics = EnvironmentMetrics.Builder().build(),
    val powerMetrics: PowerMetrics = PowerMetrics.Builder().build(),
    val airQualityMetrics: AirQualityMetrics = AirQualityMetrics.Builder().build(),
    val soilWaterMetrics: SoilWaterMetrics = SoilWaterMetrics.Builder().build(),
    val paxcounter: Paxcount = Paxcount.Builder().build(),
    val publicKey: ByteString? = null,
    val notes: String = "",
    /** Local-only name that replaces [User.long_name] on display surfaces. Never sent, shared or exported. */
    val displayName: String = "",
    /** User-editable labels per power-metrics channel (e.g. "Solar", "Battery"), indexed by channel - 1. */
    val powerChannelLabels: List<String> = emptyList(),
    val manuallyVerified: Boolean = false,
    /** True when this node signs its broadcasts via XEdDSA (NodeInfo.has_xeddsa_signed). Automatic trust. */
    val signsPackets: Boolean = false,
    /**
     * False when the radio has not heard this node over RF on the LoRa configuration it is using now. The radio derives
     * this rather than storing it, so returning to a configuration restores the previous answers. Ask
     * [isUnheardOnCurrentLora] rather than this flag: false alone does not mean the node became unreachable.
     */
    val heardOnCurrentLora: Boolean = true,
    val nodeStatus: String? = null,
    /** The transport mechanism this node was last heard over (see [MeshPacket.TransportMechanism]). */
    val lastTransport: Int = 0,
    /**
     * False once a different public key arrived for a node one is already stored for. The stored key stands; this
     * records the refusal. See [mismatchKey], which is what the UI asks.
     */
    val keyMatch: Boolean = true,
    /** The key a mismatch refused, kept so the warning can name it. Null whenever [keyMatch] is true. */
    val newPublicKey: ByteString? = null,
) {
    val capabilities: Capabilities by lazy { Capabilities(metadata?.firmware_version) }

    /**
     * True when the radio does not report having heard this node over RF on the LoRa configuration in force now, and it
     * is not an [viaMqtt] node.
     *
     * This is not a claim that the node was ever heard over RF. `heard_on_current_lora` is a single bool, and the radio
     * does not expose its "heard over RF at least once" bit separately, so a node heard under different settings and a
     * node never heard at all (one added as a shared contact, say) are indistinguishable here. Both read true. Callers
     * that must not act on the second case need another signal - the removal offer relies on favourites, which is what
     * firmware marks a contact.
     *
     * [viaMqtt] nodes are excluded because they arrive over the internet rather than over our own radio, so the radio
     * never marks them heard over RF and [heardOnCurrentLora] is false for them permanently - not because a setting
     * changed. Presenting those as unreachable would badge every node on an MQTT-uplinked mesh and offer it for
     * removal, and removing one is pointless because it returns on the next uplinked packet. UDP-bridged nodes are
     * excluded for the same reason: they reach us over the LAN, not our radio.
     */
    val isUnheardOnCurrentLora: Boolean
        get() = !heardOnCurrentLora && !viaMqtt && !isViaUdp

    val isViaUdp: Boolean
        get() =
            lastTransport == MeshPacket.TransportMechanism.TRANSPORT_MULTICAST_UDP.value ||
                lastTransport == MeshPacket.TransportMechanism.TRANSPORT_UNICAST_UDP.value

    val isOnline: Boolean
        get() = isOnline(onlineTimeThreshold())

    /** Injectable [threshold] keeps tests deterministic — the property getter re-reads the clock on every access. */
    internal fun isOnline(threshold: Int): Boolean = lastHeard > threshold

    val colors: Pair<Int, Int>
        get() = nodeColorsFromNum(num)

    val isUnknownUser
        get() = user.hw_model == HardwareModel.UNSET

    val hasPKC
        get() = (publicKey ?: user.public_key).size > 0

    /**
     * True when a different public key has arrived for this node than the one on file.
     *
     * Two shapes, because the app used to record a mismatch by overwriting the stored key with [ERROR_BYTE_STRING]. It
     * now keeps the key and clears [keyMatch] instead — firmware drops the NodeInfo outright rather than overwrite, so
     * destroying the trusted key handed any mesh or MQTT peer a way to break PKC direct messages to a contact. Rows
     * written before that change still carry the sentinel, so both still read as a mismatch.
     */
    val mismatchKey
        get() = !keyMatch || (publicKey ?: user.public_key) == ERROR_BYTE_STRING

    /**
     * True when the stored key and the refused [newPublicKey] both hash to [num]. Firmware 2.8+ derives the number as
     * crc32 of the key, and a key that hashes to a chosen number is cheap to find.
     */
    val isKeyCollision: Boolean
        get() {
            val refused = newPublicKey ?: return false
            val stored = publicKey ?: user.public_key
            return stored.size == PUBLIC_KEY_SIZE &&
                refused.size == PUBLIC_KEY_SIZE &&
                stored.crc32().toInt() == num &&
                refused.crc32().toInt() == num
        }

    /**
     * Last measured SNR in dB, or null when this node has no reading yet ([snr] still holds [SNR_UNSET]).
     *
     * Every read of [snr] should go through this: 0 dB is a real, good reading, and the raw sentinel rates as an
     * *excellent* signal if it reaches the preset-relative quality bands. Threshold comparisons such as `snr < 100f`
     * are not equivalent — they also discard any genuine reading at or above the threshold.
     */
    val snrOrNull: Float?
        get() = snr.takeIf { it != SNR_UNSET }

    /** Last measured RSSI in dBm, or null when this node has no reading yet. 0 dBm is a real reading. */
    val rssiOrNull: Int?
        get() = rssi.takeIf { it != RSSI_UNSET }

    val hasEnvironmentMetrics: Boolean
        get() = environmentMetrics != EnvironmentMetrics.Builder().build()

    val hasPowerMetrics: Boolean
        get() = powerMetrics != PowerMetrics.Builder().build()

    val hasAirQualityMetrics: Boolean
        get() = airQualityMetrics != AirQualityMetrics.Builder().build()

    val hasSoilWaterMetrics: Boolean
        get() = soilWaterMetrics != SoilWaterMetrics.Builder().build()

    val batteryLevel
        get() = deviceMetrics.battery_level

    val voltage
        get() = deviceMetrics.voltage

    val batteryStr
        get() = if ((batteryLevel ?: 0) in 1..100) "$batteryLevel%" else ""

    val latitude
        get() = (position.latitude_i ?: 0) * 1e-7

    val longitude
        get() = (position.longitude_i ?: 0) * 1e-7

    private fun hasValidPosition(): Boolean = PositionUtils.isValidPosition(latitude, longitude)

    val validPosition: Position?
        get() = position.takeIf { hasValidPosition() }

    // @return distance in meters to some other node (or null if unknown)
    fun distance(o: Node): Int? = when {
        validPosition == null || o.validPosition == null -> null
        else -> PositionUtils.distance(latitude, longitude, o.latitude, o.longitude).toInt()
    }

    // @return formatted distance string to another node, using the given display units
    fun distanceStr(o: Node, displayUnits: MeasurementSystem): String? = distance(o)?.toDistanceString(displayUnits)

    // @return bearing to the other position in degrees
    fun bearing(o: Node?): Int? = when {
        validPosition == null || o?.validPosition == null -> null
        else -> PositionUtils.bearing(latitude, longitude, o.latitude, o.longitude).toInt()
    }

    fun gpsString(): String = GPSFormat.toDec(latitude, longitude)

    private fun EnvironmentMetrics.getDisplayStrings(isFahrenheit: Boolean): List<String> {
        // These fields carry presence: `null` means "no sensor", so 0 °C / 0 V / 0 A / 0% are real readings and must
        // still render. Humidity keeps its zero-guard because 0% RH is not physically reachable.
        val temp = temperature?.let { MetricFormatter.temperature(it, isFahrenheit) }
        val humidity = if ((relative_humidity ?: 0f) != 0f) MetricFormatter.humidity(relative_humidity ?: 0f) else null
        val soilTemperatureStr = soil_temperature?.let { MetricFormatter.temperature(it, isFahrenheit) }
        val soilMoistureRange = 0..100
        val soilMoisture = soil_moisture?.takeIf { it in soilMoistureRange }?.let { MetricFormatter.percent(it) }
        val voltage = this.voltage?.let { MetricFormatter.voltage(it) }
        val current = current?.let { MetricFormatter.current(it) }
        val iaq = iaq?.let { "IAQ: $it" }

        return listOfNotNull(
            paxcounter.getDisplayString(),
            temp,
            humidity,
            soilTemperatureStr,
            soilMoisture,
            voltage,
            current,
            iaq,
        )
    }

    private fun Paxcount.getDisplayString() = "PAX: ${ble + wifi} (B:$ble/W:$wifi)".takeIf { ble != 0 || wifi != 0 }

    fun getTelemetryStrings(isFahrenheit: Boolean = false): List<String> =
        environmentMetrics.getDisplayStrings(isFahrenheit)

    companion object {
        private const val DEFAULT_ID_SUFFIX_LENGTH = 4
        private const val RELAY_NODE_SUFFIX_MASK = 0xFF

        /** Size (in bytes) of a Curve25519 public key as used by meshtastic firmware. */
        const val PUBLIC_KEY_SIZE: Int = 32

        /**
         * Sentinels stored when a node has no radio-metric reading. They exist because [snr]/[rssi] are not nullable
         * (the Room columns behind them are NOT NULL); resolve them with [snrOrNull]/[rssiOrNull] rather than comparing
         * against them at call sites.
         */
        const val SNR_UNSET: Float = Float.MAX_VALUE
        const val RSSI_UNSET: Int = Int.MAX_VALUE

        val ERROR_BYTE_STRING: ByteString = ByteArray(PUBLIC_KEY_SIZE) { 0 }.toByteString()

        fun getRelayNode(relayNodeId: Int, nodes: List<Node>, ourNodeNum: Int?): Node? {
            val relayNodeIdSuffix = relayNodeId and RELAY_NODE_SUFFIX_MASK

            // hopsAway is -1 when unknown, so it must rank after every known hop count, not before 0.
            return nodes
                .filter {
                    it.num != ourNodeNum &&
                        it.lastHeard != 0 &&
                        (it.num and RELAY_NODE_SUFFIX_MASK) == relayNodeIdSuffix
                }
                .minWithOrNull(
                    compareBy<Node> { if (it.hopsAway < 0) Int.MAX_VALUE else it.hopsAway }
                        .thenByDescending { it.lastHeard },
                )
        }

        /** Creates a fallback [Node] when the node is not found in the database. */
        fun createFallback(nodeNum: Int, fallbackNamePrefix: String): Node {
            val userId = NodeAddress.numToDefaultId(nodeNum)
            val safeUserId = userId.padStart(DEFAULT_ID_SUFFIX_LENGTH, '0').takeLast(DEFAULT_ID_SUFFIX_LENGTH)
            val longName = "$fallbackNamePrefix $safeUserId"
            val defaultUser =
                User.Builder()
                    .also { wb ->
                        wb.id = userId
                        wb.long_name = longName
                        wb.short_name = safeUserId
                        wb.hw_model = HardwareModel.UNSET
                    }
                    .build()
            return Node(num = nodeNum, user = defaultUser)
        }
    }
}

fun Config.DeviceConfig.Role?.isUnmessageableRole(): Boolean = this in
    listOf(
        Config.DeviceConfig.Role.REPEATER,
        Config.DeviceConfig.Role.ROUTER,
        Config.DeviceConfig.Role.ROUTER_LATE,
        Config.DeviceConfig.Role.SENSOR,
        Config.DeviceConfig.Role.TRACKER,
        Config.DeviceConfig.Role.TAK_TRACKER,
    )

/** True when the user has set a local display name for this node. */
val Node.hasDisplayName: Boolean
    get() = displayName.isNotBlank()

/** Local display name, never sent. Broadcast name for share and export is `user.long_name`. */
val Node.effectiveLongName: String
    get() = if (hasDisplayName) displayName else user.long_name

/** The broadcast long name while a display name hides it, else null. */
val Node.hiddenLongName: String?
    get() = user.long_name.takeIf { hasDisplayName && it.isNotBlank() }

/** Longest local display name in UTF-8 bytes. A cross-client limit shared with Apple, not the `User.long_name` cap. */
const val MAX_DISPLAY_NAME_BYTES = 36

/** Trims and clips [input] to [MAX_DISPLAY_NAME_BYTES]; blank input becomes the empty string, which means unset. */
fun normalizeDisplayName(input: String): String = input.trim().limitToBytes(MAX_DISPLAY_NAME_BYTES).trim()

/** Offset converting a negative [Node.num] into its unsigned 32-bit decimal representation. */
private const val UNSIGNED_INT_OFFSET = 4294967296L

private val Node.unsignedNum: Long
    get() = num.toLong().let { if (it < 0) it + UNSIGNED_INT_OFFSET else it }

/**
 * Matches node search text (long/short name, hex id, decimal id, status message) with Unicode-aware case folding.
 *
 * Must run in Kotlin, not SQL: SQLite's LIKE/UPPER/LOWER only case-fold ASCII a-z/A-Z, so a query like "kolså" can
 * never match a stored name of "KOLSÅS" via a SQL WHERE clause (#6750).
 */
fun Node.matchesSearch(filter: String): Boolean = filter.isBlank() ||
    user.long_name.contains(filter, ignoreCase = true) ||
    displayName.contains(filter, ignoreCase = true) ||
    user.short_name.contains(filter, ignoreCase = true) ||
    user.id.contains(filter, ignoreCase = true) ||
    nodeStatus?.contains(filter, ignoreCase = true) == true ||
    unsignedNum.toString().contains(filter, ignoreCase = true)
