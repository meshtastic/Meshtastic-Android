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

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.SequenceInputStream
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.Volatile
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The bounded logcat capture mechanics: the wait deadline must bound the whole capture (not follow the stream read),
 * the reader must be released on every exit path, a capture is finished only when its reader reached the end of the
 * stream, and a timed-out capture must request termination and give its child a bounded chance to exit.
 *
 * Every shape except one is a latch-gated fake: progress latches replace sleep margins and each fake's `waitFor` awaits
 * the latches the capture mechanics drive, so the runs are deterministic under load. The one real-child test keeps only
 * the bounded reap — a real child that outlives its deadline and must be gone when the capture returns. A timed-out
 * capture requests its child's termination and reaps within a bounded grace; the reap wait itself can expire, so the
 * timed-out result claims a termination request, never a confirmed exit.
 */
class LogcatProcessCaptureTest {

    @Test
    fun `a finishing capture returns the exit code and the merged output`() {
        val result =
            runBoundedLogcatCapture(ExitedProcess("out-line\nerr-line\n", exitCode = 3), 10)
                as LogcatProcessResult.Finished

        assertEquals(3, result.exitCode)
        assertTrue("out-line" in result.output)
        assertTrue("err-line" in result.output, "the merged stream keeps logcat's diagnostics alongside the entries")
    }

    @Test
    fun `a finished capture is not asked to terminate before its reader reaches the end of the stream`() {
        val process = DrainBeforeCleanupProcess("entry\n")

        val result = runBoundedLogcatCapture(process, 10) as LogcatProcessResult.Finished

        assertEquals(0, result.exitCode)
        assertTrue(
            process.readerFinishedBeforeAnyTerminationRequest,
            "a running capture must not receive a termination request; only final cleanup may send one",
        )
    }

    @Test
    fun `a stalled capture returns within the deadline with the partial output it produced`() {
        val startedAt = System.nanoTime()
        val process = StalledProcess("partial-entry\n")

        val result = runBoundedLogcatCapture(process, 1)

        process.releaseTail()
        val elapsedMillis = (System.nanoTime() - startedAt) / 1_000_000
        assertTrue(
            result is LogcatProcessResult.TimedOut,
            "a capture that never finishes is reported as timed out, not read forever",
        )
        assertTrue("partial-entry" in result.output, "output produced before the stall survives")
        assertTrue(elapsedMillis < 10_000, "the deadline bounds the whole capture, took ${elapsedMillis}ms")
    }

    @Test
    fun `a timed-out capture destroys its child process`() {
        val process = startSleepingChildJvm()

        try {
            val result = runBoundedLogcatCapture(process, 1)

            // Observed before this test's own cleanup can stand in: the capture's termination request must have
            // reaped the child while the capture ran, not after it returned.
            assertTrue(result is LogcatProcessResult.TimedOut)
            assertFalse(process.isAlive, "a terminated capture's child must not outlive the capture")
        } finally {
            process.destroyForcibly()
        }
    }

    @Test
    fun `a naturally expired capture requests termination before its reap wait`() {
        val process = NaturalExpiryProcess()

        val result = runBoundedLogcatCapture(process, 1)

        assertTrue(result is LogcatProcessResult.TimedOut)
        assertEquals(
            listOf("wait expired", "destroy requested", "reap wait"),
            process.events.take(3),
            "the deadline path must request termination itself; cleanup after the result cannot stand in for it",
        )
        assertFalse(process.isAlive, "the termination request ended the capture's child")
    }

    @Test
    fun `an interrupted capture stands down as a timeout and restores the interrupt flag`() {
        val process = InterruptedWaitProcess()
        Thread.currentThread().interrupt()

        val result = runBoundedLogcatCapture(process, 1)

        assertTrue(
            result is LogcatProcessResult.TimedOut,
            "an interrupted wait is treated as a timeout, not an escaping exception, got: $result",
        )
        assertFalse(process.isAlive, "the stand-down destroys the child before the capture returns")
        assertTrue(
            Thread.currentThread().isInterrupted,
            "the caller's interrupt flag is restored, not swallowed",
        )
        Thread.interrupted()
    }

