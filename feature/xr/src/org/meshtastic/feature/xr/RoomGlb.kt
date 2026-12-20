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
package org.meshtastic.feature.xr

import org.meshtastic.feature.map.terrain.spatial.SpatialUnits.XYZ
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** An image carried inside a glb, with its MIME type. */
internal class GlbImage(val bytes: ByteArray, val mimeType: String)

/** How a room model's surface is drawn. */
internal class RoomMaterial(
    val base: GlbImage? = null,
    val emissive: GlbImage? = null,
    val unlit: Boolean = false,
    val blend: Boolean = false,
    val roughness: Float = 1f,
)

/**
 * [mesh] as a binary glTF for the cinema rooms' scene content: vertex colors times an optional [RoomMaterial.base]
 * texture, an optional emissive texture, lit by the room's IBL unless unlit, alpha-blended from the base when asked.
 */
internal fun roomGlb(mesh: TerrainMeshData, material: RoomMaterial = RoomMaterial()): ByteArray {
    val count = mesh.vertexCount
    val bin = ByteArrayOutputStream()
    val views = ArrayList<String>()
    fun view(bytes: ByteArray, target: Int?): Int {
        val offset = bin.size()
        bin.write(bytes)
        repeat((ALIGN - bytes.size % ALIGN) % ALIGN) { bin.write(0) }
        val bound = target?.let { ""","target":$it""" }.orEmpty()
        views += """{"buffer":0,"byteOffset":$offset,"byteLength":${bytes.size}$bound}"""
        return views.size - 1
    }
    view(floats(mesh.positions), ARRAY_BUFFER)
    view(floats(mesh.normals), ARRAY_BUFFER)
    view(ByteArray(count * RGBA) { (mesh.colors[it].coerceIn(0f, 1f) * BYTE_MAX).roundToInt().toByte() }, ARRAY_BUFFER)
    view(floats(mesh.uvs), ARRAY_BUFFER)
    val indices = ByteBuffer.allocate(mesh.indices.size * Int.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
    mesh.indices.forEach { indices.putInt(it) }
    view(indices.array(), ELEMENT_ARRAY_BUFFER)
    val images = listOfNotNull(material.base, material.emissive)
    val imageViews = images.map { view(it.bytes, null) }
    val json =
        """{"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0]}],"nodes":[{"mesh":0}],""" +
            """"meshes":[{"primitives":[{"attributes":{"POSITION":0,"NORMAL":1,"COLOR_0":2,"TEXCOORD_0":3},""" +
            """"indices":4,"material":0}]}],"materials":[${materialJson(material)}],""" +
            (if (material.unlit) """"extensionsUsed":["KHR_materials_unlit"],""" else "") +
            textureJson(images, imageViews) +
            """"accessors":[${accessorJson(mesh)}],""" +
            """"bufferViews":[${views.joinToString(",")}],"buffers":[{"byteLength":${bin.size()}}]}"""
    return pack(json, bin.toByteArray())
}

private fun materialJson(material: RoomMaterial): String {
    val base = if (material.base != null) """"baseColorTexture":{"index":0},""" else ""
    val emissiveIndex = if (material.base != null) 1 else 0
    val emissive =
        material.emissive?.let { """"emissiveTexture":{"index":$emissiveIndex},"emissiveFactor":[1,1,1],""" }.orEmpty()
    val alpha = if (material.blend) """"alphaMode":"BLEND",""" else ""
    val unlit = if (material.unlit) """"extensions":{"KHR_materials_unlit":{}},""" else ""
    return """{"pbrMetallicRoughness":{$base"metallicFactor":0,"roughnessFactor":${material.roughness}},""" +
        """$emissive$alpha$unlit"doubleSided":false}"""
}

private fun textureJson(images: List<GlbImage>, views: List<Int>): String {
    if (images.isEmpty()) return ""
    val textures = images.indices.joinToString(",") { """{"sampler":0,"source":$it}""" }
    val sources =
        images.indices.joinToString(",") { """{"bufferView":${views[it]},"mimeType":"${images[it].mimeType}"}""" }
    return """"textures":[$textures],"images":[$sources],""" +
        """"samplers":[{"magFilter":9729,"minFilter":9987,"wrapS":10497,"wrapT":33071}],"""
}

private fun accessorJson(mesh: TerrainMeshData): String {
    val count = mesh.vertexCount
    val low = FloatArray(XYZ) { Float.MAX_VALUE }
    val high = FloatArray(XYZ) { -Float.MAX_VALUE }
    for (i in 0 until count * XYZ) {
        low[i % XYZ] = minOf(low[i % XYZ], mesh.positions[i])
        high[i % XYZ] = maxOf(high[i % XYZ], mesh.positions[i])
    }
    return """{"bufferView":0,"componentType":5126,"count":$count,"type":"VEC3",""" +
        """"min":[${low.joinToString(",")}],"max":[${high.joinToString(",")}]},""" +
        """{"bufferView":1,"componentType":5126,"count":$count,"type":"VEC3"},""" +
        """{"bufferView":2,"componentType":5121,"normalized":true,"count":$count,"type":"VEC4"},""" +
        """{"bufferView":3,"componentType":5126,"count":$count,"type":"VEC2"},""" +
        """{"bufferView":4,"componentType":5125,"count":${mesh.indices.size},"type":"SCALAR"}"""
}

private fun floats(values: FloatArray): ByteArray {
    val buffer = ByteBuffer.allocate(values.size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
    values.forEach { buffer.putFloat(it) }
    return buffer.array()
}

private fun pack(json: String, bin: ByteArray): ByteArray {
    val jsonBytes = json.toByteArray().let { it + ByteArray((ALIGN - it.size % ALIGN) % ALIGN) { SPACE } }
    val total = HEADER_BYTES + CHUNK_HEADER_BYTES + jsonBytes.size + CHUNK_HEADER_BYTES + bin.size
    val out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
    out.putInt(GLB_MAGIC).putInt(2).putInt(total)
    out.putInt(jsonBytes.size).putInt(JSON_CHUNK).put(jsonBytes)
    out.putInt(bin.size).putInt(BIN_CHUNK).put(bin)
    return out.array()
}

private const val ALIGN = 4
private const val RGBA = 4
private const val BYTE_MAX = 255f
private const val ARRAY_BUFFER = 34962
private const val ELEMENT_ARRAY_BUFFER = 34963
private const val HEADER_BYTES = 12
private const val CHUNK_HEADER_BYTES = 8
private const val GLB_MAGIC = 0x46546C67
private const val JSON_CHUNK = 0x4E4F534A
private const val BIN_CHUNK = 0x004E4942
private const val SPACE: Byte = 0x20
