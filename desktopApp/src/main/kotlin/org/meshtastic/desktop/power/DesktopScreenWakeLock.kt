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
package org.meshtastic.desktop.power

import co.touchlab.kermit.Logger
import com.sun.jna.Library
import com.sun.jna.Native
import org.meshtastic.core.common.util.safeCatchingAll
import org.meshtastic.core.ui.util.ScreenWakeLock
import java.lang.ProcessBuilder.Redirect
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/**
 * Keeps the machine awake while any screen holds a handle: the system and display on Windows and macOS, the session's
 * idle and suspend on Linux. Overlapping holders share one hold, which starts with the first and ends with the last.
 */
internal class DesktopScreenWakeLock(private val startHold: () -> AutoCloseable? = ::platformHold) : ScreenWakeLock {
    private var holders = 0
    private var hold: AutoCloseable? = null

    @Synchronized
    override fun acquire(): AutoCloseable {
        if (holders++ == 0) hold = startHold()
        var closed = false
        return AutoCloseable {
            synchronized(this) {
                if (!closed) {
                    closed = true
                    if (--holders == 0) {
                        hold?.close()
                        hold = null
                    }
                }
            }
        }
    }
}

private fun platformHold(): AutoCloseable? {
    val os = System.getProperty("os.name").orEmpty()
    val pid = ProcessHandle.current().pid().toString()
    // JNA reports a missing native library as an Error, not an Exception.
    return safeCatchingAll {
        when {
            os.startsWith("Windows") -> windowsHold()

            // -w ties the hold to this process, so a crash cannot leave the machine held awake.
            os.startsWith("Mac") -> processHold("caffeinate", "-d", "-i", "-w", pid)

            else -> processHold(*linuxInhibitCommand(System.getenv("XDG_CURRENT_DESKTOP").orEmpty(), pid))
        }
    }
        .onFailure { Logger.w(it) { "Could not keep the system awake" } }
        .getOrNull()
}

/**
 * GNOME and KDE blank and suspend on their own idle timers, which only their session inhibitors hold off; logind's idle
 * inhibitor covers any other desktop. The held command exits with this process, so a crash cannot leave a hold behind.
 */
internal fun linuxInhibitCommand(desktop: String, pid: String): Array<String> {
    val waitForApp = arrayOf("tail", "--pid=$pid", "-f", "/dev/null")
    val desktops = desktop.split(':').map { it.trim().uppercase() }
    return when {
        "GNOME" in desktops ->
            arrayOf("gnome-session-inhibit", "--inhibit", "idle:suspend", "--reason", WHY, "--app-id", WHO) + waitForApp

        "KDE" in desktops -> arrayOf("kde-inhibit", "--power", "--screenSaver") + waitForApp

        else -> arrayOf("systemd-inhibit", "--what=idle", "--who=$WHO", "--why=$WHY", "--mode=block") + waitForApp
    }
}

private const val WHO = "Meshtastic"
private const val WHY = "Keeping the screen awake"

private fun processHold(vararg command: String): AutoCloseable {
    val process = ProcessBuilder(*command).redirectOutput(Redirect.DISCARD).redirectError(Redirect.DISCARD).start()
    return AutoCloseable {
        // Some wrappers (kde-inhibit) do not pass termination on to the command they run.
        process.descendants().forEach { it.destroy() }
        process.destroy()
    }
}

@Suppress("FunctionNaming", "ktlint:standard:function-naming")
private interface Kernel32 : Library {
    fun SetThreadExecutionState(flags: Int): Int
}

// The execution state belongs to the thread that set it, so one thread holds it and clears it on release.
private fun windowsHold(): AutoCloseable {
    val kernel = Native.load("kernel32", Kernel32::class.java)
    val released = CountDownLatch(1)
    thread(isDaemon = true, name = "keep-awake") {
        safeCatchingAll {
            kernel.SetThreadExecutionState(ES_CONTINUOUS or ES_SYSTEM_REQUIRED or ES_DISPLAY_REQUIRED)
            released.await()
            kernel.SetThreadExecutionState(ES_CONTINUOUS)
        }
            .onFailure { Logger.w(it) { "Could not keep the system awake" } }
    }
    return AutoCloseable { released.countDown() }
}

private const val ES_CONTINUOUS = 0x80000000.toInt()
private const val ES_SYSTEM_REQUIRED = 0x00000001
private const val ES_DISPLAY_REQUIRED = 0x00000002
