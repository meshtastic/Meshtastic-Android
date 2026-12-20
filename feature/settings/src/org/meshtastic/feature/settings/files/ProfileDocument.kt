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
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.model.util.getChannelUrl
import org.meshtastic.core.model.util.toChannelReplacementPlan
import org.meshtastic.core.model.util.toChannelSet
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.ChannelSetSerializer
import org.meshtastic.proto.DeviceProfile
import org.meshtastic.proto.DeviceProfileSerializer

internal const val MAX_PROFILE_BYTES = 64 * 1024
private const val CHANNELS = "channelUrl"
private const val MAX_CHANNELS = 8

/**
 * A .cfg is a binary DeviceProfile. Use the pinned serializers' names and descriptors for the in-memory form only,
 * including fields omitted from the wire because they have default values. Expand the channel URL so channel settings
 * can be edited without handling a URL containing keys.
 */
internal class ProfileDocument private constructor(private val source: DeviceProfile, val initial: JsonObject) {
    companion object {
        fun empty(): ProfileDocument = ProfileDocument(DeviceProfile.Builder().build(), JsonObject(emptyMap()))

        fun open(profile: DeviceProfile): ProfileDocument {
            val fields = Json.encodeToJsonElement(DeviceProfileSerializer, profile).jsonObject
            require(fields.isNotEmpty())
            // The form cannot represent unknown fields or newer enum values. Never silently strip them.
            check(Json.decodeFromJsonElement(DeviceProfileSerializer, fields) == profile)
            val url = profile.channel_url ?: return ProfileDocument(profile, fields)
            val channels = CommonUri.parse(url).toChannelSet()
            val expanded = Json.encodeToJsonElement(ChannelSetSerializer, channels)
            check(Json.decodeFromJsonElement(ChannelSetSerializer, expanded) == channels)
            return ProfileDocument(profile, JsonObject(fields + (CHANNELS to expanded)))
        }
    }

    fun profile(draft: JsonObject): DeviceProfile {
        val fields = JsonObject(draft - CHANNELS)
        val edited = Json.decodeFromJsonElement(DeviceProfileSerializer, fields)
        val channelFields = draft[CHANNELS] ?: return edited
        val channels = Json.decodeFromJsonElement(ChannelSetSerializer, channelFields)
        // The installer gives the URL's LoRa section priority. Keep its copy in sync when the
        // radio section changes, unless the user specifically edited the URL's LoRa settings.
        val synced = channels.withRadioSettings(edited, initial[CHANNELS])
        val url =
            if (channelFields == initial[CHANNELS] && synced == channels) {
                source.channel_url
            } else {
                synced.getChannelUrl().toString()
            }
        return edited.newBuilder().also { it.channel_url = url }.build()
    }

    private fun ChannelSet.withRadioSettings(edited: DeviceProfile, original: JsonElement?): ChannelSet {
        val lora = edited.config?.lora
        val old = original?.let { Json.decodeFromJsonElement(ChannelSetSerializer, it) }
        return if (lora != source.config?.lora && lora_config != null && lora_config == old?.lora_config) {
            newBuilder().also { it.lora_config = lora }.build()
        } else {
            this
        }
    }

    fun encode(draft: JsonObject): ByteArray {
        require(draft.isNotEmpty())
        val edited = profile(draft)
        edited.channel_url?.let { url ->
            val channels = CommonUri.parse(url).toChannelSet()
            require(channels.settings.size in 1..MAX_CHANNELS)
            channels.toChannelReplacementPlan(emptyList(), edited.config?.lora, requirePrimary = true)
        }
        return edited.encode().also { require(it.size in 1..MAX_PROFILE_BYTES) }
    }
}

/** A path uses serializer element names for messages and decimal indices for repeated fields. */
internal class ProfileField(
    val path: List<String> = emptyList(),
    val type: SerialDescriptor = DeviceProfileSerializer.descriptor,
    val value: JsonElement? = null,
) {
    val name: String
        get() = path.lastOrNull().orEmpty()

    val isList: Boolean
        get() = type.kind == StructureKind.LIST

    val isGroup: Boolean
        get() = type.kind == StructureKind.CLASS || isList

    val text: String
        get() = (value as? JsonPrimitive)?.content.orEmpty()

    fun children(): List<ProfileField> = if (isList) {
        val array = value as? JsonArray
        // The extra item is the insert row. Opening it alone does not add anything.
        val size = array?.size ?: 0
        val count = if (size < (maxItems ?: Int.MAX_VALUE)) size + 1 else size
        List(count) { index ->
            ProfileField(path + index.toString(), type.getElementDescriptor(0), array?.getOrNull(index))
        }
    } else {
        List(type.elementsCount) { index ->
            val key = type.getElementName(index)
            val descriptor =
                if (key == CHANNELS) ChannelSetSerializer.descriptor else type.getElementDescriptor(index)
            ProfileField(path + key, descriptor, value?.jsonObject?.get(key))
        }
    }

    fun parse(input: String): JsonPrimitive = when (type.kind) {
        PrimitiveKind.STRING -> JsonPrimitive(input)
        PrimitiveKind.BOOLEAN -> JsonPrimitive(input.toBooleanStrict())
        PrimitiveKind.FLOAT -> JsonPrimitive(input.toFloat().also { require(it.isFinite()) })
        PrimitiveKind.DOUBLE -> JsonPrimitive(input.toDouble().also { require(it.isFinite()) })
        else -> JsonPrimitive(input.toLong())
    }
}

/** Rebuild only the edited branch. Clearing the last value removes its empty section. */
internal fun JsonObject.changed(path: List<String>, replacement: JsonElement?): JsonObject {
    fun update(node: JsonElement?, depth: Int): JsonElement? {
        if (depth == path.size) return replacement
        val key = path[depth]
        val index = key.toIntOrNull()
        return if (index != null) {
            val items = (node as? JsonArray).orEmpty().toMutableList()
            val child = update(items.getOrNull(index), depth + 1)
            when {
                child == null -> items.removeAt(index)
                index == items.size -> items.add(child)
                else -> items[index] = child
            }
            JsonArray(items).takeIf { it.isNotEmpty() }
        } else {
            val fields = node?.jsonObject.orEmpty().toMutableMap()
            val child = update(fields[key], depth + 1)
            if (child == null) fields.remove(key) else fields[key] = child
            JsonObject(fields).takeIf { it.isNotEmpty() }
        }
    }
    return update(this, 0)?.jsonObject ?: JsonObject(emptyMap())
}
