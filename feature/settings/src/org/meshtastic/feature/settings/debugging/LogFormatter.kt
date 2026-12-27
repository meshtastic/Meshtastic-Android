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

import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.format.char
import kotlinx.datetime.toLocalDateTime
import okio.BufferedSink
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.common.util.safeCatching
import kotlin.time.Instant.Companion.fromEpochMilliseconds

// Credential-bearing proto fields, matched as a suffix of the rendered field name (`psk` also covers `wifi_psk`).
// `psk` ChannelSettings, `wifi_psk` NetworkConfig, `private_key`/`admin_key` SecurityConfig, `session_passkey`
// AdminMessage, `password`/`username` MQTTConfig, `passphrase` LockdownAuth, `fixed_pin` BluetoothConfig, `pin_code`
// DeviceUIConfig, `security_number` key verification, `channel_url` DeviceProfile.
// `public_key`
// is deliberately absent. `secret` and `token` catch any future field named so.
internal val redactedKeys =
    listOf(
        "session_passkey",
        "private_key",
        "admin_key",
        "psk",
        "password",
        "passphrase",
        "username",
        "secret",
        "token",
        "fixed_pin",
        "pin_code",
        "security_number",
        "channel_url",
    )

// A bare numeric `pin` (BluetoothConnectionStatus) needs a left guard so GPIO fields such as `monitor_pin` stay
// readable. Value consumption is iterative rather than a recursive regex quantifier, so a long or malformed value
// cannot grow the regex engine's stack, on any platform.
private val SECRET_KEY_REGEX = Regex("""(?:${redactedKeys.joinToString("|")})|(?<![A-Za-z0-9_])pin""")

private const val REDACTED_SECRET = "<redacted>"

/*
 * Value shapes after `key=` or `key:`, consumed in the order the sanitiser has always tried them. The sanitiser splits
 * text into lines on CR/LF/CRLF only, so U+2028 and U+2029 stay inside one line; whitespace and the field end are
 * checked explicitly so CR/LF boundaries and Unicode separators behave the same on every regex engine.
 * - bytes rendered as text, `[text=..]` or `[size=N text=..…]`: okio does not escape `]` in the text, so the end of the
 *   value is ambiguous and everything to the end of the line is redacted
 * - a closed list of unambiguous COMPLETE hex renderings: `[hex=..]`, `[size=N hex=..…]`, the hand-formed bare
 *   `[<hex>]` the existing fixtures spell, or the exact empty `[size=0]`. okio never puts `]` inside these, so the
 *   list closes at its outer bracket and adjacent diagnostics survive
 * - any other nested list — one holding a text rendering (whose `]` okio leaves unescaped), a mixed list, or a list
 *   the line's cut left unclosed: everything to the end of the line, so neither a fake close nor a cut can hand a
 *   later rendering's key material to the single-value fallback, which stops at the first comma or inner bracket
 * - one balanced bracket value ending before the field end, such as a hex rendering: its suffix survives
 * - a quoted value ending at an unescaped `"` before the field end: its suffix survives; escaped characters consume the
 *   following character even when it is U+2028/U+2029/U+0085
 * - anything else up to an unescaped `,` or `}`. Wire writes strings unquoted, with `, [ ] { } \` backslash-escaped and
 *   spaces kept, so a password with spaces is one value and the last field of a message keeps its closing brace; a
 *   quote or bracket inside such a value is literal, not an opening delimiter. A malformed span whose quoted or
 *   balanced-bracket delimiter starts the value is opaque: internal commas and braces cannot end it early, and an
 *   unterminated span consumes only its own physical line. Whitespace before a delimiter or the line end is an empty
 *   value and keeps the old redaction.
 */
private object SecretValueScanner {
    private const val HEX_DIGITS = "0123456789abcdefABCDEF"

    private val LOG_WHITESPACE =
        setOf(
            ' ',
            '\t',
            '\n',
            '\r',
            '\u000B',
            '\u000C',
            '\u0085',
            '\u00A0',
            '\u1680',
            '\u2028',
            '\u2029',
            '\u202F',
            '\u205F',
            '\u3000',
        )

