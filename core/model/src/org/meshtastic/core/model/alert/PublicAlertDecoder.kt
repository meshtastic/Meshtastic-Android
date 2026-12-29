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

package org.meshtastic.core.model.alert

import okio.Buffer
import okio.ByteString
import kotlin.math.abs
import kotlin.math.pow

/** The port that carries public alerts, radar maps and map requests. */
const val WEATHER_AND_ALERTS_PORT = 14

/**
 * Decodes one `WeatherAndAlerts` payload by hand. Null for a map layer or request, and for any damaged payload. The
 * generated protobuf class replaces this decoder once the draft message is published.
 */
fun decodePublicAlert(payload: ByteString): PublicAlert? = try {
    decodeEnvelope(ProtoReader(Buffer().write(payload)))
} catch (ignored: DamagedAlert) {
    null
}

private fun damagedIf(damaged: Boolean) {
    if (damaged) throw DamagedAlert()
}

private const val WIRE_VARINT = 0
private const val WIRE_FIXED64 = 1
private const val WIRE_LENGTH = 2
private const val WIRE_FIXED32 = 5
private const val WIRE_BITS = 3
private const val WIRE_MASK = 7L
private const val MAX_FIELD_NUMBER = 0x1FFFFFFFL
private const val VARINT_PAYLOAD_MASK = 0x7F
private const val VARINT_CONTINUE_BIT = 0x80
private const val VARINT_SHIFT_STEP = 7
private const val VARINT_MAX_SHIFT = 63
private const val BYTE_MASK = 0xFF
private const val FIXED32_BYTES = 4L
private const val FIXED64_BYTES = 8L
private const val UINT32_MASK = 0xFFFFFFFFL
private const val DEFAULT_DECIMALS = 7L
private const val MAX_DECIMALS = 9L
private const val MAX_VERTICES = 64
private const val MAX_REGION_CODES = 32
private const val MIN_DAMAGED_VERTICES = 1
private const val MAX_DAMAGED_VERTICES = 2
private const val MAX_LATITUDE = 90.0
private const val MAX_LONGITUDE = 180.0
private const val AREA_NONE = 0L
private const val AREA_APPROXIMATE = 2L
private const val ID_SENDER = 0L
private const val MAX_INT_LONG = 2147483647L

/** Thrown inside the decoder only; never reaches a caller. */
private class DamagedAlert : Exception()

private object Envelope {
    const val ALERT = 1
    const val MAP_LAYER = 2
    const val MAP_LAYER_REQUEST = 3
}

private object AlertField {
    const val ALERT_ID = 1
    const val REVISION = 2
    const val STATUS = 3
    const val CANCELLED = 4
    const val EVENT_CODE = 5
    const val EVENT_SCHEME = 6
    const val SEVERITY = 7
    const val ISSUED = 8
    const val EXPIRES_AFTER = 9
    const val AREA_SOURCE = 10
    const val DECIMALS = 11
    const val LAT = 12
    const val LON = 13
    const val REGION_SCHEME = 14
    const val REGION_CODES = 15
    const val AREA_DESCRIPTION = 16
    const val EVENT_TEXT = 17
    const val LANGUAGE = 18
    const val URGENCY = 19
    const val CERTAINTY = 20
    const val SOURCE = 21
    const val TEXT_ID = 22
    const val ID_SOURCE = 23
    const val MAX_WIND_GUST = 24
    const val MAX_HAIL = 25
    const val TORNADO = 26
    const val DAMAGE = 27
    const val TEXT = 28
}

/** Wire values of the severity enum, which runs the other way from [AlertSeverity]. */
private object WireSeverity {
    const val EXTREME = 1L
    const val SEVERE = 2L
    const val MODERATE = 3L
    const val MINOR = 4L
}

private class ProtoReader(private val source: Buffer) {
    fun hasMore(): Boolean = !source.exhausted()

    /** The field number (0 when it is too large to be real) and the wire type. */
    fun key(): Pair<Int, Int> {
        val raw = varint()
        val number = raw ushr WIRE_BITS
        val field = if (number > MAX_FIELD_NUMBER) 0 else number.toInt()
        return field to (raw and WIRE_MASK).toInt()
    }

    fun varint(): Long {
        var result = 0L
        var shift = 0
        while (shift <= VARINT_MAX_SHIFT) {
            val byte = nextByte()
            result = result or ((byte and VARINT_PAYLOAD_MASK).toLong() shl shift)
            if ((byte and VARINT_CONTINUE_BIT) == 0) return result
            shift += VARINT_SHIFT_STEP
        }
        throw DamagedAlert()
    }

