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
package org.meshtastic.feature.node.showcase

import org.meshtastic.core.model.DeviceHardware
import kotlin.math.max

/** The makers the showcase shows, front of the room first. [tag] is the hardware list's tag for the maker. */
enum class ShowcaseVendor(val tag: String, val brandName: String, val table: ShowcaseAnchor) {
    RAK("RAK", "RAKwireless", ShowcaseAnchor.TABLE_1),
    MUZI("muzi", "muzi works", ShowcaseAnchor.TABLE_1),
    SEEED("Seeed", "Seeed Studio", ShowcaseAnchor.TABLE_2),
    ELECROW("Elecrow", "Elecrow", ShowcaseAnchor.TABLE_3),
    HELTEC("Heltec", "Heltec", ShowcaseAnchor.TABLE_4),
    LILYGO("LilyGo", "LILYGO", ShowcaseAnchor.TABLE_5),
    ;

    /** The run of table this maker's models stand along. Makers that share a table stand one after the other. */
    val row: ShowcaseDisplayRow
        get() = ShowcaseDisplayRow(table)

    companion object {
        private val NAME_PREFIXES =
            listOf(
                RAK to listOf("rak"),
                ELECROW to listOf("thinknode", "crowpanel"),
                SEEED to listOf("seeed", "wio", "tracker-t1000"),
                MUZI to listOf("muzi"),
                HELTEC to listOf("heltec"),
                LILYGO to listOf("lilygo", "t-", "tbeam", "tlora", "tdeck", "t5s3", "techo", "mini-epaper"),
            )

        /** The vendor from a hardware record's [tags], or from the model's name when untagged. */
        fun from(tags: List<String>, modelName: String): ShowcaseVendor? {
            val name = modelName.lowercase()
            return tags.firstNotNullOfOrNull { tag -> entries.firstOrNull { it.tag.equals(tag, ignoreCase = true) } }
                ?: NAME_PREFIXES.firstOrNull { (_, prefixes) -> prefixes.any(name::startsWith) }?.first
        }
    }
}

/** One model on a display table: an example of a device, not a node on the mesh. */
data class ShowcaseItem(
    /** The model's file name without extension, the same as its image's. */
    val id: String,
    val vendor: ShowcaseVendor,
    /** The devices drawn with this model, such as a board sold bare and in a kit. */
    val deviceNames: List<String>,
    /** Their firmware targets. */
    val targets: List<String>,
    /** What tells this model apart from others drawn for the same devices; null when it is the only one. */
    val variant: String? = null,
) {
    val title: String
        get() = (deviceNames.firstOrNull() ?: id).let { name -> variant?.let { "$name ($it)" } ?: name }

    /** The title without the maker in front, for a card that names the maker above it. */
    val nameWithoutMaker: String
        get() {
            val prefix = vendor.tag + " "
            val hasPrefix = title.length > prefix.length && title.startsWith(prefix, ignoreCase = true)
            return if (hasPrefix) title.drop(prefix.length) else title
        }

    /** The name `DeviceModelRepository` fetches this model by. */
    val modelFile: String
        get() = "$id.glb"
}

/** Which models stand on the tables, from the app's hardware list and the models the flasher serves. */
object ShowcaseCatalog {
    private const val SUPPORT_LEVEL_DISCONTINUED = 0
    private const val SUPPORT_LEVEL_LEGACY = 3

    /** Legacy and discontinued devices are left off the tables; a missing or newer support level stays on. */
    private val DeviceHardware.isShowcased: Boolean
        get() = supportLevel != SUPPORT_LEVEL_LEGACY && supportLevel != SUPPORT_LEVEL_DISCONTINUED

    private val DeviceHardware.targetKey: String?
        get() = platformioTarget.lowercase().ifEmpty { null }

    private fun String.stem(): String = substringBeforeLast('.')

    /**
     * The model names worth asking the flasher for: each showcased device's images and its firmware target, for the
     * makers the showcase shows. Lowercase, as the flasher names its models.
     */
    fun modelCandidates(hardware: List<DeviceHardware>): Set<String> = hardware
        .filter { it.isShowcased }
        .flatMap { device ->
            (device.images.orEmpty().map { it.stem() } + listOfNotNull(device.targetKey)).filter {
                ShowcaseVendor.from(device.tags.orEmpty(), it) != null
            }
        }
        .mapTo(mutableSetOf()) { it.lowercase() }

    /**
     * The [models] there are, matched to [hardware]. A device uses a model named after its firmware target, or else one
     * that is among its images. Models no showcased device uses and models from other makers are left out. Sorted by
     * vendor, then title.
     */
    fun items(models: Set<String>, hardware: List<DeviceHardware>): List<ShowcaseItem> {
        val shown = hardware.filter { it.isShowcased }
        val modelKeys = models.mapTo(mutableSetOf()) { it.lowercase() }
        val ownModels = shown.mapNotNullTo(mutableSetOf()) { device -> device.targetKey?.takeIf { it in modelKeys } }
        val items = models.mapNotNull { model -> item(model, devicesFor(model, shown, modelKeys, ownModels)) }
        return withVariants(items)
            .sortedWith(
                compareBy<ShowcaseItem> { it.vendor }
                    .thenComparator { a, b -> naturalCompare(a.title, b.title) }
                    .thenBy { it.id },
            )
    }