    fun redact(line: String): String {
        val out = StringBuilder(line.length)
        var copied = 0
        var searchFrom = 0
        var key = SECRET_KEY_REGEX.find(line, searchFrom)
        while (key != null) {
            val keyStart = key.range.first
            var next = skipWhitespace(line, key.range.last + 1)
            var valueEnd = -1
            val isSeparator = next < line.length && (line[next] == ':' || line[next] == '=')
            if (isSeparator) {
                val separator = line[next]
                val bodyStart = next + 1
                next = skipWhitespace(line, bodyStart)
                val atDelimiter = next == line.length || line[next] == ',' || line[next] == '}'
                val onlyWhitespace = key.value != "pin" && next > bodyStart && atDelimiter
                val startsValue = next < line.length && (key.value != "pin" || line[next] in '0'..'9')
                valueEnd =
                    when {
                        onlyWhitespace -> next
                        startsValue -> scanValue(line, next)
                        else -> -1
                    }
                if (valueEnd >= 0) {
                    out.append(line, copied, keyStart)
                    out.append(key.value).append(separator).append(REDACTED_SECRET)
                    copied = valueEnd
                }
            }
            searchFrom = if (valueEnd >= 0) valueEnd else keyStart + 1
            key = if (searchFrom < line.length) SECRET_KEY_REGEX.find(line, searchFrom) else null
        }
        out.append(line, copied, line.length)
        return out.toString()
    }

    private fun scanValue(line: String, start: Int): Int {
        val first = line[start]
        val end =
            when {
                first == ',' || first == '}' -> -1

                isTextField(line, start) -> line.length

                first == '[' -> {
                    val closed = closedListEnd(line, start)
                    val nested = line.getOrNull(start + 1) == '['
                    val bracketEnd = if (closed < 0 && !nested) skipBracket(line, start) else -1
                    when {
                        closed >= 0 -> closed
                        nested -> line.length
                        bracketEnd >= 0 && isFieldEnd(line, bracketEnd) -> bracketEnd
                        else -> scanFallback(line, start)
                    }
                }

                first == '"' -> {
                    val quoteEnd = skipQuoted(line, start)
                    if (quoteEnd >= 0 && isFieldEnd(line, quoteEnd)) quoteEnd else scanFallback(line, start)
                }

                else -> scanFallback(line, start)
            }
        return end
    }

    private fun isTextField(line: String, start: Int): Boolean {
        if (line.getOrNull(start) != '[') return false
        var i = start + 1
        if (line.getOrNull(i) == '[') i++
        var valid = true
        if (line.startsWith("size=", i)) {
            var j = i + "size=".length
            val digits = j
            while (j < line.length && line[j] in '0'..'9') j++
            valid = j > digits && line.getOrNull(j) == ' '
            i = j + 1
        }
        return valid && line.startsWith("text=", i)
    }

    private fun closedListEnd(line: String, start: Int): Int {
        var i = start + 1
        var closed = -1
        while (i < line.length && closed < 0 && line[i] == '[') {
            val end = elementEnd(line, i)
            if (end < 0) {
                i = line.length
            } else {
                i = end
                if (line.getOrNull(i) == ',') i = skipWhitespace(line, i + 1)
                if (line.getOrNull(i) == ']') {
                    closed = i + 1
                } else if (line.getOrNull(i) != '[') {
                    i = line.length
                }
            }
        }
        return closed
    }

    private fun elementEnd(line: String, start: Int): Int {
        var i = start + 1
        var end = -1
        if (line.startsWith("size=0]", i)) {
            end = i + "size=0]".length
        } else if (line.startsWith("hex=", i)) {
            end = hexElementEnd(line, i + "hex=".length)
        } else if (line.startsWith("size=", i)) {
            var digits = i + "size=".length
            val digitStart = digits
            while (digits < line.length && line[digits] in '0'..'9') digits++
            val hexStart = digits + 1
            if (digits > digitStart && line.getOrNull(digits) == ' ' && line.startsWith("hex=", hexStart)) {
                end = hexElementEnd(line, hexStart + "hex=".length)
            }
        } else {
            var hex = i
            while (hex < line.length && line[hex] in HEX_DIGITS) hex++
            if (hex > i && line.getOrNull(hex) == ']') end = hex + 1
        }
        return end
    }