    fun fixed32(): Long {
        if (source.size < FIXED32_BYTES) throw DamagedAlert()
        return source.readIntLe().toLong() and UINT32_MASK
    }

    fun bytes(): ByteString = source.readByteString(length())

    fun text(): String = source.readUtf8(length())

    /** Reads a sint32 value, packed or not, into [into]. */
    fun sintField(wire: Int, into: MutableList<Long>) {
        when (wire) {
            WIRE_VARINT -> into += varint().unZigZag()

            WIRE_LENGTH -> {
                val packed = ProtoReader(Buffer().write(bytes()))
                while (packed.hasMore()) into += packed.varint().unZigZag()
            }

            else -> throw DamagedAlert()
        }
    }

    fun skip(wire: Int) {
        when (wire) {
            WIRE_VARINT -> varint()
            WIRE_FIXED64 -> skipBytes(FIXED64_BYTES)
            WIRE_LENGTH -> skipBytes(length())
            WIRE_FIXED32 -> skipBytes(FIXED32_BYTES)
            else -> throw DamagedAlert()
        }
    }

    private fun nextByte(): Int {
        if (source.exhausted()) throw DamagedAlert()
        return source.readByte().toInt() and BYTE_MASK
    }

    private fun length(): Long {
        val n = varint()
        if (n < 0 || n > source.size) throw DamagedAlert()
        return n
    }

    private fun skipBytes(n: Long) {
        if (n > source.size) throw DamagedAlert()
        source.skip(n)
    }
}

private fun Long.unZigZag(): Long = (this ushr 1) xor -(this and 1L)

private fun requireWire(actual: Int, expected: Int) {
    if (actual != expected) throw DamagedAlert()
}

private fun ProtoReader.varintField(wire: Int): Long {
    requireWire(wire, WIRE_VARINT)
    return varint()
}

private fun ProtoReader.uint32Field(wire: Int): Long = varintField(wire) and UINT32_MASK

private fun ProtoReader.fixedField(wire: Int): Long {
    requireWire(wire, WIRE_FIXED32)
    return fixed32()
}

private fun ProtoReader.textField(wire: Int): String {
    requireWire(wire, WIRE_LENGTH)
    return text()
}

private fun decodeEnvelope(reader: ProtoReader): PublicAlert? {
    var alert: PublicAlert? = null
    while (reader.hasMore()) {
        val (field, wire) = reader.key()
        when (field) {
            Envelope.ALERT -> {
                requireWire(wire, WIRE_LENGTH)
                alert = decodeAlert(reader.bytes())
            }

            Envelope.MAP_LAYER,
            Envelope.MAP_LAYER_REQUEST,
            -> return null

            else -> reader.skip(wire)
        }
    }
    return alert
}

private fun decodeAlert(bytes: ByteString): PublicAlert {
    val reader = ProtoReader(Buffer().write(bytes))
    val fields = AlertFields()
    while (reader.hasMore()) {
        val (field, wire) = reader.key()
        fields.readField(reader, field, wire)
    }
    return fields.toAlert()
}

/** The fields of one PublicAlert as they came off the wire, before the enums and the polygon are resolved. */
private class AlertFields {
    var alertId = 0
    var revision = 0L
    var status = 0L
    var cancelled = false
    var eventCode = ""
    var eventScheme = ""
    var severity = 0L
    var issued = 0L
    var expiresAfter = 0L
    var areaSource = AREA_NONE
    var decimals = 0L
    val lat = mutableListOf<Long>()
    val lon = mutableListOf<Long>()
    var regionScheme = ""
    val regionCodes = mutableListOf<String>()
    var areaDescription = ""
    var eventText = ""
    var language = ""
    var urgency = 0L
    var certainty = 0L
    var source = ""
    var textId = 0
    var idSource = ID_SENDER
    var maxWindGust = 0L
    var maxHail = 0L
    var tornado = 0L
    var damage = 0L
    var text = ""

