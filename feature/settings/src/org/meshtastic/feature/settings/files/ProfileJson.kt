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
package org.meshtastic.feature.settings.files

import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.meshtastic.core.model.profileEnumValues

// Allow for field names, indentation, escaped strings and Base64 in addition to the radio payload.
internal const val MAX_JSON_BYTES = 512 * 1024
private val format = Json { prettyPrint = true }

/** The generated serializers omit proto3 defaults even with encodeDefaults. Walk their schema instead. */
internal fun JsonObject.toProfileJson(): ByteArray {
    val complete = ProfileField(value = this).expanded()
    val text = format.encodeToString(JsonElement.serializer(), complete) + "\n"
    return text.encodeToByteArray().also { if (it.size > MAX_JSON_BYTES) throw ProfileTooLargeException() }
}

private val ProfileField.jsonName: String
    get() = if (name == "channelUrl") "channels" else name

private fun ProfileField.expanded(): JsonElement = when {
    isList -> JsonArray(children().filter { it.value != null }.map { it.expanded() })

    isGroup ->
        buildJsonObject {
            for (child in children()) {
                val item =
                    when {
                        child.isGroup && !child.isList -> child.expanded()
                        value == null -> JsonNull
                        child.isList -> child.expanded()
                        child.value != null -> child.value
                        else -> child.defaultValue()
                    }
                put(child.jsonName, item)
            }
        }

    else -> requireNotNull(value)
}

// Optional scalars distinguish an absent value from an explicit zero, false or empty string.
private fun ProfileField.defaultValue(): JsonPrimitive = when {
    path.size == 1 -> JsonNull

    path.first() == "fixedPosition" && name in optionalPositionFields -> JsonNull

    "meshBeacon" in path && name in optionalBeaconFields -> JsonNull

    type.kind == PrimitiveKind.BOOLEAN -> JsonPrimitive(false)

    type.kind == PrimitiveKind.FLOAT -> JsonPrimitive(0f)

    type.serialName == "meshtastic.uint64" -> JsonPrimitive("0")

    type.kind == PrimitiveKind.STRING ->
        JsonPrimitive(profileEnumValues(type.serialName).firstOrNull()?.name.orEmpty())

    else -> JsonPrimitive(0)
}

private val optionalPositionFields =
    setOf(
        "latitudeI",
        "longitudeI",
        "altitude",
        "altitudeGeoidalSeparation",
        "altitudeHae",
        "groundSpeed",
        "groundTrack",
    )
private val optionalBeaconFields =
    setOf(
        "broadcastOfferFrequencySlot",
        "broadcastOfferPreset",
        "channelIndex",
        "frequencySlot",
        "preset",
    )

internal fun readProfileJson(text: String): JsonObject {
    val fields = ProfileField().readObject(format.parseToJsonElement(text).jsonObject)
    require(fields.isNotEmpty())
    return fields
}

/** Drop null fields and empty groups so reopening a partial profile preserves which sections were absent. */
private fun ProfileField.readObject(input: JsonObject): JsonObject = buildJsonObject {
    val schema = children().associateBy { it.jsonName }
    for ((key, item) in input) {
        val child = requireNotNull(schema[key])
        if (item == JsonNull) continue
        val field = child.readValue(item)
        if (field !is JsonObject || field.isNotEmpty()) put(child.name, field)
    }
}

private fun ProfileField.readValue(input: JsonElement): JsonElement = when {
    isList -> {
        val items = input.jsonArray
        require(items.size <= (maxItems ?: MAX_PROFILE_BYTES))
        JsonArray(
            items.mapIndexed { index, item ->
                ProfileField(path + index.toString(), type.getElementDescriptor(0)).readValue(item)
            },
        )
    }

    isGroup -> readObject(input.jsonObject)

    else -> {
        val primitive = input.jsonPrimitive
        require(primitive != JsonNull && primitive.isString == (type.kind == PrimitiveKind.STRING))
        val text = if (name == "fixedPin") primitive.content.padStart(PIN_DIGITS, '0') else primitive.content
        if (primitive == defaultValue()) primitive else validatedValue(text)
    }
}