    // A device with a model of its own isn't listed under another device's model it shares an image with, but is
    // under its own variants, which no device is named after.
    private fun devicesFor(
        model: String,
        shown: List<DeviceHardware>,
        modelKeys: Set<String>,
        ownModels: Set<String>,
    ): List<DeviceHardware> {
        val key = model.lowercase()
        return shown.filter { device ->
            val target = device.targetKey
            when {
                target == key -> true
                target != null && target in modelKeys && key in ownModels -> false
                else -> device.images.orEmpty().any { it.stem() == model }
            }
        }
    }

    private fun item(model: String, devices: List<DeviceHardware>): ShowcaseItem? {
        val key = model.lowercase()
        val vendor = devices.firstNotNullOfOrNull { ShowcaseVendor.from(it.tags.orEmpty(), model) }
        val ordered = devices.sortedWith(compareBy({ it.targetKey != key }, { it.displayName }))
        return vendor?.let {
            ShowcaseItem(
                id = model,
                vendor = it,
                deviceNames = ordered.map { device -> device.displayName }.filter(String::isNotEmpty).distinct(),
                targets =
                ordered.map { device -> device.platformioTarget }.filter(String::isNotEmpty).distinct().sorted(),
            )
        }
    }

    private fun withVariants(items: List<ShowcaseItem>): List<ShowcaseItem> = items
        .groupBy { it.deviceNames }
        .values
        .flatMap { group ->
            if (group.size > 1) {
                group.zip(variants(group.map { it.id })) { item, variant -> item.copy(variant = variant) }
            } else {
                group
            }
        }

    /**
     * What follows the words the [names] share: "crowpanel_2_4" and "crowpanel_2_8" give "2.4" and "2.8"; "rak4631" and
     * "rak4631_case" give null and "case".
     */
    fun variants(names: List<String>): List<String?> {
        val words = names.map { name -> name.split('_', '-').filter(String::isNotEmpty) }
        val first = words.firstOrNull().orEmpty()
        // Only words with letters are shared; a size like "2_4" stays whole.
        val shared =
            first.indices.firstOrNull { index ->
                first[index].none(Char::isLetter) || words.any { it.getOrNull(index) != first[index] }
            } ?: first.size
        return words.map { name ->
            val rest = name.drop(shared)
            val separator = if (rest.all { word -> word.all(Char::isDigit) }) "." else " "
            rest.joinToString(separator).ifEmpty { null }
        }
    }

    /** Orders text the way a file browser does: case ignored, and runs of digits by their value. */
    internal fun naturalCompare(a: String, b: String): Int {
        var i = 0
        var j = 0
        var result = 0
        while (result == 0 && i < a.length && j < b.length) {
            if (a[i].isDigit() && b[j].isDigit()) {
                val left = a.digitsFrom(i)
                val right = b.digitsFrom(j)
                result = compareValuesBy(left.trimStart('0'), right.trimStart('0'), { it.length }, { it })
                i += left.length
                j += right.length
            } else {
                result = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
                i++
                j++
            }
        }
        return if (result != 0) result else (a.length - i).compareTo(b.length - j)
    }

    private fun String.digitsFrom(start: Int): String = substring(start).takeWhile(Char::isDigit)
}

/**
 * A run of a display table that one maker's models stand along, in the table's own space: [depthOffset] toward the
 * viewer from the table's middle, [height] above its top, and [length] of table centered at [centerX].
 */
data class ShowcaseDisplayRow(
    val table: ShowcaseAnchor,
    val depthOffset: Float = 0f,
    val height: Float = 0f,
    val length: Float = ShowcaseRoomGeometry.TABLE_LENGTH,
    val centerX: Float = 0f,
) {
    /** Where things of [widths] stand along this row of the table at [tablePose], in the room. */
    fun place(tablePose: ShowcasePose, widths: List<Float>): List<ShowcaseVec3> =
        ShowcaseRowPacking.centers(widths, length).map { x ->
            tablePose.toRoom(ShowcaseVec3(centerX + x, height, depthOffset))
        }
}

/** Spreads a row's models along it: the space left over is shared out evenly, between the models and at both ends. */
object ShowcaseRowPacking {
    /**
     * The center of each model along a row of [length], measured from the row's middle. Models wider than the row touch
     * and run past its ends, centered.
     */
    fun centers(widths: List<Float>, length: Float): List<Float> {
        val total = widths.sum()
        val gap = max(0f, (length - total) / (widths.size + 1))
        var x = -(total + gap * (widths.size - 1)) / 2
        return widths.map { width -> (x + width / 2).also { x += width + gap } }
    }
}