    fun readField(reader: ProtoReader, field: Int, wire: Int) {
        when (field) {
            AlertField.ALERT_ID -> alertId = reader.fixedField(wire).toInt()
            AlertField.REVISION -> revision = reader.uint32Field(wire)
            AlertField.STATUS -> status = reader.varintField(wire)
            AlertField.CANCELLED -> cancelled = reader.varintField(wire) != 0L
            AlertField.EVENT_CODE -> eventCode = reader.textField(wire)
            AlertField.EVENT_SCHEME -> eventScheme = reader.textField(wire)
            AlertField.SEVERITY -> severity = reader.varintField(wire)
            AlertField.ISSUED -> issued = reader.fixedField(wire)
            AlertField.EXPIRES_AFTER -> expiresAfter = reader.uint32Field(wire)
            AlertField.AREA_SOURCE -> areaSource = reader.varintField(wire)
            AlertField.DECIMALS -> decimals = reader.uint32Field(wire)
            AlertField.LAT -> reader.sintField(wire, lat)
            AlertField.LON -> reader.sintField(wire, lon)
            AlertField.REGION_SCHEME -> regionScheme = reader.textField(wire)
            AlertField.REGION_CODES -> regionCodes += reader.textField(wire)
            AlertField.AREA_DESCRIPTION -> areaDescription = reader.textField(wire)
            AlertField.EVENT_TEXT -> eventText = reader.textField(wire)
            AlertField.LANGUAGE -> language = reader.textField(wire)
            AlertField.URGENCY -> urgency = reader.varintField(wire)
            AlertField.CERTAINTY -> certainty = reader.varintField(wire)
            AlertField.SOURCE -> source = reader.textField(wire)
            AlertField.TEXT_ID -> textId = reader.fixedField(wire).toInt()
            AlertField.ID_SOURCE -> idSource = reader.varintField(wire)
            AlertField.MAX_WIND_GUST -> maxWindGust = reader.uint32Field(wire)
            AlertField.MAX_HAIL -> maxHail = reader.uint32Field(wire)
            AlertField.TORNADO -> tornado = reader.varintField(wire)
            AlertField.DAMAGE -> damage = reader.varintField(wire)
            AlertField.TEXT -> text = reader.textField(wire)
            else -> reader.skip(wire)
        }
    }

    fun toAlert(): PublicAlert {
        damagedIf(alertId == 0 && revision == 0L)
        val digits = if (decimals == 0L) DEFAULT_DECIMALS else decimals
        damagedIf(digits > MAX_DECIMALS)
        damagedIf(regionCodes.size > MAX_REGION_CODES)
        return PublicAlert(
            alertId = alertId,
            revision = revision,
            status = AlertStatus.entries.at(status, AlertStatus.Unspecified),
            cancelled = cancelled,
            eventCode = eventCode,
            eventScheme = eventScheme,
            severity = severityOf(severity),
            urgency = AlertUrgency.entries.at(urgency, AlertUrgency.Unknown),
            certainty = AlertCertainty.entries.at(certainty, AlertCertainty.Unknown),
            issued = issued,
            expiresAfter = expiresAfter,
            area =
            AlertArea(
                polygon = polygon(digits.toInt()),
                approximate = areaSource == AREA_APPROXIMATE,
                regionScheme = regionScheme,
                regionCodes = regionCodes.toList(),
                description = areaDescription,
            ),
            eventText = eventText,
            text = text,
            language = language,
            source = source,
            hasIssuerId = idSource != ID_SENDER,
            textId = textId,
            maxWindGustKmh = maxWindGust.clampInt(),
            maxHailSizeMm = maxHail.clampInt(),
            tornado = TornadoDetection.entries.at(tornado, TornadoDetection.Unspecified),
            damageThreat = DamageThreat.entries.at(damage, DamageThreat.Unspecified),
        )
    }

    /** Vertices are deltas from the previous one, in 10^-digits degrees. No area means no polygon to check. */
    private fun polygon(digits: Int): List<AlertPoint> {
        if (areaSource == AREA_NONE) return emptyList()
        damagedIf(lat.size != lon.size || lat.size in MIN_DAMAGED_VERTICES..MAX_DAMAGED_VERTICES)
        damagedIf(lat.size > MAX_VERTICES)
        val scale = 10.0.pow(digits)
        var latitude = 0L
        var longitude = 0L
        val points =
            lat.indices.map { i ->
                latitude += lat[i]
                longitude += lon[i]
                AlertPoint(latitude / scale, longitude / scale)
            }
        damagedIf(points.any { abs(it.latitude) > MAX_LATITUDE || abs(it.longitude) > MAX_LONGITUDE })
        return points
    }
}

/** Enums are sent in the same order as the Kotlin ones, so the wire value is the index. Unknown values fall back. */
private fun <T> List<T>.at(raw: Long, fallback: T): T = if (raw < 0 || raw >= size) fallback else this[raw.toInt()]

private fun severityOf(raw: Long): AlertSeverity = when (raw) {
    WireSeverity.EXTREME -> AlertSeverity.Extreme
    WireSeverity.SEVERE -> AlertSeverity.Severe
    WireSeverity.MODERATE -> AlertSeverity.Moderate
    WireSeverity.MINOR -> AlertSeverity.Minor
    else -> AlertSeverity.Unknown
}

private fun Long.clampInt(): Int = coerceAtMost(MAX_INT_LONG).toInt()
