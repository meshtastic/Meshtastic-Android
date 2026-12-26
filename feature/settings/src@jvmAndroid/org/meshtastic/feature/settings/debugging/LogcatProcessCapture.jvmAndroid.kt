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

import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Floor for the grace given to the reader thread to observe the closed pipe after the process ends or is destroyed. */
private const val DRAIN_GRACE_MILLIS = 1_000L

/** Grace given to a forcibly destroyed child to exit before the capture hands back its result. */
private const val REAP_GRACE_MILLIS = 5_000L

/** Bounded wait that treats an interrupt as "cut the wait short": the caller's interrupt flag is restored, not lost. */
private fun joinGracefully(thread: Thread, millis: Long) {
    try {
        thread.join(millis)
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
    }
}

/**
 * Runs [argv] with the wait bound applied to the whole capture: the merged stream is drained on a side thread while the
 * process runs, so a process that never closes its output has termination requested when its wait ends without an exit
 * instead of blocking the caller on an unbounded stream read. Cleanup requests termination even if the drain cannot
 * start. The reap wait is bounded, so a termination request does not guarantee the child exited.
 */
internal fun runBoundedLogcatCapture(argv: List<String>, timeoutSeconds: Long): LogcatProcessResult = try {
    runBoundedLogcatCapture(ProcessBuilder(argv).redirectErrorStream(true).start(), timeoutSeconds)
} catch (e: IOException) {
    LogcatProcessResult.LaunchFailed(e)
}

/**
 * Bounded run of an already-started [process] whose stderr was merged into stdout via
 * [ProcessBuilder.redirectErrorStream]. Interruption of the waiting thread is treated as a timeout: the child's
 * termination is requested and the partial output stands. An interrupt that lands as the child exits is not a timeout:
 * the completed capture is reported as [LogcatProcessResult.Finished] with its full output. A capture is finished only
 * when its reader reached the end of the stream; a reader that stops short — still draining past its grace, or stopped
 * early on a torn-down pipe — leaves an [LogcatProcessResult.Incomplete] capture carrying the entries collected so far.
 */
internal fun runBoundedLogcatCapture(process: Process, timeoutSeconds: Long): LogcatProcessResult {
    // The budget is anchored on the monotonic clock, not the wall clock: an adjustment mid-capture (NTP step, manual
    // change) must not stretch or shrink the wait or the drain grace.
    val startedAtNanos = System.nanoTime()

    /** The capture's remaining budget from the monotonic anchor. */
    fun remainingNanos(): Long = TimeUnit.SECONDS.toNanos(timeoutSeconds) - (System.nanoTime() - startedAtNanos)

    // The reader's grace is the capture's remaining budget with [DRAIN_GRACE_MILLIS] as the floor, not a fixed short
    // constant: under load (a starved CI runner) a fixed grace raced the reader thread's start and read loop and
    // silently dropped a finished capture's output. The honest worst case is therefore the wait budget plus the
    // pre-wait overhead (starting the drain), the [REAP_GRACE_MILLIS] reap and that drain floor — not the deadline
    // alone.
    fun drainGraceMillis(): Long = maxOf(DRAIN_GRACE_MILLIS, TimeUnit.NANOSECONDS.toMillis(remainingNanos()))

    // StringBuffer, not StringBuilder: the reader thread appends while the caller may snapshot after the drain grace
    // expires.
    val output = StringBuffer()
    val eofSeen = AtomicBoolean(false)
    try {
        // The drain starts inside the cleanup scope: if its thread cannot start, the finally below still requests the
        // child's termination and closes the stream, and the failure propagates to the caller.
        val drain = startStreamDrain(process, output, eofSeen)
        var interrupted = false
        val finished =
            try {
                process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            } catch (_: InterruptedException) {
                interrupted = true
                // An interrupt racing the child's exit is not a timeout: the capture completed and must report
                // Finished with its full output, not TimedOut. Whether the child is alive or not, the interrupt
                // flag is consumed here instead of restored: a set flag would end the reap wait and the drain
                // join immediately and return a capture whose child or reader still runs. The flag is restored
                // once, below, after the bounded cleanup has completed. This also consumes a flag set before the
                // wait (a caller interrupt that landed early, or a test's synthetic InterruptedException), which
                // the mechanism itself does not consume.
                Thread.interrupted()
                !process.isAlive
            }
        if (!finished) {
            process.destroyForcibly()
            // destroyForcibly only signals the kill; the bounded wait gives the child its reap grace, but that wait
            // can time out or be interrupted, so a returned capture does not guarantee the child was reaped. An
            // interrupt landing here is consumed, not restored: the caller's flag is restored once, below, after the
            // bounded cleanup is done.
            try {
                process.waitFor(REAP_GRACE_MILLIS, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                interrupted = true
                Thread.interrupted()
            }
        }
        // An already-exited child can return true from waitFor without clearing a pending interrupt. Don't let that
        // flag end the reader's grace before it has a chance to reach EOF.
        if (Thread.interrupted()) interrupted = true
        joinGracefully(drain, drainGraceMillis())
        if (interrupted) {
            Thread.currentThread().interrupt()
        }
        // Classification, unfinished wait first: a wait that ends without the child exiting — expired or interrupted —
        // is a timed-out capture regardless of what the reader saw; a completed wait is a finished capture only when
        // the reader reached the end of the stream, and a reader that stopped short — still draining past its grace,
        // or stopped early — leaves an incomplete capture whose entries collected so far stand.
        return when {
            !finished -> LogcatProcessResult.TimedOut(output.toString())
            eofSeen.get() -> LogcatProcessResult.Finished(exitCode = process.exitValue(), output = output.toString())
            else -> LogcatProcessResult.Incomplete(output.toString())
        }
    } finally {
        // Already-exited processes ignore this; a wedged one is killed here, and closing the stream releases a drain
        // the grace join gave up waiting for.
        process.destroyForcibly()
        try {
            process.inputStream.close()
        } catch (_: IOException) {
            // The close can hit a pipe the destroyed child already tore down; it must not mask the classified result.
        }
    }
}

/**
 * Drains [process]'s merged stream into [output] on a daemon thread, publishing the end of the stream via [eofSeen]:
 * the flag is set only when the reader actually read to the end, so a drain that is still running or stopped early
 * leaves it unset and its capture incomplete. The collected bytes stand either way.
 */
private fun startStreamDrain(process: Process, output: StringBuffer, eofSeen: AtomicBoolean): Thread =
    thread(isDaemon = true) {
        try {
            process.inputStream.bufferedReader().use { reader ->
                val buffer = CharArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val read = reader.read(buffer)
                    if (read < 0) {
                        eofSeen.set(true)
                        break
                    }
                    if (read > 0) output.append(buffer, 0, read)
                }
            }
        } catch (_: IOException) {
            // The pipe was torn down by destroyForcibly() or close(), or the reader stopped before the end of the
            // stream; the output collected so far stands and the missing flag classifies the capture as incomplete.
        }
    }