    @Test
    fun `an interrupt racing the child's exit reports the finished capture with its complete output`() {
        val process = ExitedBeforeInterruptProcess("complete-entry\n")
        Thread.currentThread().interrupt()

        val result = runBoundedLogcatCapture(process, 5)

        assertTrue(
            result is LogcatProcessResult.Finished,
            "a capture whose child exited before the interrupt must not export as a timeout, got: $result",
        )
        val finished = result as LogcatProcessResult.Finished
        assertEquals(0, finished.exitCode)
        assertTrue("complete-entry" in finished.output, "the completed capture keeps its full output")
        assertTrue(
            Thread.currentThread().isInterrupted,
            "the caller's interrupt flag is restored, not swallowed",
        )
        Thread.interrupted()
    }

    @Test
    fun `a normal exit with an interrupt pending drains the tail before restoring the flag`() {
        val output = "entry\n".repeat(4096) + "last entry\n"
        val process = LateStreamProcess(output, interruptOnExit = true)

        try {
            val result = runBoundedLogcatCapture(process, 10)
            assertTrue(result is LogcatProcessResult.Finished, "the pending interrupt must not cut the drain short")
            assertEquals(output, result.output)
            assertTrue(Thread.currentThread().isInterrupted, "the caller keeps the interrupt after cleanup")
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun `a reader finishing within the capture budget keeps its output even when it starts late`() {
        val result = runBoundedLogcatCapture(LateStreamProcess("late-entry\n"), 10) as LogcatProcessResult.Finished

        assertEquals(0, result.exitCode)
        assertTrue(
            "late-entry" in result.output,
            "the drain grace must cover a reader that finishes within the capture's budget",
        )
    }

    @Test
    fun `a reader that stops early is an incomplete capture carrying the collected output`() {
        val result = runBoundedLogcatCapture(StoppedReaderProcess("collected-entry\n"), 10)

        assertTrue(
            result is LogcatProcessResult.Incomplete,
            "a reader that stopped without reaching the end of the stream must not export as a finished capture, " +
                "got: $result",
        )
        assertTrue(
            "collected-entry" in (result as LogcatProcessResult.Incomplete).output,
            "the entries collected before the reader stopped are kept",
        )
    }

    @Test
    fun `a reader that outlives its grace is an incomplete capture carrying the collected output`() {
        val process = LaggingTailProcess("partial-entry\n")

        val result = runBoundedLogcatCapture(process, 1)

        process.releaseTail()

        assertTrue(
            result is LogcatProcessResult.Incomplete,
            "a drain past its grace must not export as a finished capture",
        )
        assertTrue(
            "partial-entry" in (result as LogcatProcessResult.Incomplete).output,
            "the entries collected before the grace ran out are kept",
        )
    }

    @Test
    fun `an interrupted capture with a live child reaps it and joins the drain before returning`() {
        val process = SlowToDieProcess("held-entry\n")
        Thread.currentThread().interrupt()

        val result = runBoundedLogcatCapture(process, 10)

        assertTrue(
            result is LogcatProcessResult.TimedOut,
            "an interrupted wait with a live child is a timeout, got: $result",
        )
        assertFalse(process.isAlive, "the bounded reap must complete before the capture returns")
        assertTrue(process.drainCompleted, "the drain join must complete before the capture returns")
        assertTrue(
            Thread.currentThread().isInterrupted,
            "the caller's interrupt flag is restored when the capture returns, not before the cleanup",
        )
        Thread.interrupted()
    }

    @Test
    fun `an unstartable command reports a launch failure`() {
        val result = runBoundedLogcatCapture(listOf("logcat-not-on-path-xyz"), 10)

        assertTrue(result is LogcatProcessResult.LaunchFailed)
    }

    @Test
    fun `the capture wiring runs the plan's argv at the requested timeout`() {
        // 7, not the 5 s default: a wiring that ignored its parameter and delivered the default would still pass 5.
        val (argv, timeout, capture) =
            exportThroughWiring(4321, 7, LogcatProcessResult.Finished(exitCode = 0, output = ""))

        assertEquals(
            LogcatCapturePlan.argv(pid = 4321, lineCap = 5000),
            argv,
            "the capture must execute the plan's explicit buffer set, format, pid scope and cap",
        )
        assertEquals(7L, timeout, "the wiring must run the capture at the caller's wait bound")
        assertEquals(
            "logcat capture failed: pid=4321 exit=0: no entries for this process (restarted or rotated)",
            capture.exportText,
            "the wiring maps the empty capture to its exact loud marker",
        )
        assertEquals(LogcatCaptureStatus.Empty, capture.status, "an empty capture names itself to the viewer")
        assertEquals("", capture.entries, "an empty capture collected no entries")
    }

    @Test
    fun `a finished capture exports logcat's output verbatim`() {
        val output = "12-13 10:00:00.123  4321  4321 D NodeDb: hello\n"

        val (_, _, capture) = exportThroughWiring(4321, 5, LogcatProcessResult.Finished(exitCode = 0, output = output))

        assertEquals(output, capture.exportText, "a successful capture exports the merged stream untouched")
        assertEquals(LogcatCaptureStatus.Plain, capture.status, "a successful capture needs no status line")
        assertEquals(output, capture.entries, "a successful capture's entries are its collected output")
    }

    @Test
    fun `an empty finished capture exports the empty marker`() {
        val (_, _, capture) = exportThroughWiring(4321, 5, LogcatProcessResult.Finished(exitCode = 0, output = " \n"))

        assertEquals(
            "logcat capture failed: pid=4321 exit=0: no entries for this process (restarted or rotated)",
            capture.exportText,
        )
        assertEquals(LogcatCaptureStatus.Empty, capture.status)
        assertEquals("", capture.entries)
    }

    @Test
    fun `a failed capture exports its marker with logcat's diagnostics after it`() {
        val (_, _, capture) =
            exportThroughWiring(4321, 5, LogcatProcessResult.Finished(exitCode = 1, output = "logcat: bad flag\n"))

        assertEquals(
            "logcat capture failed: pid=4321 exit=1: logcat: bad flag\nlogcat: bad flag\n",
            capture.exportText,
        )
        assertEquals(LogcatCaptureStatus.Failed(exitCode = 1), capture.status)
        assertEquals("logcat: bad flag\n", capture.entries, "a failed capture's entries are the collected output")
    }

    @Test
    fun `a launch failure exports the pid and the launcher's message`() {
        val (_, _, capture) =
            exportThroughWiring(4321, 5, LogcatProcessResult.LaunchFailed(IOException("logcat not found")))

        assertEquals("logcat capture failed: pid=4321: logcat not found", capture.exportText)
        assertEquals(LogcatCaptureStatus.Unstartable, capture.status)
        assertEquals("", capture.entries, "an unstartable capture collected no entries")
    }

    @Test
    fun `a timed-out capture exports the termination marker and the partial output`() {
        val output = "12-13 10:00:00.123  4321  4321 D NodeDb: stalled entry\n"

        val (_, _, capture) = exportThroughWiring(4321, 5, LogcatProcessResult.TimedOut(output))

        assertEquals(
            "logcat capture failed: pid=4321: logcat did not finish; its 5s wait expired or was interrupted, " +
                "and termination was requested\n$output",
            capture.exportText,
        )
        assertEquals(LogcatCaptureStatus.TimedOut, capture.status)
        assertEquals(output, capture.entries)
        assertEquals(
            "logcat capture failed: pid=4321: logcat did not finish; its 5s wait expired or was interrupted, " +
                "and termination was requested",
            exportThroughWiring(4321, 5, LogcatProcessResult.TimedOut(" \n")).third.exportText,
            "a blank output exports the marker alone",
        )
    }

    @Test
    fun `an incomplete capture exports the truncation marker and the collected output`() {
        val output = "12-13 10:00:00.123  4321  4321 D NodeDb: collected entry\n"

        val (_, _, capture) = exportThroughWiring(4321, 5, LogcatProcessResult.Incomplete(output))

        assertEquals(
            "logcat capture failed: pid=4321: the capture's reader did not finish; the entries below may be truncated\n$output",
            capture.exportText,
        )
        assertEquals(LogcatCaptureStatus.Incomplete, capture.status)
        assertEquals(output, capture.entries)
        assertEquals(
            "logcat capture failed: pid=4321: the capture's reader did not finish; the entries below may be truncated",
            exportThroughWiring(4321, 5, LogcatProcessResult.Incomplete(" \n")).third.exportText,
            "a blank output exports the marker alone",
        )
    }
}

/**
 * Runs one capture outcome through the wiring with a recording launch, returning the executed argv and the capture view
 * the wiring builds for it.
 */
private fun exportThroughWiring(
    pid: Int,
    timeoutSeconds: Long,
    result: LogcatProcessResult,
): Triple<List<String>, Long, LogcatCapture> {
    var executedArgv: List<String>? = null
    var requestedTimeout: Long? = null
    val capture =
        captureLogcat(pid = pid, timeoutSeconds = timeoutSeconds, lineCap = 5000) { argv, timeout ->
            executedArgv = argv
            requestedTimeout = timeout
            result
        }
    return Triple(
        requireNotNull(executedArgv) { "the wiring never launched a capture" },
        requireNotNull(requestedTimeout) { "the wiring never passed its wait bound to the launch" },
        capture,
    )
}

/** A child that has already exited, whose merged stream is fully available. */
private class ExitedProcess(outputText: String, private val exitCode: Int) : Process() {

    private val stream = ByteArrayInputStream(outputText.toByteArray())

    override fun getInputStream(): InputStream = stream

    override fun isAlive(): Boolean = false

    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = true

    override fun waitFor(): Int = exitCode

    override fun exitValue(): Int = exitCode

    override fun destroy() {}

    override fun getOutputStream(): OutputStream = error("unused by the capture")

    override fun getErrorStream(): InputStream = error("unused by the capture")
}

/**
 * A child whose merged stream releases its first bytes and then wedges, and which never exits on its own: the wait
 * expires because the child stays alive, the shape the deadline exists for. The fake has no sleep margin — its wait
 * awaits the exit latch with the capture's own budget, and the wedged tail read stays blocked until the test releases
 * it once the capture has returned.
 */
private class StalledProcess(outputText: String) : Process() {

    private val exited = CountDownLatch(1)
    private val tailReleased = CountDownLatch(1)
    private val body = ByteArrayInputStream(outputText.toByteArray())

    /** Lets the wedged tail read finish once the capture has returned, so the drain does not leak blocked. */
    fun releaseTail() = tailReleased.countDown()

    override fun isAlive(): Boolean = exited.count > 0

    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = exited.await(timeout, unit)

    override fun waitFor(): Int {
        exited.await()
        return 0
    }

    override fun exitValue(): Int = 0

    override fun destroyForcibly(): Process {
        exited.countDown()
        return this
    }

    override fun destroy() {}

    override fun getInputStream(): InputStream = SequenceInputStream(
        body,
        object : InputStream() {
            override fun read(): Int {
                tailReleased.await()
                return -1
            }
        },
    )

    override fun getOutputStream(): OutputStream = error("unused by the capture")

    override fun getErrorStream(): InputStream = error("unused by the capture")
}

/**
 * A child that is alive when the waiting thread's interrupt lands: the wait reports the interruption instead of the
 * child's exit, and the stand-down must destroy the child and restore the caller's interrupt flag before returning.
 */
private class InterruptedWaitProcess : Process() {

    private val exited = CountDownLatch(1)

    override fun isAlive(): Boolean = exited.count > 0

    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean {
        if (Thread.currentThread().isInterrupted) throw InterruptedException("interrupted while the child is alive")
        return exited.await(timeout, unit)
    }

    override fun waitFor(): Int {
        exited.await()
        return 0
    }

    override fun exitValue(): Int = 0

    override fun destroyForcibly(): Process {
        exited.countDown()
        return this
    }

    override fun destroy() {}

    override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))

