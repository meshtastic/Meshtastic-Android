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
package org.meshtastic.core.konsist

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Replaces Android Lint's `UnspecifiedImmutableFlag`, `UnspecifiedRegisterReceiverFlag` and receiver-export checks,
 * which the Kotlin Toolchain cannot run. A dynamic receiver registers through `ContextCompat.registerReceiver` with an
 * explicit export flag, and a `PendingIntent` comes from `PendingIntents`, which is immutable unless the call site
 * names a reason. Reads file text, so a fully qualified or aliased-package use counts as well as an import.
 */
class RawAndroidApiGuardTest {

    private val factoryPath = "/core/common/src@android/org/meshtastic/core/common/util/PendingIntents.kt"

    @Test
    fun `the scan reaches the factory and the call sites that use it`() {
        val paths = repoFiles().map { it.scanPath }

        assertTrue(paths.isNotEmpty(), emptyScanMessage("project-wide scan"))
        assertTrue(factoryPath in paths, "expected the PendingIntents factory in scope; got ${paths.size} files")
        assertTrue(
            paths.any {
                it.endsWith("/core/service/src@android/org/meshtastic/core/service/AndroidNotificationSystem.kt")
            },
            "expected core/service sources in scope",
        )
    }

    @Test
    fun `no production source makes a raw receiver registration or PendingIntent`() {
        val offenders =
            repoFiles()
                .filterNot { it.isTestSource }
                .filterNot { it.scanPath == factoryPath }
                .flatMap { file -> rawCalls(file.text).map { "${file.scanPath}:${it.line}: ${it.text}" } }

        assertTrue(
            offenders.isEmpty(),
            "Register receivers with ContextCompat.registerReceiver(context, receiver, filter, flag) and build " +
                "PendingIntents with PendingIntents.activity/broadcast/service/taskStack:\n" +
                offenders.joinToString("\n"),
        )
    }

    @Test
    fun `the matcher flags each raw call and ignores the sanctioned forms`() {
        val raw =
            listOf(
                "context.registerReceiver(receiver, filter)",
                "context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)",
                "registerReceiver(receiver, filter)",
                "PendingIntent.getActivity(this, 0, intent, 0)",
                "PendingIntent.getActivities(this, 0, intents, 0)",
                "android.app.PendingIntent.getBroadcast(c, 0, i, 0)",
                "PendingIntent.getService(c, 0, i, 0)",
                "PendingIntent.getForegroundService(c, 0, i, 0)",
                "stack.getPendingIntent(0, flags)",
                "val f = PendingIntent.FLAG_MUTABLE",
            )
        raw.forEach { line -> assertEquals(1, rawCalls(line).size, "should flag: $line") }

        val sanctioned =
            listOf(
                "ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)",
                "androidx.core.content.ContextCompat.registerReceiver(context, r, f, flag)",
                "context.registerReceiverCompat(receiver, filter, flag)",
                "PendingIntents.activity(context, 0, intent)",
                "PendingIntentCompat.getBroadcast(context, 0, intent, 0, true)",
                "val f = PendingIntent.FLAG_IMMUTABLE",
                " * Calls context.registerReceiver(receiver, filter) in a doc comment",
                "// PendingIntent.getActivity(this, 0, intent, 0)",
            )
        sanctioned.forEach { line -> assertEquals(0, rawCalls(line).size, "should not flag: $line") }
    }
}

internal data class RawCall(val line: Int, val text: String)

private val rawCall =
    Regex(
        listOf(
            """(?<!ContextCompat\.)\bregisterReceiver\(""",
            """\bPendingIntent\.(getActivity|getActivities|getBroadcast|getService|getForegroundService)\(""",
            """\.getPendingIntent\(""",
            """\bPendingIntent\.FLAG_MUTABLE\b""",
        )
            .joinToString("|"),
    )

/** The lines of [source] that call a raw receiver registration or `PendingIntent` API; comment lines are skipped. */
internal fun rawCalls(source: String): List<RawCall> = source.lines().withIndex().mapNotNull { (index, line) ->
    val code = line.trimStart()
    if (code.startsWith("//") || code.startsWith("*") || code.startsWith("/*")) return@mapNotNull null
    if (rawCall.containsMatchIn(line)) RawCall(index + 1, line.trim()) else null
}
