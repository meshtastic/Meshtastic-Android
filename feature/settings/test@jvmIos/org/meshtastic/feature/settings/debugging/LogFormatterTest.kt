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
package org.meshtastic.feature.settings.debugging

import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import org.meshtastic.proto.AdminMessage
import org.meshtastic.proto.BluetoothConnectionStatus
import org.meshtastic.proto.ClientNotification
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceUIConfig
import org.meshtastic.proto.KeyVerificationAdmin
import org.meshtastic.proto.KeyVerificationNumberInform
import org.meshtastic.proto.LockdownAuth
import org.meshtastic.proto.ModuleConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LogFormatterTest {

    /** A 32-byte channel PSK as it appears in hex inside a serialised AdminMessage. */
    private val pskHex = "c9ee13385d82a7ccf1163b6085aacff4193e6388add2f71c41668bb0d5fa1f44"

    private fun log(logMessage: String, decodedPayload: String? = null) = DebugViewModel.UiMeshLog(
        uuid = "1",
        messageType = "Admin",
        formattedReceivedDate = "2026-03-25",
        logMessage = logMessage,
        decodedPayload = decodedPayload,
    )

    private fun export(vararg logs: DebugViewModel.UiMeshLog): String =
        StringBuilder().also { formatLogsTo(it, logs.toList()) }.toString()

    private fun assertRedactedAcrossSurfaces(line: String, expected: String) {
        assertEquals(expected, sanitizeForExport(line))
        assertEquals("2026-03-25 [Admin]\n$expected\n", export(log(line)))
        assertEquals(expected, formatLogEntryForCopy(log(line)))
        assertEquals(
            "\n===== App Logcat =====\n$expected\n",
            StringBuilder().also { appendLogcat(it, line) }.toString(),
        )
        assertEquals(expected, LogcatCapture.plain(line).displayText)
    }

    /**
     * An okio rendering of an 83-byte synthetic serialised AdminMessage: 8 proto header bytes, the channel PSK, then 43
     * filler bytes, so okio renders `[size=83 hex=<first 64 bytes>…]` with the key inside the rendered prefix.
     */
    private fun sizedPayloadRendering(): String = (
        // proto header bytes, then the PSK, then filler bytes 0x00..0x2a
        "1a3f080112391220" +
            pskHex +
            "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f202122232425262728292a"
        )
        .decodeHex()
        .toString()
        .also { rendering ->
            assertTrue(rendering.startsWith("[size=83 hex=1a3f080112391220$pskHex"), rendering)
            assertTrue(rendering.endsWith("…]"), rendering)
        }

    @Test
    fun `export suppresses payload hex in okio's truncated form`() {
        // okio renders a ByteString longer than 64 bytes as `[size=N hex=<first 64 bytes>…]`, NOT `[hex=..]`. A real
        // set_channel / get_channel_response AdminMessage exceeds 64 bytes and the PSK lands inside that prefix, so
        // this is the shape that actually carries the key on the export path.
        val result = export(log("Data{portnum=ADMIN_APP, payload=[size=75 hex=1a3f080112391220$pskHex…]}"))

        assertFalse(result.contains(pskHex), "the channel key must not survive export in the truncated form")
        assertTrue(result.contains("payload=<suppressed>"))
        assertTrue(result.contains("portnum=ADMIN_APP"), "surrounding structure is kept")
    }

    @Test
    fun `export suppresses payload hex regardless of the byte count`() {
        // Guard the boundary between okio's two binary renderings rather than one example length.
        listOf(
            "payload=[hex=$pskHex]",
            "payload=[size=32 hex=$pskHex]",
            "payload=[size=140 hex=$pskHex…]",
            "payload=[size=1024 hex=$pskHex…]",
        )
            .forEach { field ->
                val result = export(log("Data{portnum=ADMIN_APP, $field, want_response=true}"))
                assertFalse(result.contains(pskHex), "key survived export for '$field'")
                assertTrue(result.contains("want_response=true"), "later fields preserved for '$field'")
            }
    }

    @Test
    fun `a streamed export matches the list export`() = runTest {
        val first = log("Data{payload=[size=75 hex=1a3f080112391220$pskHex…]}")
        val second = log("second", decodedPayload = "psk=[hex=$pskHex]")
        val sink = Buffer()

        sink.writeLogs(flowOf(first, second))

        assertEquals(export(first, second), sink.readUtf8())
    }

    @Test
    fun `an export that stops early keeps its entries and says so`() = runTest {
        val sink = Buffer()

        assertFails {
            sink.writeLogs(
                flow {
                    emit(log("newest"))
                    error("database closed")
                },
            )
        }

        assertEquals(export(log("newest")) + EXPORT_CUT_SHORT, sink.readUtf8())
    }

    @Test
    fun `export suppresses a cut payload hex field through the end of the line`() {
        // A capture whose writer is killed mid-line (timeout, torn-down pipe) or whose log entry hit the logger's
        // per-entry payload cap exports the field without its closing bracket; the digits are still key material.
        listOf(
            "payload=[hex=$pskHex" to "payload=<suppressed>",
            "payload: [size=75 hex=1a3f080112391220$pskHex" to "payload:<suppressed>",
            "payload=[size=75 hex=1a3f08" to "payload=<suppressed>",
            "payload=[size=75 hex=" to "payload=<suppressed>",
            "payload=[size=75 hex=$pskHex…" to "payload=<suppressed>",
        )
            .forEach { (field, suppressed) ->
                assertEquals(
                    "2026-03-25 [Admin]\nData{portnum=ADMIN_APP, $suppressed\n",
                    export(log("Data{portnum=ADMIN_APP, $field")),
                    "the cut field exports as exactly its suppressed form for '$field'",
                )
            }
    }

    @Test
    fun `export suppresses a payload hex field byte-truncated inside the ellipsis`() {
        // The capture's byte-level caps (a killed writer, the logger's per-entry payload cap) can cut the line
        // inside the ellipsis' three UTF-8 bytes, and the capture's reader decodes the incomplete sequence into one
        // replacement character, so the fragment ends `hex=<digits>` + U+FFFD with neither ellipsis nor bracket.
        // Every byte prefix from `hex=` through the closing bracket must be suppressed: no key digit may survive.
        val rendering = sizedPayloadRendering()
        val line = "Data{portnum=ADMIN_APP, payload=$rendering, want_response=true"
        val bytes = line.encodeToByteArray()
        val hexStart = line.indexOf("hex=")
        val digitsStart = hexStart + "hex=".length
        val close = bytes.indexOf(']'.code.toByte())

        // The sweep runs over exact byte cut points: every index is a byte offset into `bytes`, and the closing
        // bracket's own byte index is read from the bytes, which the ellipsis' three bytes push past its character
        // index in `line`.
        var replacementCuts = 0
        for (cut in hexStart..close + 1) {
            val decoded = bytes.decodeToString(0, cut)
            if (decoded.endsWith('\uFFFD')) replacementCuts++
            val result = export(log(decoded))
            assertFalse(result.contains(pskHex), "the key survived byte cut $cut ('…${decoded.takeLast(12)}')")
            val keyDigitsKept = (cut - digitsStart - "1a3f080112391220".length).coerceIn(0, pskHex.length)
            if (keyDigitsKept > 0) {
                assertFalse(
                    result.contains(pskHex.substring(0, keyDigitsKept)),
                    "a $keyDigitsKept-digit key prefix survived byte cut $cut",
                )
                assertTrue(result.contains("payload=<suppressed>"), "byte cut $cut was not suppressed")
            }
            assertTrue(result.contains("portnum=ADMIN_APP"), "preceding structure lost at byte cut $cut")
        }

        // Exactly the two cuts inside the ellipsis' own bytes decode to a replacement character: the shape this
        // regression exists for.
        assertEquals(2, replacementCuts)
        assertEquals(
            "2026-03-25 [Admin]\nData{portnum=ADMIN_APP, payload=<suppressed>, want_response=true\n",
            export(log(line)),
        )
    }

    @Test
    fun `export suppresses every byte cut of an unsized payload hex field`() {
        // The same sweep without the size prefix: okio renders no ellipsis there, every cut is pure ASCII, and the
        // digits run uninterrupted to the bracket. Odd-digit cuts and the empty cut are part of the sweep.
        val line = "Data{portnum=ADMIN_APP, payload=[hex=$pskHex], want_response=true"
        val bytes = line.encodeToByteArray()
        val hexStart = line.indexOf("hex=")
        val digitsStart = hexStart + "hex=".length
        val close = line.indexOf(']', digitsStart)

        for (cut in hexStart..close + 1) {
            val decoded = bytes.decodeToString(0, cut)
            assertFalse(decoded.endsWith('\uFFFD'), "an unsized rendering carries no multibyte character (cut $cut)")
            val result = export(log(decoded))
            assertFalse(result.contains(pskHex), "the key survived byte cut $cut")
            val keyDigitsKept = (cut - digitsStart).coerceIn(0, pskHex.length)
            if (keyDigitsKept > 0) {
                assertFalse(
                    result.contains(pskHex.substring(0, keyDigitsKept)),
                    "a $keyDigitsKept-digit key prefix survived byte cut $cut",
                )
                assertTrue(result.contains("payload=<suppressed>"), "byte cut $cut was not suppressed")
            }
            assertTrue(result.contains("portnum=ADMIN_APP"), "preceding structure lost at byte cut $cut")
        }

        val full = export(log(line))
        assertTrue(full.contains("payload=<suppressed>, want_response=true"), full)
    }

    @Test
    fun `export suppresses a replacement-terminated cut field after a colon separator`() {
        val line = "D/Mesh: Data{payload: ${sizedPayloadRendering()} want_response=true"
        val cut = line.indexOf('…') + 1 // the ellipsis is the line's first multibyte character
        val decoded = line.encodeToByteArray().decodeToString(0, cut)
        assertTrue(decoded.endsWith('\uFFFD'), decoded.takeLast(12))

        val result = export(log(decoded))
        assertFalse(result.contains(pskHex))
        assertTrue(result.contains("payload:<suppressed>"), "the field's own separator is kept")
        assertTrue(result.contains("D/Mesh: Data{"), "preceding structure kept")
    }

    @Test
    fun `export suppresses a second cut payload field and keeps the closed field's text`() {
        val line = "Data{payload=[hex=00ab] name=X, payload=${sizedPayloadRendering()} name=Y"
        val cut = line.indexOf('…') + 1
        val decoded = line.encodeToByteArray().decodeToString(0, cut)
        assertTrue(decoded.endsWith('\uFFFD'), decoded.takeLast(12))

        assertEquals(
            "2026-03-25 [Admin]\nData{payload=<suppressed> name=X, payload=<suppressed>\n",
            export(log(decoded)),
        )
    }

    @Test
    fun `appendLogcat suppresses a replacement-terminated cut field across a crlf boundary`() {
        // The logger's per-entry payload cap truncates an entry at a byte count and logcat's newline follows, so
        // the decoded replacement character sits at the end of a line with further lines behind it.
        val text =
            "06-26 10:00:00.000  1234  1234 D Mesh: closed payload=[hex=$pskHex] kept\r\n" +
                "06-26 10:00:01.000  1234  1234 D Mesh: cut payload=${sizedPayloadRendering()}"
        val cut = text.indexOf('…') + 1
        val decoded = text.encodeToByteArray().decodeToString(0, cut)
        assertTrue(decoded.endsWith('\uFFFD'), decoded.takeLast(12))

        val out = StringBuilder()
        appendLogcat(out, decoded)

        val result = out.toString()
        assertTrue(result.contains("closed payload=<suppressed> kept\n"), "the closed field keeps its trailing text")
        assertTrue(result.contains("cut payload=<suppressed>\n"), "the cut line is suppressed and newline-terminated")
        assertFalse(result.contains(pskHex))
    }

    @Test
    fun `a replacement character away from the end of an unfinished field is not a rendering`() {
        // A decoder emits at most one replacement character per cut, and only at the cut: away from the end of an
        // unfinished field it is ordinary malformed text, and the line must keep it rather than gain a suppression.
        listOf(
            "Data{payload=[hex=zz\uFFFD",
            "Data{payload=[hex=abc\uFFFDdef",
            "Data{payload=[hex=abc\uFFFD]",
            "Data{payload=[hex=abc\uFFFD\uFFFD",
        )
            .forEach { fragment -> assertEquals(fragment, sanitizeForExport(fragment), fragment) }
    }

    @Test
    fun `a closed payload hex field keeps the text after it`() {
        // The end-of-line fallback must not swallow a well-formed field's trailing diagnostics.
        val result = export(log("Data{portnum=ADMIN_APP, payload=[hex=$pskHex] want_response=true}"))
        assertTrue(result.contains("payload=<suppressed> want_response=true"))
        assertFalse(result.contains(pskHex))
    }

    @Test
    fun `appendLogcat suppresses a cut payload fragment and keeps neighbouring lines`() {
        // The shape a real capture exports: a complete entry, the marker line, a complete entry, then a final
        // fragment the killed writer never terminated. Every line still leaves the app newline-terminated.
        val out = StringBuilder()
        appendLogcat(
            out,
            "06-26 10:00:00.000  1234  1234 D Mesh: complete entry before the marker\n" +
                "logcat capture failed: pid=42: logcat did not finish; its 5s wait expired or was interrupted, " +
                "and termination was requested\n" +
                "06-26 10:00:01.000  1234  1234 D Mesh: Data{portnum=ADMIN_APP, payload=[hex=$pskHex], name=X}\n" +
                "06-26 10:00:02.000  1234  1234 D Mesh: Data{portnum=ADMIN_APP, payload=[hex=$pskHex",
        )

        val result = out.toString()
        assertTrue(result.contains("===== App Logcat ====="))
        assertTrue(result.contains("complete entry before the marker"), "the line before the marker is preserved")
        assertTrue(result.contains("logcat capture failed: pid=42"), "the marker line is preserved")
        assertTrue(result.contains("payload=<suppressed>, name=X"), "the closed field keeps its trailing field")
        assertTrue(result.contains("payload=<suppressed>"), "the cut final fragment is suppressed")
        assertFalse(result.contains(pskHex))
        assertTrue(result.endsWith("\n"), "the export stays newline-terminated")
    }

    @Test
    fun `the per-entry copy action suppresses a cut payload hex field`() {
        val copied = formatLogEntryForCopy(log("Data{portnum=ADMIN_APP, payload=[size=75 hex=1a3f080112391220$pskHex"))
        assertFalse(copied.contains(pskHex))
        assertFalse(copied.contains("1a3f08"))
        assertTrue(copied.contains("payload=<suppressed>"))
    }

    @Test
    fun `a malformed payload field without hex digits is left alone`() {
        // The suppression is anchored: without hex digits and without the line's end there is no cut rendering,
        // and the line must not be rewritten into a plausible-looking suppressed field.
        val line = "Data{portnum=ADMIN_APP, payload=[hex=zz text}"
        assertEquals(line, sanitizeForExport(line))
    }

    @Test
    fun `appendLogcat keeps crlf neighbours as separate lines around a cut field`() {
        // The sanitiser splits on CR, LF and CRLF before matching, so a cut field's suppression stops at its own
        // line's end and the neighbouring lines cross no boundary.
        val out = StringBuilder()
        appendLogcat(
            out,
            "06-26 10:00:00.000  1234  1234 D Mesh: closed field payload=[hex=$pskHex] kept\r\n" +
                "06-26 10:00:01.000  1234  1234 D Mesh: cut field payload=[hex=$pskHex",
        )

        assertEquals(
            "\n===== App Logcat =====\n" +
                "06-26 10:00:00.000  1234  1234 D Mesh: closed field payload=<suppressed> kept\n" +
                "06-26 10:00:01.000  1234  1234 D Mesh: cut field payload=<suppressed>\n",
            out.toString(),
        )
    }

    @Test
    fun `the per-entry copy path sanitises embedded multiline content line by line`() {
        val copied =
            formatLogEntryForCopy(
                log("Data{payload=[hex=$pskHex] name=X\nData{payload=[hex=$pskHex"),
            )
        assertEquals("Data{payload=<suppressed> name=X\nData{payload=<suppressed>", copied)
    }

    @Test
    fun `the per-entry copy action is sanitised like the export`() {
        // The copy button sits next to the export and its output gets pasted into the same public issue trackers, so it
        // must not be a way around the redaction. Binds the real code path, not just the helper.
        val copied =
            formatLogEntryForCopy(
                log(
                    logMessage = "Data{portnum=ADMIN_APP, payload=[size=75 hex=1a3f080112391220$pskHex…]}",
                    decodedPayload = "settings=ChannelSettings{psk=[hex=$pskHex], name=LongFast}",
                ),
            )

        assertFalse(copied.contains(pskHex), "the channel key must not reach the clipboard")
        assertTrue(copied.contains("payload=<suppressed>"))
        assertTrue(copied.contains("psk=<redacted>"))
        assertTrue(copied.contains("name=LongFast"), "non-sensitive fields are kept")
    }

    @Test
    fun `structured psk redaction covers okio's long and short forms`() {
        listOf("psk=[hex=$pskHex]", "psk=[size=140 hex=$pskHex…]").forEach { field ->
            val result = export(log("AdminMessage", decodedPayload = "settings=ChannelSettings{$field, name=X}"))
            assertFalse(result.contains(pskHex), "key survived for '$field'")
            assertTrue(result.contains("name=X"))
        }
    }

    @Test
    fun `formatLogsTo starts each entry on a new line and ends with a newline`() {
        val result = export(log("first"), log("second", decodedPayload = "decoded"), log("third"))

        assertEquals(3, result.lines().count { it == "2026-03-25 [Admin]" }, result)
        assertTrue(result.endsWith("\n"))
        assertTrue(result.contains("first\n2026-03-25 [Admin]\nsecond"), result)
        assertTrue(
            result.contains("second\n\nDecoded Payload:\n{\ndecoded\n}\n\n2026-03-25 [Admin]\nthird\n"),
            result,
        )
    }

    @Test
    fun `formatLogsTo formats and redacts correctly`() {
        val logs =
            listOf(
                DebugViewModel.UiMeshLog(
                    uuid = "1",
                    messageType = "Packet",
                    formattedReceivedDate = "2026-03-25",
                    logMessage = "Hello",
                    decodedPayload = "session_passkey: secret\nother: value",
                ),
            )
        val out = StringBuilder()
        formatLogsTo(out, logs)

        val result = out.toString()
        assertTrue(result.contains("2026-03-25 [Packet]"))
        assertTrue(result.contains("Hello"))
        assertTrue(result.contains("session_passkey:<redacted>"))
        assertTrue(result.contains("other: value"))
    }

    @Test
    fun `export redacts the real proto equals-and-hex payload format`() {
        // Matches what the decoded payload actually looks like (proto toString uses '=' and '[hex=..]').
        val logs =
            listOf(
                DebugViewModel.UiMeshLog(
                    uuid = "1",
                    messageType = "Admin",
                    formattedReceivedDate = "2026-03-25",
                    logMessage = "AdminMessage",
                    decodedPayload = "session_passkey=[hex=dd8042fa0cfd7d17], region=US",
                ),
            )
        val out = StringBuilder()
        formatLogsTo(out, logs)

        val result = out.toString()
        assertFalse(result.contains("dd8042fa0cfd7d17"), "the hex secret must not survive export")
        assertTrue(result.contains("session_passkey=<redacted>"))
        assertTrue(result.contains("region=US"), "non-sensitive fields are kept")
    }

    @Test
    fun `appendLogcat redacts sensitive keys and keeps other lines`() {
        val out = StringBuilder()
        appendLogcat(out, "I/foo: hello world\nD/bar: private_key: deadbeef")

        val result = out.toString()
        assertTrue(result.contains("App Logcat"))
        assertTrue(result.contains("I/foo: hello world"))
        assertTrue(result.contains("private_key:<redacted>"))
    }

    private val privateKeyHex = "0f1e2d3c4b5a69788796a5b4c3d2e1f00f1e2d3c4b5a69788796a5b4c3d2e1f0"
    private val adminKeyOneHex = "a1a2a3a4a5a6a7a8a1a2a3a4a5a6a7a8a1a2a3a4a5a6a7a8a1a2a3a4a5a6a7a8"
    private val adminKeyTwoHex = "b1b2b3b4b5b6b7b8b1b2b3b4b5b6b7b8b1b2b3b4b5b6b7b8b1b2b3b4b5b6b7b8"
    private val publicKeyHex = "c1c2c3c4c5c6c7c8c1c2c3c4c5c6c7c8c1c2c3c4c5c6c7c8c1c2c3c4c5c6c7c8"

    private fun rendered(message: Any): String = sanitizeForExport(message.toString())

    private fun security(block: (Config.SecurityConfig.Builder) -> Unit): Config =
        Config.Builder().also { it.security = Config.SecurityConfig.Builder().also(block).build() }.build()

    @Test
    fun `security config keys are redacted and the public key and neighbors survive`() {
        val result =
            rendered(
                security {
                    it.public_key = publicKeyHex.decodeHex()
                    it.private_key = privateKeyHex.decodeHex()
                    it.admin_key = listOf(adminKeyOneHex.decodeHex(), adminKeyTwoHex.decodeHex())
                    it.serial_enabled = true
                },
            )

        listOf(privateKeyHex, adminKeyOneHex, adminKeyTwoHex).forEach { assertFalse(result.contains(it), it) }
        assertTrue(result.contains(publicKeyHex), "public keys are not secret")
        assertTrue(result.contains("serial_enabled=true"), "the field after the redacted list is kept")
    }

    @Test
    fun `a string credential in the last field keeps the closing brace`() {
        // No generated message ends in a string credential, so this is Wire's `name=value` shape written by hand.
        val result = sanitizeForExport("NetworkConfig{wifi_ssid=home, wifi_psk=last field pw}")

        assertTrue(result.endsWith("wifi_ssid=home, wifi_psk=<redacted>}"), result)
    }

    @Test
    fun `a bytes list is redacted whole and the next field survives`() {
        val result =
            rendered(security { it.admin_key = listOf(adminKeyOneHex.decodeHex(), adminKeyTwoHex.decodeHex()) })

        assertFalse(result.contains(adminKeyOneHex))
        assertFalse(result.contains(adminKeyTwoHex))
        assertTrue(result.contains("admin_key=<redacted>, is_managed=false"), result)
    }

    @Test
    fun `a cut admin key list redacts the rest of its line`() {
        // A capture's writer can be killed mid-list, leaving it without its outer closing bracket. The closed-list
        // shape then fails to parse and the single-value fallback ends at the first comma or inner bracket — every
        // rendering behind that point is still key material, so the line's remainder is redacted to its end.
        listOf(
            "admin_key=[[$adminKeyOneHex], [hex=$adminKeyTwoHex",
            "admin_key=[[$adminKeyOneHex], [hex=$adminKeyTwoHex]",
            "admin_key=[[$adminKeyOneHex], [text=channel secret]",
            "admin_key=[[$adminKeyOneHex], [text=a]b], [hex=$adminKeyTwoHex",
        )
            .forEach { field ->
                val result = sanitizeForExport("02-13 10:00:00.123  4321  4321 W Sec: $field")
                assertFalse(result.contains(adminKeyOneHex), "key survived for cut list '$field'")
                assertFalse(result.contains(adminKeyTwoHex), "second key survived for cut list '$field'")
                assertFalse(result.contains("secret"), "text key survived for cut list '$field'")
                assertTrue(result.contains("admin_key=<redacted>"), "field name kept for cut list '$field'")
            }
    }

    @Test
    fun `a closed hex admin key list keeps its suffix while text-containing and cut ones do not`() {
        val closed =
            sanitizeForExport(
                "02-13 10:00:00.123  4321  4321 W Sec: " +
                    "admin_key=[[$adminKeyOneHex], [hex=$adminKeyTwoHex]] is_managed=false",
            )
        assertFalse(closed.contains(adminKeyOneHex))
        assertFalse(closed.contains(adminKeyTwoHex))
        assertTrue(closed.contains("admin_key=<redacted> is_managed=false"), closed)

        // A nested list holding a text rendering is ambiguous: okio leaves `]` unescaped in text, so a closed-looking
        // `[text=channel secret]` cannot be told apart from a cut rendering continuing behind a fake close. The
        // closed-list shape is reserved for complete hex renderings, so this list redacts to its physical line's end.
        val mixed =
            sanitizeForExport(
                "02-13 10:00:00.123  4321  4321 W Sec: " +
                    "admin_key=[[$adminKeyOneHex], [text=channel secret]] is_managed=false",
            )
        assertFalse(mixed.contains(adminKeyOneHex))
        assertFalse(mixed.contains("secret"))
        assertFalse(mixed.contains("is_managed"), mixed)
        assertTrue(mixed.endsWith("admin_key=<redacted>"), mixed)
    }

    @Test
    fun `a mixed admin key list with a text rendering redacts through the end of the line`() {
        // okio leaves `]` unescaped in text renderings, so a hex-first list containing one cannot close safely:
        // `[[hex=..], [text=a]]b]]` is indistinguishable from a list cut mid-text. Only complete hex renderings may
        // close a list; this shape and its fake comma, brace and field suffixes all redact to the line's end.
        listOf(
            "admin_key=[[hex=$adminKeyOneHex], [text=a]]b]]",
            "admin_key=[[hex=$adminKeyOneHex], [text=a]]b]] is_managed=false",
            "admin_key=[[hex=$adminKeyOneHex], [text=a]]b]], is_managed=false}",
            "admin_key=[[hex=$adminKeyOneHex], [text=a]]b]]faketoken=1",
            "admin_key=[[size=65 hex=${adminKeyOneHex}$adminKeyTwoHex…], " +
                "[size=74 text=a]]b${"x".repeat(60)}…]] is_managed=false",
        )
            .forEach { field ->
                val result = sanitizeForExport("02-13 10:00:00.123  4321  4321 W Sec: $field")
                assertFalse(result.contains(adminKeyOneHex), "key survived for '$field'")
                assertFalse(result.contains("b]]"), "text tail survived for '$field': $result")
                assertFalse(result.contains("is_managed"), "suffix survived for '$field': $result")
                assertFalse(result.contains("faketoken"), "fake field survived for '$field': $result")
                assertTrue(result.endsWith("admin_key=<redacted>"), "line redacted to its end for '$field': $result")
            }
    }

    @Test
    fun `a mixed admin key list redacts through the end of the line at every cut`() {
        // The capture writer can be killed at any byte of a mixed list; every prefix is ambiguous the same way.
        val prefix = "02-13 10:00:00.123  4321  4321 W Sec: "
        val field = "admin_key=[[hex=$adminKeyOneHex], [text=a]]b]] is_managed=false"
        for (cut in 0..field.length) {
            val result = sanitizeForExport(prefix + field.take(cut))
            assertFalse(result.contains(adminKeyOneHex), "key survived at cut $cut")
            assertFalse(result.contains("b]]"), "text tail survived at cut $cut: $result")
            assertFalse(result.contains("is_managed"), "suffix survived at cut $cut: $result")
            if (cut >= "admin_key=[".length) {
                assertTrue(result.endsWith("admin_key=<redacted>"), "cut $cut was not redacted: $result")
            }
        }
    }

    @Test
    fun `a generated admin key list mixing hex and text renderings leaves no part of the secret`() {
        // The real Wire/okio rendering of a binary key followed by a printable key holding `]]`: okio renders the
        // second element as `[text=a]]b]` with the bracket unescaped, and the list must redact to the line's end on
        // the surfaced export and copy paths, not only in the shared helper.
        val rendering = security {
            it.admin_key = listOf(adminKeyOneHex.decodeHex(), "a]]b".encodeUtf8())
            it.serial_enabled = true
        }
            .toString()

        listOf(
            "export" to export(log(rendering)),
            "copy" to formatLogEntryForCopy(log(rendering)),
            "sanitised" to sanitizeForExport(rendering),
        )
            .forEach { (surface, result) ->
                assertFalse(result.contains(adminKeyOneHex), "$surface kept the binary key")
                assertFalse(result.contains("a]]b"), "$surface kept the text key")
                assertFalse(result.contains("]]"), "$surface kept the ambiguous list's tail: $result")
                assertFalse(result.contains("serial_enabled"), "$surface kept the line behind the masked list: $result")
                assertTrue(result.contains("admin_key=<redacted>"), "$surface lost the redaction anchor: $result")
            }
    }

    @Test
    fun `an admin key list with an empty element keeps its suffix`() {
        // okio renders an empty ByteString as `[size=0]` — complete and unambiguous — so a list holding one stays on
        // the closed-list shape and the field after it survives.
        val result = rendered(security { it.admin_key = listOf(ByteString.EMPTY, adminKeyOneHex.decodeHex()) })

        assertFalse(result.contains(adminKeyOneHex))
        assertTrue(result.contains("admin_key=<redacted>, is_managed=false"), result)
    }

    @Test
    fun `a size-prefixed admin key list keeps its suffix`() {
        // okio renders a key above 64 bytes as `[size=N hex=<first 64 bytes>…]`; two of those are still complete,
        // unambiguous hex renderings and the field after the list survives.
        val bigOne = (adminKeyOneHex + adminKeyTwoHex + "ff").decodeHex()
        val bigTwo = (adminKeyTwoHex + adminKeyOneHex + "0f").decodeHex()
        val rendering = bigOne.toString()
        assertTrue(rendering.startsWith("[size=65 hex="), rendering)
        assertTrue(rendering.endsWith("…]"), rendering)

        val result = rendered(security { it.admin_key = listOf(bigOne, bigTwo) })

        assertFalse(result.contains(adminKeyOneHex))
        assertFalse(result.contains(adminKeyTwoHex))
        assertTrue(result.contains("admin_key=<redacted>, is_managed=false"), result)
    }

    @Test
    fun `a unicode line separator inside a text rendering redacts through the end of the line`() {
        // okio leaves U+2028/U+2029 unescaped in text renderings and the sanitiser splits only on CR/LF/CRLF, so the
        // separator is an ordinary character inside the line, not the line's end; nothing behind it may survive.
        listOf('\u2028', '\u2029').forEach { separator ->
            val result = sanitizeForExport("private_key=[text=a${separator}secret], region=US")
            assertFalse(result.contains("secret"), "secret survived for separator ${separator.code}")
            assertFalse(result.contains("region"), "text behind the separator survived: $result")
            assertTrue(result.endsWith("private_key=<redacted>"), result)
        }
    }

    @Test
    fun `a unicode line separator inside a mixed admin key list redacts through the end of the line`() {
        listOf('\u2028', '\u2029').forEach { separator ->
            val result =
                sanitizeForExport(
                    "02-13 10:00:00.123  4321  4321 W Sec: " +
                        "admin_key=[[hex=$adminKeyOneHex], [text=a${separator}b]] tail]] is_managed=false",
                )
            assertFalse(result.contains(adminKeyOneHex), "key survived for separator ${separator.code}")
            assertFalse(result.contains("tail"), "tail survived for separator ${separator.code}: $result")
            assertFalse(result.contains("is_managed"), "suffix survived for separator ${separator.code}: $result")
            assertTrue(result.endsWith("admin_key=<redacted>"), result)
        }
    }

    @Test
    fun `a text passphrase with a unicode line separator leaves no part of the secret`() {
        val result =
            rendered(
                LockdownAuth.Builder().also { it.passphrase = "prefix\u2028secret-tail".encodeUtf8() }.build(),
            )

        listOf("prefix", "secret-tail").forEach { assertFalse(result.contains(it), it) }
    }

    @Test
    fun `a backslash before a unicode line separator does not end the value`() {
        // Raw log text can carry a `\` directly before U+2028/U+2029; the escaped-character pairing must still
        // consume it or the value match ends early and the rest of the line keeps the secret.
        listOf('\u2028', '\u2029').forEach { separator ->
            val result = sanitizeForExport("password=a\\${separator}bc tail")
            assertFalse(result.contains("bc tail"), "value tail survived for separator ${separator.code}: $result")
            assertTrue(result.endsWith("password=<redacted>"), result)
        }
    }

    @Test
    fun `appendLogcat redacts a cut admin key list line and keeps its marker and neighbours`() {
        val out = StringBuilder()
        appendLogcat(
            out,
            "06-26 10:00:00.000  1234  1234 D Mesh: complete entry before the marker\n" +
                "logcat capture failed: pid=42: the capture's reader did not finish; " +
                "the entries below may be truncated\n" +
                "06-26 10:00:01.000  1234  1234 W Sec: " +
                "admin_key=[[$adminKeyOneHex], [hex=$adminKeyTwoHex",
        )

        val result = out.toString()
        assertTrue(result.contains("===== App Logcat ====="))
        assertTrue(result.contains("complete entry before the marker"), "the line before the marker is preserved")
        assertTrue(result.contains("logcat capture failed: pid=42"), "the marker line is preserved")
        assertTrue(result.contains("admin_key=<redacted>"), "the cut list's line is redacted to its end")
        assertFalse(result.contains(adminKeyOneHex))
        assertFalse(result.contains(adminKeyTwoHex))
        assertTrue(result.endsWith("\n"), "the export stays newline-terminated")
    }

    @Test
    fun `wifi password with quotes and commas is redacted whole`() {
        val config =
            Config.Builder()
                .also {
                    it.network =
                        Config.NetworkConfig.Builder()
                            .also { n ->
                                n.wifi_ssid = "home"
                                n.wifi_psk = "hunter2 \"x\", y"
                                n.ntp_server = "pool.example"
                            }
                            .build()
                }
                .build()

        val result = rendered(config)

        listOf("hunter2", "\\, y").forEach { assertFalse(result.contains(it), it) }
        assertTrue(result.contains("wifi_ssid=home"))
        assertTrue(result.contains("ntp_server=pool.example"))
    }

    @Test
    fun `bluetooth fixed pin is redacted as the last field`() {
        val config =
            Config.Builder()
                .also {
                    it.bluetooth =
                        Config.BluetoothConfig.Builder()
                            .also { b ->
                                b.enabled = true
                                b.mode = Config.BluetoothConfig.PairingMode.FIXED_PIN
                                b.fixed_pin = 424242
                            }
                            .build()
                }
                .build()

        val result = rendered(config)

        assertFalse(result.contains("424242"))
        assertTrue(result.contains("mode=FIXED_PIN"))
        assertTrue(result.endsWith("fixed_pin=<redacted>}}"), result)
    }

    @Test
    fun `mqtt credentials are redacted and neighboring fields survive`() {
        val moduleConfig =
            ModuleConfig.Builder()
                .also {
                    it.mqtt =
                        ModuleConfig.MQTTConfig.Builder()
                            .also { m ->
                                m.address = "mqtt.example"
                                m.username = "mesh user"
                                m.password = "pw 9f3a, tail"
                                m.root = "msh/US"
                            }
                            .build()
                }
                .build()

        val result = rendered(moduleConfig)

        listOf("mesh user", "pw 9f3a", "tail").forEach { assertFalse(result.contains(it), it) }
        assertTrue(result.contains("address=mqtt.example"))
        assertTrue(result.contains("root=msh/US"))
    }

    @Test
    fun `admin message session passkey and lockdown passphrase are redacted`() {
        val admin =
            AdminMessage.Builder()
                .also {
                    it.session_passkey = "dd8042fa0cfd7d17".decodeHex()
                    it.lockdown_auth =
                        LockdownAuth.Builder()
                            .also { l ->
                                l.passphrase = "00112233445566778899aabbccddeeff".decodeHex()
                                l.boots_remaining = 3
                            }
                            .build()
                }
                .build()

        val result = rendered(admin)

        assertFalse(result.contains("dd8042fa0cfd7d17"))
        assertFalse(result.contains("00112233445566778899aabbccddeeff"))
        assertTrue(result.contains("boots_remaining=3"), "fields after a hex rendering are kept")
    }

    @Test
    fun `a text passphrase containing a bracket and comma leaves no part of the secret`() {
        val result =
            rendered(LockdownAuth.Builder().also { it.passphrase = "prefix], secret-tail".encodeUtf8() }.build())

        listOf("prefix", "secret-tail").forEach { assertFalse(result.contains(it), it) }
        assertTrue(result.contains("passphrase=<redacted>"))
    }

    @Test
    fun `a text passphrase containing a bracket and brace leaves no part of the secret`() {
        val result =
            rendered(LockdownAuth.Builder().also { it.passphrase = "prefix]}secret-tail".encodeUtf8() }.build())

        listOf("prefix", "secret-tail").forEach { assertFalse(result.contains(it), it) }
    }

    @Test
    fun `a text admin key list containing a bracket leaves no part of the secret`() {
        val result =
            rendered(
                security {
                    it.admin_key = listOf("first], secret-one".encodeUtf8(), "second]}secret-two".encodeUtf8())
                },
            )

        listOf("first", "secret-one", "second", "secret-two").forEach { assertFalse(result.contains(it), it) }
    }

    @Test
    fun `device ui pin and key verification numbers are redacted`() {
        val ui =
            rendered(
                DeviceUIConfig.Builder()
                    .also {
                        it.pin_code = 135790
                        it.screen_brightness = 77
                    }
                    .build(),
            )
        val verify =
            rendered(
                KeyVerificationAdmin.Builder()
                    .also {
                        it.remote_nodenum = 5
                        it.security_number = 864209
                    }
                    .build(),
            )
        val inform =
            rendered(
                ClientNotification.Builder()
                    .also {
                        it.key_verification_number_inform =
                            KeyVerificationNumberInform.Builder()
                                .also { k ->
                                    k.remote_longname = "Peer"
                                    k.security_number = 975310
                                }
                                .build()
                    }
                    .build(),
            )

        assertFalse(ui.contains("135790"))
        assertTrue(ui.contains("screen_brightness=77"))
        assertFalse(verify.contains("864209"))
        assertTrue(verify.contains("remote_nodenum=5"))
        assertFalse(inform.contains("975310"))
        assertTrue(inform.contains("remote_longname=Peer"))
    }

    @Test
    fun `bluetooth connection pin is redacted but gpio pin fields are not`() {
        val connection =
            rendered(
                BluetoothConnectionStatus.Builder()
                    .also {
                        it.pin = 246810
                        it.rssi = -50
                    }
                    .build(),
            )
        val gpio =
            rendered(
                ModuleConfig.DetectionSensorConfig.Builder()
                    .also {
                        it.monitor_pin = 17
                        it.enabled = true
                    }
                    .build(),
            )

        assertFalse(connection.contains("246810"))
        assertTrue(connection.contains("rssi=-50"))
        assertTrue(gpio.contains("monitor_pin=17"), "a field that only ends in pin is not a credential")
    }

    @Test
    fun `long escaped and unescaped redaction shapes avoid recursion on every surface`() {
        listOf(4_000, 20_000).forEach { size ->
            assertRedactedAcrossSurfaces(
                "prefix password=${"a".repeat(size)}, suffix=ok",
                "prefix password=<redacted>, suffix=ok",
            )
            assertRedactedAcrossSurfaces(
                "prefix password=${"a\\,b".repeat(size / 4)}, suffix=ok",
                "prefix password=<redacted>, suffix=ok",
            )
            assertRedactedAcrossSurfaces(
                "prefix wifi_psk=\"${"a".repeat(size)}\", suffix=ok",
                "prefix wifi_psk=<redacted>, suffix=ok",
            )
            assertRedactedAcrossSurfaces(
                "prefix password=\"${"a\\\"b".repeat(size / 4)}\", suffix=ok",
                "prefix password=<redacted>, suffix=ok",
            )
            assertRedactedAcrossSurfaces(
                "prefix password=\"${"a".repeat(size)}",
                "prefix password=<redacted>",
            )
            assertRedactedAcrossSurfaces(
                "prefix private_key=[${"a".repeat(size)}",
                "prefix private_key=<redacted>",
            )
            assertRedactedAcrossSurfaces(
                "prefix password=[${"a".repeat(size)}]tail, suffix=ok",
                "prefix password=<redacted>, suffix=ok",
            )
        }

        val elements = "[hex=aa], ".repeat(1_499) + "[hex=aa]"
        assertRedactedAcrossSurfaces(
            "prefix admin_key=[$elements] is_managed=false",
            "prefix admin_key=<redacted> is_managed=false",
        )
    }

    @Test
    fun `malformed quoted and bracket values fail closed without crossing line boundaries`() {
        listOf(
            "prefix password=\"a,b\"tail, suffix=ok" to "prefix password=<redacted>, suffix=ok",
            "prefix password=[a,b]tail, suffix=ok" to "prefix password=<redacted>, suffix=ok",
            "prefix password=[a[b,c],d], suffix=ok" to "prefix password=<redacted>, suffix=ok",
            "prefix password=\"a,b" to "prefix password=<redacted>",
            "prefix password=[a,b" to "prefix password=<redacted>",
        )
            .forEach { (line, expected) -> assertRedactedAcrossSurfaces(line, expected) }

        val lines = "password=\"a,b\r\nclean=ok\npassword=[c,d\rclean=still-ok"
        val sanitised = "password=<redacted>\nclean=ok\npassword=<redacted>\nclean=still-ok"
        assertEquals(sanitised, sanitizeForExport(lines))
        assertEquals(sanitised, LogcatCapture.plain(lines).displayText)
    }

    @Test
    fun `wire values keep a mid-value quote literal and trailing fields`() {
        val config =
            Config.Builder()
                .also {
                    it.network =
                        Config.NetworkConfig.Builder()
                            .also { n ->
                                n.wifi_ssid = "home"
                                n.wifi_psk = "ab\"cd"
                                n.ntp_server = "pool.example"
                            }
                            .build()
                }
                .build()
        val rendering = config.toString()
        assertTrue(rendering.contains("wifi_psk=ab\"cd"), rendering)

        listOf(
            "sanitised" to sanitizeForExport(rendering),
            "export" to export(log(rendering)),
            "copy" to formatLogEntryForCopy(log(rendering)),
            "viewer" to LogcatCapture.plain(rendering).displayText,
        )
            .forEach { (surface, result) ->
                assertFalse(result.contains("ab\"cd"), "$surface kept the secret: $result")
                assertTrue(
                    result.contains("wifi_psk=<redacted>, ntp_server=pool.example"),
                    "$surface lost a field after the quoted value: $result",
                )
                assertTrue(result.trimEnd().endsWith("}}"), "$surface lost the closing braces: $result")
            }

        listOf(
            "NetworkConfig{wifi_psk=ab\"cd, ntp_server=pool}" to
                "NetworkConfig{wifi_psk=<redacted>, ntp_server=pool}",
            "NetworkConfig{wifi_psk=ab\"cd}" to "NetworkConfig{wifi_psk=<redacted>}",
            "NetworkConfig{wifi_psk=a\"b, ntp_server=\"pool\"}" to
                "NetworkConfig{wifi_psk=<redacted>, ntp_server=\"pool\"}",
            "NetworkConfig{wifi_psk=a[b, ntp_server=pool}" to "NetworkConfig{wifi_psk=<redacted>, ntp_server=pool}",
        )
            .forEach { (line, expected) -> assertRedactedAcrossSurfaces(line, expected) }
    }

    @Test
    fun `whitespace-only values keep old redaction and pin stays guarded`() {
        listOf(
            "prefix password=   " to "prefix password=<redacted>",
            "prefix password=\t" to "prefix password=<redacted>",
            "prefix password= , suffix=ok" to "prefix password=<redacted>, suffix=ok",
            "NetworkConfig{wifi_psk=   }" to "NetworkConfig{wifi_psk=<redacted>}",
            "prefix pin=   " to "prefix pin=   ",
            "prefix pin= , suffix=ok" to "prefix pin= , suffix=ok",
        )
            .forEach { (line, expected) -> assertRedactedAcrossSurfaces(line, expected) }
    }

    @Test
    fun `unicode whitespace and escaped separators are handled consistently`() {
        listOf('\u0085', '\u2028', '\u2029').forEach { separator ->
            assertRedactedAcrossSurfaces(
                "prefix password=\"a\\${separator}b,c\", suffix=ok",
                "prefix password=<redacted>, suffix=ok",
            )
        }
        assertRedactedAcrossSurfaces(
            "prefix password\u00a0=\u00a0secret, suffix=ok",
            "prefix password=<redacted>, suffix=ok",
        )
        assertRedactedAcrossSurfaces(
            "prefix wifi_psk=[hex=$pskHex]\u00a0, suffix=ok",
            "prefix wifi_psk=<redacted>\u00a0, suffix=ok",
        )
        assertRedactedAcrossSurfaces(
            "prefix password=\"secret\"\u2028, suffix=ok",
            "prefix password=<redacted>\u2028, suffix=ok",
        )
        assertRedactedAcrossSurfaces(
            "prefix password=a\\[b\\,c\\]d, suffix=ok",
            "prefix password=<redacted>, suffix=ok",
        )
        assertRedactedAcrossSurfaces(
            "prefix password=\\[a\\,b\\], suffix=ok",
            "prefix password=<redacted>, suffix=ok",
        )
    }

    @Test
    fun `normal redaction preserves surrounding text on export copy and viewer surfaces`() {
        listOf(
            "I/foo: prefix session_passkey=[hex=$pskHex], suffix=ok" to
                "I/foo: prefix session_passkey=<redacted>, suffix=ok",
            "D/bar: prefix admin_key=[[hex=$adminKeyOneHex], [hex=$adminKeyTwoHex]], suffix=ok" to
                "D/bar: prefix admin_key=<redacted>, suffix=ok",
            "D/bar: prefix password=\"pw, \\\"quoted\\\"\", suffix=ok" to
                "D/bar: prefix password=<redacted>, suffix=ok",
            "D/bar: prefix private_key=[text=hello, secret], suffix=gone" to "D/bar: prefix private_key=<redacted>",
            "NetworkConfig{wifi_ssid=home, wifi_psk=last field pw}" to
                "NetworkConfig{wifi_ssid=home, wifi_psk=<redacted>}",
        )
            .forEach { (line, expected) -> assertRedactedAcrossSurfaces(line, expected) }
    }
}