    override fun getOutputStream(): OutputStream = error("unused by the capture")

    override fun getErrorStream(): InputStream = error("unused by the capture")
}

/**
 * A child that has already exited while the waiting thread's wait is interrupted — the interrupt-races-exit shape the
 * bounded capture must report as a finished capture with its complete output, never as a timeout.
 */
private class ExitedBeforeInterruptProcess(outputText: String) : Process() {
    private val stream = ByteArrayInputStream(outputText.toByteArray())

    override fun isAlive(): Boolean = false

    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = throw InterruptedException("racing the exit")

    override fun waitFor(): Int = 0

    override fun exitValue(): Int = 0

    override fun destroy() {}

    override fun getOutputStream(): OutputStream = error("unused by the capture")

    override fun getInputStream(): InputStream = stream

    override fun getErrorStream(): InputStream = error("unused by the capture")
}

/**
 * A child that has exited but whose reader thread only reaches the stream once the capture's wait has returned: the
 * first read blocks on [releaseReader], which the fake's wait counts down on its way out, so the reader's whole read
 * loop runs inside the drain-grace join window. The grace must cover such a late reader — the shape a fixed short grace
 * raced under CI load, silently dropping a finished capture's output.
 */
private class LateStreamProcess(outputText: String, private val interruptOnExit: Boolean = false) : Process() {