    private fun hexElementEnd(line: String, from: Int): Int {
        var i = from
        while (i < line.length && line[i] in HEX_DIGITS) i++
        if (line.getOrNull(i) == '…') i++
        return if (line.getOrNull(i) == ']') i + 1 else -1
    }

    private fun skipBracket(line: String, start: Int): Int {
        var depth = 1
        var i = start + 1
        while (i < line.length) {
            when (line[i]) {
                '\\' -> i = minOf(i + 2, line.length)

                '"' -> {
                    val end = skipQuoted(line, i)
                    i = if (end >= 0) end else line.length
                }

                '[' -> {
                    depth++
                    i++
                }

                ']' -> {
                    depth--
                    i++
                    if (depth == 0) return i
                }

                else -> i++
            }
        }
        return -1
    }

    private fun skipQuoted(line: String, start: Int): Int {
        var i = start + 1
        while (i < line.length) {
            when (line[i]) {
                '\\' -> i = minOf(i + 2, line.length)
                '"' -> return i + 1
                else -> i++
            }
        }
        return -1
    }

    private fun scanFallback(line: String, start: Int): Int {
        var i = start
        while (i < line.length) {
            val c = line[i]
            when {
                c == '\\' -> i = if (i + 1 < line.length) i + 2 else line.length

                c == ',' || c == '}' -> return i

                i == start && c == '"' -> {
                    val end = skipQuoted(line, i)
                    i = if (end >= 0) end else line.length
                }

                i == start && c == '[' -> {
                    val end = skipBracket(line, i)
                    i = if (end >= 0) end else line.length
                }

                else -> i++
            }
        }
        return i
    }

    private fun isFieldEnd(line: String, from: Int): Boolean {
        val next = skipWhitespace(line, from)
        return next == line.length || line.getOrNull(next) == ',' || line.getOrNull(next) == '}'
    }

    private fun skipWhitespace(line: String, from: Int): Int {
        var i = from
        while (i < line.length && (line[i] in LOG_WHITESPACE || line[i] in '\u2000'..'\u200A')) i++
        return i
    }
}

/**
 * Matches an undecoded binary `payload` field in a proto `toString()`, in every shape okio can render it.
 *
 * Structured redaction alone is not enough: a `set_channel` AdminMessage carries the channel PSK inside its serialised
 * payload, so the raw bytes have to go too. okio has three renderings for a `ByteString` and the byte count selects
 * between them — `[hex=..]` at 64 bytes or fewer, `[size=N hex=..…]` above that. Matching only the first leaves the key
 * intact for every payload large enough to matter, which is most of them.
 *
 * `[text=..]` is deliberately NOT matched here: that rendering only occurs for a valid-UTF-8 payload, i.e. message
 * content rather than key material, and its content is unbounded and unescaped so it cannot be delimited reliably. The
 * export warning discloses that message text is present.
 *
 * A rendering can also reach the sanitiser cut short of its closing bracket: the capture's writer can be killed
 * mid-line (a timed-out or torn-down capture) and the logger's per-entry payload cap can truncate an entry whose hex
 * field straddles it, leaving `…` and `]` unwritten. Such a fragment is recognised only through the end of its own line
 * — an optional ellipsis followed by the bracket, or the end of the line itself — and is then suppressed to the line's
 * end; a closed rendering still ends at its bracket and keeps any trailing text after it. A cut landing inside the
 * ellipsis' own three UTF-8 bytes decodes, at the reader's replacement behaviour, to a single `�` at the fragment's
 * end, so the line's end also accepts one replacement character directly after the hex digits; a replacement character
 * anywhere else is ordinary malformed text and leaves the line alone. The sanitiser splits the text into lines first,
 * so a match can never cross a line boundary, and a `hex=` prefix followed by non-hex characters is not a rendering and
 * is left alone.
 */
private val PAYLOAD_HEX_REGEX = Regex("""(payload)\s*([:=])\s*\[(?:size=\d+ )?hex=[0-9a-fA-F]*(?:…?(?:\]|$)|�$)""")

