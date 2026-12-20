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
@file:OptIn(ExperimentalSerializationApi::class)

package org.meshtastic.feature.map.terrain.vector

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoIntegerType
import kotlinx.serialization.protobuf.ProtoNumber
import kotlinx.serialization.protobuf.ProtoType

/**
 * The Mapbox Vector Tile schema (mapbox/vector-tile-spec, v2.1) — the format every layer of a Protomaps PMTiles basemap
 * is stored in. Decoded with `kotlinx-serialization-protobuf` against hand-written `@Serializable` classes rather than
 * a generated or vendored parser: the schema is nine fields across four small messages and has been stable since 2015,
 * and this keeps the offline-map feature off an unpublished dependency (the natural Java vector-tile parsers on GitHub
 * — e.g. ElectronicChartCentre/java-vector-tile — never shipped to Maven Central; JitPack would be the only way to pull
 * them in, which is a supply-chain trade this feature doesn't need to make for a ~60-line schema). Field numbers below
 * are copied verbatim from https://github.com/mapbox/vector-tile-spec/blob/master/2.1/vector_tile.proto.
 */
@Serializable
data class VectorTile(@ProtoNumber(TILE_LAYERS) val layers: List<Layer> = emptyList()) {

    @Serializable
    data class Layer(
        @ProtoNumber(LAYER_NAME) val name: String = "",
        @ProtoNumber(LAYER_FEATURES) val features: List<Feature> = emptyList(),
        @ProtoNumber(LAYER_KEYS) val keys: List<String> = emptyList(),
        @ProtoNumber(LAYER_VALUES) val values: List<Value> = emptyList(),
        @ProtoNumber(LAYER_EXTENT) val extent: Int = DEFAULT_EXTENT,
        @ProtoNumber(LAYER_VERSION) val version: Int = 1,
    )

    @Serializable
    data class Feature(
        @ProtoNumber(FEATURE_ID) val id: Long? = null,
        @ProtoNumber(FEATURE_TAGS) val tags: List<Int> = emptyList(),
        @ProtoNumber(FEATURE_TYPE) val type: Int = GEOM_UNKNOWN,
        @ProtoNumber(FEATURE_GEOMETRY) val geometry: List<Int> = emptyList(),
    ) {
        /** Resolves the `tags` key/value index pairs against the owning [layer]'s tables. */
        fun properties(layer: Layer): Map<String, Any> = buildMap {
            tags
                .chunked(2)
                .filter { it.size == 2 }
                .forEach { (keyIndex, valueIndex) ->
                    val key = layer.keys.getOrNull(keyIndex)
                    val value = layer.values.getOrNull(valueIndex)?.toAny()
                    if (key != null && value != null) put(key, value)
                }
        }
    }

    /** Exactly one field is set in a valid tile. */
    @Serializable
    data class Value(
        @ProtoNumber(VALUE_STRING) val stringValue: String? = null,
        @ProtoNumber(VALUE_FLOAT) val floatValue: Float? = null,
        @ProtoNumber(VALUE_DOUBLE) val doubleValue: Double? = null,
        @ProtoNumber(VALUE_INT) val intValue: Long? = null,
        @ProtoNumber(VALUE_UINT) val uintValue: Long? = null,
        @ProtoNumber(VALUE_SINT) @ProtoType(ProtoIntegerType.SIGNED) val sintValue: Long? = null,
        @ProtoNumber(VALUE_BOOL) val boolValue: Boolean? = null,
    ) {
        /** The set field as a String, Float, Double, Long or Boolean. */
        fun toAny(): Any? = stringValue ?: doubleValue ?: floatValue ?: intValue ?: uintValue ?: sintValue ?: boolValue
    }

    companion object {
        const val DEFAULT_EXTENT = 4096
        const val GEOM_UNKNOWN = 0
        const val GEOM_POINT = 1
        const val GEOM_LINESTRING = 2
        const val GEOM_POLYGON = 3
    }
}

private const val TILE_LAYERS = 3
private const val LAYER_NAME = 1
private const val LAYER_FEATURES = 2
private const val LAYER_KEYS = 3
private const val LAYER_VALUES = 4
private const val LAYER_EXTENT = 5
private const val LAYER_VERSION = 15
private const val FEATURE_ID = 1
private const val FEATURE_TAGS = 2
private const val FEATURE_TYPE = 3
private const val FEATURE_GEOMETRY = 4
private const val VALUE_STRING = 1
private const val VALUE_FLOAT = 2
private const val VALUE_DOUBLE = 3
private const val VALUE_INT = 4
private const val VALUE_UINT = 5
private const val VALUE_SINT = 6
private const val VALUE_BOOL = 7