    private val readerEntered = CountDownLatch(1)
    private val releaseReader = CountDownLatch(1)
    private val body = ByteArrayInputStream(outputText.toByteArray())

    override fun getInputStream(): InputStream = object : InputStream() {
        private val firstRead = AtomicBoolean(true)

        override fun read(): Int {
            if (firstRead.compareAndSet(true, false)) {
                readerEntered.countDown()
                // The reader stays parked until the capture's wait has returned: the grace join, not the wait, must
                // cover its read loop.
                releaseReader.await()
            }
            return body.read()
        }
    }

    override fun isAlive(): Boolean = false

    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean {
        // The wait for the reader's first read is bounded so a capture that never starts its drain fails the test
        // here instead of hanging CI; the parked reader is released on the failure path too, so the drain thread
        // does not leak blocked.
        val readerStarted = readerEntered.await(30, TimeUnit.SECONDS)
        // A completed wait can return true without consuming an interrupt. Hold the reader until that point.
        if (interruptOnExit) Thread.currentThread().interrupt()
        releaseReader.countDown()
        check(readerStarted) { "the capture never started the drain reader within 30s" }
        return true
    }

    override fun waitFor(): Int {
        releaseReader.countDown()
        return 0
    }

    override fun exitValue(): Int = 0

    override fun destroy() {}

