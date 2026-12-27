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
// readable.
private const val BARE_PIN = """(?<![A-Za-z0-9_])pin(?=\s*[:=]\s*\d)"""

// Value shapes after `key=` or `key:`, tried in this order. The sanitiser splits text into lines on CR/LF/CRLF only,
// so U+2028 and U+2029 stay inside one line while `.` stops at them on every regex engine; the to-the-end alternatives
// use `[\s\S]` and the escaped-character pairing uses `\\[\s\S]` so a separator inside a value cannot end its match.
// - bytes rendered as text, `[text=..]` or `[size=N text=..…]`: okio does not escape `]` in the text, so the end of the
//   value is ambiguous and everything to the end of the line is redacted
// - a closed list of unambiguous COMPLETE hex renderings: `[hex=..]`, `[size=N hex=..…]`, the hand-formed bare
//   `[<hex>]` the existing fixtures spell, or the exact empty `[size=0]`. okio never puts `]` inside these, so the
//   list closes at its outer bracket and adjacent diagnostics survive
// - any other nested list — one holding a text rendering (whose `]` okio leaves unescaped), a mixed list, or a list
//   the line's cut left unclosed: everything to the end of the line, so neither a fake close nor a cut can hand a
//   later rendering's key material to the single-value fallback, which stops at the first comma or inner bracket
// - one hex rendering: `[hex=..]`, `[size=N hex=..…]`, which cannot contain `]`
// - a quoted value that ends the field
// - anything else up to an unescaped `,` or `}`. Wire writes strings unquoted, with `, [ ] { } \` backslash-escaped and
//   spaces kept, so a password with spaces is one value and the last field of a message keeps its closing brace.
private const val FIELD_END = """(?=\s*(?:,|\}|$))"""
private const val VALUE_SHAPES =
    """\[\[?(?:size=\d+ )?text=[\s\S]*|""" +
        """\[(?:\[(?:size=0|[0-9a-fA-F]+|(?:size=\d+ )?hex=[0-9a-fA-F]*…?)\](?:,\s*)?)+\]|""" +
        """\[\[[\s\S]*|""" +
        """\[.*?\]$FIELD_END|"(?:[^"\\]|\\.)*"$FIELD_END|(?:[^,}\\]|\\[\s\S])+"""

private val REDACT_REGEX = Regex("""(${redactedKeys.joinToString("|")}|$BARE_PIN)\s*([:=])\s*($VALUE_SHAPES)""")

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

private fun redactLine(line: String): String =
    REDACT_REGEX.replace(line) { "${it.groupValues[1]}${it.groupValues[2]}<redacted>" }

private fun suppressPayloadBytes(line: String): String =
    PAYLOAD_HEX_REGEX.replace(line) { "${it.groupValues[1]}${it.groupValues[2]}<suppressed>" }
