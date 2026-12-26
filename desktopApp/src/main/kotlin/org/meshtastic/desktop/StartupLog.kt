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
package org.meshtastic.desktop

import co.touchlab.kermit.Logger
import org.meshtastic.core.common.util.createMissingOwnerOnlyDirectories
import org.meshtastic.core.common.util.desktopDataDir
import org.meshtastic.core.common.util.ensureOwnerOnlyFile
import java.io.File
import java.io.IOException
import javax.swing.JOptionPane
import kotlin.system.exitProcess
import kotlin.time.TimeSource

internal const val STARTUP_LOG_NAME = "startup.log"

/** A thread that keeps failing must not fill the disk. */
private const val MAX_LOG_BYTES = 1L shl 20

/** Cause chains can loop. */
private const val MAX_CAUSES = 20

/**
 * The steps this launch reached, rewritten in [file] on every launch. Each step is on disk before the next one runs, so
 * a native crash still leaves the last step reached.
 */
internal class StartupLog(val file: File) {
    private val started = TimeSource.Monotonic.markNow()

    fun start() {
        val os = listOf("os.name", "os.version", "os.arch").joinToString(" ") { System.getProperty(it).orEmpty() }
        val app = "${DesktopBuildConfig.VERSION_NAME} (${DesktopBuildConfig.VERSION_CODE})"
        write {
            createMissingOwnerOnlyDirectories(file.absoluteFile.parentFile)
            ensureOwnerOnlyFile(file)
            file.writeText("Meshtastic Desktop $app, $os, Java ${Runtime.version()}\n")
        }
    }

    fun step(name: String) = append("${started.elapsedNow().inWholeMilliseconds} ms: $name")

    fun fail(cause: Throwable) {
        if (file.length() < MAX_LOG_BYTES) step("failed\n${cause.stackTraceToString()}")
    }

    private fun append(line: String) = write { file.appendText("$line\n") }

    private fun write(block: () -> Unit) {
        try {
            block()
        } catch (e: IOException) {
            Logger.w(e) { "Could not write the startup log" }
        }
    }
}

/** Runs the app with every uncaught exception logged; one that ends [app] is shown before the process exits. */
internal fun runWithStartupLog(app: (StartupLog) -> Unit) {
    // Resolving the data directory first restricts the default location before any store writes into it.
    val startupLog = StartupLog(File(desktopDataDir(), STARTUP_LOG_NAME))
    // The packaged app has no console, so what these print there reaches nobody.
    Thread.setDefaultUncaughtExceptionHandler { _, e ->
        startupLog.fail(e)
        Logger.e(e) { "Uncaught exception" }
    }
    try {
        startupLog.start()
        app(startupLog)
    } catch (@Suppress("TooGenericExceptionCaught") e: Throwable) {
        startupLog.fail(e)
        Logger.e(e) { "Meshtastic Desktop — Failed" }
        showFatalError(e, startupLog.file)
        exitProcess(1)
    }
}

/** Swing and plain English: Compose's windows and its string resources both need Skiko, which may be what failed. */
private fun showFatalError(cause: Throwable, log: File) {
    val root = generateSequence(cause) { it.cause }.take(MAX_CAUSES).last()
    val message = "Meshtastic Desktop stopped because of an error. The details are in\n${log.path}\n\n$root"
    // The version keeps scripts that wait for the main window's exact title from taking this for it.
    val title = "$APP_WINDOW_TITLE ${DesktopBuildConfig.VERSION_NAME}"
    runCatching { JOptionPane.showMessageDialog(null, message, title, JOptionPane.ERROR_MESSAGE) }
        .onFailure { Logger.w(it) { "Could not show the fatal error" } }
}