    override fun getOutputStream(): OutputStream = error("unused by the capture")

    override fun getErrorStream(): InputStream = error("unused by the capture")
}

/**
 * A reader that stops before the end of the stream: the merged stream yields its bytes and then throws, so the drain
 * ends without the end-of-stream marker. That shape must classify as an incomplete capture carrying the collected
 * output, never as a clean finished one.
 */
private class StoppedReaderProcess(outputText: String) : Process() {

    private val body = ByteArrayInputStream(outputText.toByteArray())

    override fun getInputStream(): InputStream = SequenceInputStream(
        body,
        object : InputStream() {
            override fun read(): Int = throw IOException("the reader stopped before the end of the stream")
        },
    )

    override fun isAlive(): Boolean = false

    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = true

    override fun waitFor(): Int = 0

    override fun exitValue(): Int = 0

    override fun destroy() {}

    override fun getOutputStream(): OutputStream = error("unused by the capture")

    override fun getErrorStream(): InputStream = error("unused by the capture")
}

/**
 * A child that has exited but whose merged stream keeps a tail past the drain grace: the first bytes arrive and the
 * tail read stays blocked on a latch only the test can release — after the capture has classified and returned. The
 * bounded capture must report an incomplete capture carrying the entries it collected, never a clean finished one.
 */
private class LaggingTailProcess(outputText: String) : Process() {

    private val tailReleased = CountDownLatch(1)
    private val body = ByteArrayInputStream(outputText.toByteArray())

    /** Releases the wedged tail read once the capture has returned, so the drain does not leak blocked. */
    fun releaseTail() = tailReleased.countDown()

    override fun getInputStream(): InputStream = SequenceInputStream(
        body,
        object : InputStream() {
            override fun read(): Int {
                tailReleased.await()
                return -1
            }
        },
    )

    override fun isAlive(): Boolean = false

    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = true

    override fun waitFor(): Int = 0

    override fun exitValue(): Int = 0

    override fun destroy() {}

    override fun getOutputStream(): OutputStream = error("unused by the capture")

    override fun getErrorStream(): InputStream = error("unused by the capture")
}

/**
 * A child whose wait is interrupted while it is alive and whose termination is not instant: [destroyForcibly] only arms
 * the kill, and the kill takes effect — and the merged stream releases its content — only once the capture has entered
 * its bounded reap wait, which the fake observes via the [reapEntered] latch. The bounded cleanup (the reap wait, then
 * the drain join) must complete before the capture returns, and the caller's interrupt flag must be set when it returns
 * — restored once, after the cleanup, not before it.
 */
private class SlowToDieProcess(private val outputText: String) : Process() {

