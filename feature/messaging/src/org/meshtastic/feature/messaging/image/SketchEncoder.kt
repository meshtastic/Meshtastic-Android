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

package org.meshtastic.feature.messaging.image

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield
import org.meshtastic.kim4.Im4EncodeOptions
import org.meshtastic.kim4.Im4EncodeOptionsBuilder
import org.meshtastic.kim4.Im4EncodeResult
import org.meshtastic.kim4.Im4EncodeSession
import org.meshtastic.kim4.Im4Encoder
import org.meshtastic.kim4.Im4Sketch

/** Starts an encode. The app uses [RestartingEncoder]; a test puts its own sessions here. */
fun interface SketchEncoder {
    fun start(sketch: Im4Sketch, options: Im4EncodeOptions): Im4EncodeSession

    /** As [start], for an edit of the sketch of [previous], which was given the same [options]. */
    fun restart(previous: Im4EncodeSession, sketch: Im4Sketch, options: Im4EncodeOptions): Im4EncodeSession =
        start(sketch, options)
}

/** [Im4Encoder], which reuses the photo work of the previous session. */
internal object RestartingEncoder : SketchEncoder {
    override fun start(sketch: Im4Sketch, options: Im4EncodeOptions) = Im4Encoder.start(sketch, options)

    override fun restart(previous: Im4EncodeSession, sketch: Im4Sketch, options: Im4EncodeOptions) =
        previous.restart(sketch)
}

private fun ImageSnapshot.encodeOptions(maxBytes: Int) =
    Im4EncodeOptionsBuilder(maxBytes).apply { look(this@encodeOptions.look) }.build()

/** The encodes of one editor's sketch, each picking up from the one before. */
internal class EncodeChain(private val encoder: SketchEncoder) {
    // Held while a session is advanced, so that none is restarted from while it is still inside a step.
    private val mutex = Mutex()
    private var last: Pair<Im4EncodeOptions, Im4EncodeSession>? = null

    suspend fun run(sketch: ImageSnapshot, maxBytes: Int, publish: (Im4EncodeSession) -> Unit) {
        mutex.withLock {
            val options = sketch.encodeOptions(maxBytes)
            val previous =
                last?.takeIf { (used, _) -> used.look == options.look && used.maxBytes == options.maxBytes }?.second
            val built = sketch.toSketch()
            val session =
                if (previous == null) {
                    encoder.start(built, options)
                } else {
                    encoder.restart(previous, built, options)
                }
            last = options to session
            session.drive(publish = publish)
        }
    }
}

/**
 * Encodes [sketch] while [wanted] says so of the latest result, by default to the end, reporting every better one. The
 * encoder is left to choose the colors, so that every alternative stays on offer. Canceling the caller cancels the
 * session, which stops the step in progress.
 */
internal suspend fun SketchEncoder.run(
    sketch: ImageSnapshot,
    maxBytes: Int,
    wanted: (Im4EncodeResult) -> Boolean = { true },
    publish: (Im4EncodeSession) -> Unit,
): Im4EncodeResult = start(sketch.toSketch(), sketch.encodeOptions(maxBytes)).drive(wanted, publish)

private suspend fun Im4EncodeSession.drive(
    wanted: (Im4EncodeResult) -> Boolean = { true },
    publish: (Im4EncodeSession) -> Unit,
): Im4EncodeResult = coroutineScope {
    val session = this@drive
    // Unconfined and started at once, so that it runs on the canceling thread while this one is inside a step.
    val canceller =
        launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                session.cancel()
            }
        }
    while (!session.isFinished && wanted(session.result)) {
        if (session.advance()) publish(session)
        yield()
    }
    // A session may set isRefined on a step that reports no change.
    publish(session)
    canceller.cancel()
    session.result
}