/** Builds a collision-free export file name, e.g. `meshtastic_logcat_20260701_143312.txt`. */
internal fun timestampedExportName(prefix: String): String {
    val format = LocalDateTime.Format {
        year()
        monthNumber()
        day()
        char('_')
        hour()
        minute()
        second()
    }
    val timestamp = fromEpochMilliseconds(nowMillis).toLocalDateTime(TimeZone.UTC).format(format)
    return "${prefix}_$timestamp.txt"
}

/**
 * Formats a list of [DebugViewModel.UiMeshLog] entries into the given [Appendable], redacting sensitive keys in decoded
 * payloads.
 */
internal fun formatLogsTo(out: Appendable, logs: List<DebugViewModel.UiMeshLog>) {
    logs.forEach { log ->
        out.append("${log.formattedReceivedDate} [${log.messageType}]\n")
        // logMessage is the annotated proto toString, so it carries both structured fields and the raw payload bytes.
        out.append(sanitizeForExport(log.logMessage))
        val decodedPayload = log.decodedPayload
        if (!decodedPayload.isNullOrBlank()) {
            appendRedactedPayload(out, decodedPayload)
        }
        out.append('\n')
    }
}

internal const val EXPORT_CUT_SHORT = "\n--- Export stopped early: older entries are missing ---\n"

/**
 * Writes [logs] to this sink as they arrive, each rendered by [formatLogsTo]. If [logs] fails or the export is
 * canceled, the file keeps what was written and ends with [EXPORT_CUT_SHORT]. Fails when [logs] is empty.
 */
internal suspend fun BufferedSink.writeLogs(logs: Flow<DebugViewModel.UiMeshLog>) {
    var written = 0
    var finished = false
    try {
        logs.collect { log ->
            writeUtf8(buildString { formatLogsTo(this, listOf(log)) })
            written++
        }
        check(written > 0) { "The logs were deleted before they could be exported" }
        finished = true
    } finally {
        // A sink that already failed fails here too, and must not replace the first error.
        if (!finished) safeCatching { writeUtf8(EXPORT_CUT_SHORT) }
    }
}

/**
 * Renders one log entry for the per-entry copy action, sanitised the same way the file export is.
 *
 * Extracted from the composable so the sanitisation is covered by a test rather than by inspection.
 */
internal fun formatLogEntryForCopy(log: DebugViewModel.UiMeshLog): String = sanitizeForExport(
    buildString {
        append(log.logMessage)
        if (!log.decodedPayload.isNullOrBlank()) {
            append("\n\nDecoded Payload:\n{")
            append("\n")
            append(log.decodedPayload)
            append("\n}")
        }
    },
)

/**
 * Appends captured Android logcat to [out] under a header, redacting sensitive keys line-by-line. The app should never
 * log keys/PII, so this is defence-in-depth for a file the user is about to share on a public issue tracker.
 */
internal fun appendLogcat(out: Appendable, logcat: String) {
    out.append("\n===== App Logcat =====\n")
    logcat.lineSequence().forEach { line ->
        out.append(sanitizeForExport(line))
        out.append("\n")
    }
}

private fun appendRedactedPayload(out: Appendable, payload: String) {
    out.append("\n\nDecoded Payload:\n{\n")
    payload.lineSequence().forEach { line ->
        out.append(sanitizeForExport(line))
        out.append("\n")
    }
    out.append("}\n")
}

/**
 * Full sanitisation for text leaving the app — the file export and the per-entry copy action both use this.
 *
 * Sensitive-key redaction plus raw payload-byte suppression. Use this rather than [redactLine] anywhere log text is
 * written to a file or the clipboard, since both end up pasted into public issue trackers.
 */
internal fun sanitizeForExport(text: String): String =
    text.lineSequence().joinToString("\n") { line -> suppressPayloadBytes(redactLine(line)) }

private fun redactLine(line: String): String = SecretValueScanner.redact(line)

private fun suppressPayloadBytes(line: String): String =
    PAYLOAD_HEX_REGEX.replace(line) { "${it.groupValues[1]}${it.groupValues[2]}<suppressed>" }