    private val reapEntered = CountDownLatch(1)
    private val killed = CountDownLatch(1)
    private val eofDelivered = CountDownLatch(1)
    private val body = ByteArrayInputStream(outputText.toByteArray())

    /** True until the armed kill has taken effect; a real child stays alive for a moment after destroyForcibly. */
    override fun isAlive(): Boolean = killed.count > 0

    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean {
        if (Thread.currentThread().isInterrupted) throw InterruptedException("interrupted while the child is alive")
        // Every wait that gets past the interrupt check is the bounded reap wait: the main wait is interrupted while
        // the child is alive and never reaches here, so the stand-down has a live child to destroy.
        reapEntered.countDown()
        return killed.await(timeout, unit)
    }

    override fun waitFor(): Int {
        killed.await()
        return 0
    }

    override fun exitValue(): Int = 0

    override fun destroyForcibly(): Process {
        // The kill signal only lands once the capture is inside its bounded reap wait, so the reap join cannot
        // return before the child is gone.
        thread(isDaemon = true) {
            reapEntered.await()
            killed.countDown()
        }
        return this
    }

    override fun destroy() {}

    override fun getInputStream(): InputStream = object : InputStream() {
        private val armed = AtomicBoolean(true)

        override fun read(): Int {
            if (armed.compareAndSet(true, false)) {
                // The stream stays held until the kill lands, so the drain can only finish after the reap.
                killed.await()
            }
            val value = body.read()
            if (value < 0) eofDelivered.countDown()
            return value
        }
    }

    /** True once the reader has seen the end of the stream, i.e. the drain joined before the capture returned. */
    val drainCompleted: Boolean
        get() = eofDelivered.count == 0L

    override fun getOutputStream(): OutputStream = error("unused by the capture")

    override fun getErrorStream(): InputStream = error("unused by the capture")
}

/**
 * Starts a real child JVM running [LogcatSleeperForTest], so the timeout test exercises an operating-system process the
 * way the capture does on a device. The executable is the running JVM's own `java`, by absolute path, which resolves
 * identically on every desktop OS — a `sh -c` fixture fails on Windows before the capture ever starts. The child's
 * classpath names the compiled sleeper class's own location plus the kotlin-stdlib jar the runner itself loaded
 * (Kotlin's `main` needs it), so the child loads the sleeper however the runner put the test classes on the classpath.
 * A child that cannot load the sleeper exits immediately and the test fails loudly on its timeout assertion instead of
 * passing for the wrong reason.
 */
private fun startSleepingChildJvm(): Process {
    val classpath =
        listOf(
            jarOrDirectory(LogcatSleeperForTest::class.java),
            jarOrDirectory(kotlin.jvm.internal.Intrinsics::class.java),
        )
            .joinToString(File.pathSeparator)
    val javaHome = System.getProperty("java.home") ?: throw IllegalStateException("java.home is unset")
    val isWindows = System.getProperty("os.name")?.startsWith("Windows", ignoreCase = true) == true
    val java = File(javaHome, "bin/java" + (if (isWindows) ".exe" else ""))
    return ProcessBuilder(
        listOf(java.absolutePath, "-cp", classpath, LogcatSleeperForTest::class.java.name, "60000"),
    )
        .redirectErrorStream(true)
        .start()
}

/** The directory or jar a class was loaded from, for a child JVM's `-cp`. */
private fun jarOrDirectory(cls: Class<*>): String {
    val location =
        cls.protectionDomain.codeSource?.location
            ?: throw IllegalStateException("${cls.name} has no code source; cannot put it on a child's classpath")
    return if (location.protocol == "jar") {
        File(URI(location.path.removeSuffix("!/"))).absolutePath
    } else {
        File(location.toURI()).absolutePath
    }
}

/** Child main for [startSleepingChildJvm]: sleeps for the requested milliseconds and writes nothing. */
private class LogcatSleeperForTest {
    companion object {
        @JvmStatic
        fun main(args: Array<String>) {
            Thread.sleep(args.first().toLong())
        }
    }
}

/**
 * A child whose primary wait expires naturally while the child is alive: the explicit deadline path must request the
 * child's termination itself, before its bounded reap wait. The fake answers the reap wait only once that request
 * exists, so a capture that skips its own termination request fails the ordering assertion immediately instead of
 * passing on the final cleanup's destroy.
 */
