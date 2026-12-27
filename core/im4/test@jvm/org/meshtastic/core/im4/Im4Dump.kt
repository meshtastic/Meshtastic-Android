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
package org.meshtastic.core.im4

/**
 * Speaks the protocol of `im4dump` in jp-bennett/im4, so its `cpp/tools/conformance.mjs` can check this decoder against
 * the reference corpus: one case per line on stdin, one JSON result per line on stdout.
 */
fun main(args: Array<String>) {
    val out = System.out.bufferedWriter()
    generateSequence(::readLine).forEach { line ->
        val fields = line.split(' ')
        val result =
            try {
                when (args.firstOrNull() ?: "doc") {
                    "doc" ->
                        """{"ok":true,"document":${json(DocumentDecoder(DocumentBits(hex(fields[0]))).decode())}}"""

                    "raster" -> raster(Im4Profile.entries[fields[0].toInt()], hex(fields[1]))

                    else -> text(fields[0].toInt(), hex(fields.getOrElse(1) { "" }))
                }
            } catch (e: Im4Exception) {
                val kind = if (e.unsupported) "unsupported" else "invalid"
                """{"ok":false,"kind":"$kind","message":${quote(e.reason)}}"""
            }
        out.appendLine(result)
    }
    out.flush()
}

private fun hex(text: String) = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

private fun raster(profile: Im4Profile, body: ByteArray): String {
    if (body.size < 3) invalid("Raster is too short")
    val image = RasterDecoder(RasterBits(body), profile).decode(body[0].toInt() shr 4 and 15)
    val pixels = image.pixels.joinToString(",")
    return """{"ok":true,"width":${image.width},"height":${image.height},"pixels":[$pixels],""" +
        """"transparent":${image.transparent}}"""
}

private fun text(length: Int, bytes: ByteArray): String {
    val bits = BooleanArray(length) { bytes[it / 8].toInt() shr (7 - it % 8) and 1 == 1 }
    return """{"ok":true,"text":${quote(TextDecoder(bits).decode())}}"""
}

private fun quote(text: String) = buildString {
    append('"')
    for (c in text) {
        when {
            c == '"' || c == '\\' -> append('\\').append(c)
            c < ' ' -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
            else -> append(c)
        }
    }
    append('"')
}

private fun json(d: Im4Document): String {
    val mode = if (d.figures.any { it is Im4Figure.Raster }) "mixed" else "vector"
    val profile = d.profile.name.replaceFirstChar { it.lowercase() }
    return """{"mode":"$mode","width":${d.width},"height":${d.height},"profile":"$profile","palette":${d.palette},""" +
        """"background":${d.background},"initialStyle":${json(d.initialStyle)},"figures":${json(d.figures)}}"""
}

private fun json(figures: List<Im4Figure>): String = figures.joinToString(",", "[", "]") { json(it) }

private fun json(p: Im4Point) = "[${p.x},${p.y}]"

private fun json(s: Im4Style) = """{"fill":${s.fill},"stroke":${s.stroke},"strokeWidth":${s.strokeWidth}}"""

private fun json(f: Im4Figure): String {
    val fields =
        when (f) {
            is Im4Figure.Dot -> """"type":"dot","point":${json(f.point)}"""

            is Im4Figure.Line -> """"type":"line","start":${json(f.start)},"end":${json(f.end)}"""

            is Im4Figure.Area ->
                """"type":"${if (f.ellipse) "ellipse" else "rect"}","first":${json(f.first)},""" +
                    """"second":${json(f.second)},"third":${json(f.third)}"""

            is Im4Figure.Path ->
                """"type":"path","points":${f.points.joinToString(",", "[", "]") { json(it) }},"closed":${f.closed}"""

            is Im4Figure.Wave ->
                """"type":"wave","start":${json(f.start)},"end":${json(f.end)},""" +
                    """"depth":${f.depth},"closed":${f.closed}"""

            is Im4Figure.Text ->
                """"type":"text","origin":${json(f.origin)},"width":${f.width},"fontSize":${f.fontSize},""" +
                    """"align":"${f.align.name.lowercase()}","text":${quote(f.text)}""" +
                    if (f.font == Im4Font()) {
                        ""
                    } else {
                        ""","font":{"family":"${f.font.family.name.lowercase()}","bold":${f.font.bold},""" +
                            """"italic":${f.font.italic}}"""
                    }

            is Im4Figure.Raster ->
                """"type":"raster","x":${f.x},"y":${f.y},"width":${f.width},"height":${f.height},""" +
                    """"pixels":[${f.pixels.joinToString(",")}],"transparent":${f.transparent}"""

            is Im4Figure.Group -> """"type":"group","figures":${json(f.figures)}"""
        }
    return "{" + fields + (if (f is Im4Figure.Styled) ""","style":${json(f.style)}""" else "") + "}"
}