private class NaturalExpiryProcess : Process() {

    /** The ordered record of the deadline-path events; every entry is appended from the waiting thread. */
    val events = ArrayList<String>()

    private var destroyRequested = false
    private var reapEntered = false

    override fun isAlive(): Boolean = !destroyRequested

    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean {
        if (reapEntered) {
            events.add("reap wait")
            reapEntered = false
            return destroyRequested
        }
        events.add("wait expired")
        reapEntered = true
        return false
    }

    override fun waitFor(): Int = 0

    override fun exitValue(): Int = 0

    override fun destroyForcibly(): Process {
        events.add("destroy requested")
        destroyRequested = true
        return this
    }

    override fun destroy() {}

    override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))

    override fun getOutputStream(): OutputStream = error("unused by the capture")

    override fun getErrorStream(): InputStream = error("unused by the capture")
}

/** Bound on the fake watcher's wait for the capture's waiting thread to park in its drain join. */
private const val EOF_WATCHER_BOUND_MILLIS = 30_000L

/** Poll cadence of the fake watcher; the release condition is the observed thread state, not this interval. */
private const val EOF_WATCHER_POLL_MILLIS = 1L

/**
 * A child that exits normally and drains to the end of the stream: the capture must complete its drain without any
 * termination request — every [destroyForcibly] on this path is post-classification cleanup, which the fake proves by
 * recording whether the reader had already delivered the end of the stream when the first request arrived. A later end
 * of stream does not change the recorded state, so a capture that destroys before joining the drain cannot pass by
 * delivering the end of stream afterwards.
 */
private class DrainBeforeCleanupProcess(outputText: String) : Process() {

    private val body = ByteArrayInputStream(outputText.toByteArray())
    private val eofDelivered = AtomicBoolean(false)

    /** Holds the stream's end until the capture's waiting thread is parked in its drain join. */
    private val eofGate = CountDownLatch(1)

    /** The reader's end-of-stream state when the first termination request arrived; null while none has. */
    private var eofAtFirstTerminationRequest: Boolean? = null

    /** The capture's waiting thread, recorded where the capture waits. */
    @Volatile private var waitingThread: Thread? = null

    /** True when the reader reached the end of the stream before the first termination request, or none ever came. */
    val readerFinishedBeforeAnyTerminationRequest: Boolean
        get() = synchronized(this) { eofAtFirstTerminationRequest ?: true }

    override fun getInputStream(): InputStream = object : InputStream() {
        override fun read(): Int {
            val value = body.read()
            if (value >= 0) return value
            // The end of the stream stays held until the capture's waiting thread is parked in its drain join: it
            // then precedes the join's return under correct code, and a destroy that precedes the join finds it
            // held.
            eofGate.await()
            eofDelivered.set(true)
            return -1
        }

        override fun close() {
            eofGate.countDown()
        }
    }

    override fun isAlive(): Boolean = false

    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean {
        waitingThread = Thread.currentThread()
        // A daemon watcher with a bound, in the file's hang-guard style: it releases the held end of stream once the
        // waiting thread is parked in the drain join, so the release is driven by the capture's own sequence. The
        // poll cadence carries no evidence; the bound only keeps a pathological run from hanging the test.
        thread(isDaemon = true) {
            val giveUpAt = System.currentTimeMillis() + EOF_WATCHER_BOUND_MILLIS
            while (System.currentTimeMillis() < giveUpAt) {
                val state = waitingThread?.state
                if (state == Thread.State.WAITING || state == Thread.State.TIMED_WAITING) break
                Thread.sleep(EOF_WATCHER_POLL_MILLIS)
            }
            eofGate.countDown()
        }
        return true
    }

    override fun waitFor(): Int = 0

    override fun exitValue(): Int = 0

    override fun destroyForcibly(): Process = synchronized(this) {
        if (eofAtFirstTerminationRequest == null) eofAtFirstTerminationRequest = eofDelivered.get()
        // A request arriving before the drain joined opens the gate on the cleanup path too, so the reader never
        // leaks parked after the capture has returned or thrown.
        eofGate.countDown()
        this
    }

    override fun destroy() {}

    override fun getOutputStream(): OutputStream = error("unused by the capture")

    override fun getErrorStream(): InputStream = error("unused by the capture")
}
