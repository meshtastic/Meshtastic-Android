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
package org.meshtastic.feature.xr

/**
 * Applies [event] at [nowMs]: a higher priority event preempts the held expression, an equal or lower one is dropped
 * until the hold ends, each event waits out its own cooldown, and body clips play at most once per
 * [CHIRPY_CLIP_GAP_MS]. A connection restore always ends the sleepy hold of a loss. Returns the new mood and the
 * reaction to show, null when the event was dropped.
 */
internal fun reduceChirpyMood(
    state: ChirpyMood,
    event: ChirpyMoodEvent,
    nowMs: Long,
): Pair<ChirpyMood, ChirpyReaction?> {
    val mood =
        state.settle(nowMs).let {
            when (event) {
                ChirpyMoodEvent.CONNECTION_LOST -> it.copy(connectionLost = true)
                ChirpyMoodEvent.CONNECTION_RESTORED -> it.copy(connectionLost = false)
                ChirpyMoodEvent.BATTERY_OK -> it.copy(lowBatteryPending = false)
                else -> it
            }
        }
    val last = mood.lastFiredMs[event]
    val cooling = last != null && nowMs - last < event.cooldownMs
    val releases = event == ChirpyMoodEvent.CONNECTION_RESTORED && mood.holding == ChirpyMoodEvent.CONNECTION_LOST
    val outranked = mood.holding != null && mood.holding.ordinal <= event.ordinal && !releases
    val pointless =
        (event == ChirpyMoodEvent.CONNECTION_RESTORED && !state.connectionLost) || event == ChirpyMoodEvent.BATTERY_OK
    val deferred = event == ChirpyMoodEvent.LOW_BATTERY && outranked && !cooling
    if (cooling || outranked || pointless) {
        return mood.copy(lowBatteryPending = mood.lowBatteryPending || deferred) to null
    }
    val clipLast = mood.lastClipMs
    val clip = event.clip?.takeIf { clipLast == null || nowMs - clipLast >= CHIRPY_CLIP_GAP_MS }
    val holdMs = event.holdMs.takeIf { event != ChirpyMoodEvent.CONNECTION_LOST }
    val next =
        mood.copy(
            expression = event.expression,
            holding = event,
            holdUntilMs = holdMs?.let { nowMs + it } ?: Long.MAX_VALUE,
            lastFiredMs = mood.lastFiredMs + (event to nowMs),
            lastClipMs = if (clip != null) nowMs else clipLast,
            lowBatteryPending = mood.lowBatteryPending && event != ChirpyMoodEvent.LOW_BATTERY,
        )
    return next to ChirpyReaction(event.expression, clip, holdMs)
}

/**
 * The mood once a hold run out by [nowMs] reverts: to the sleepy hold while the link is lost, then to a low battery
 * that a hold dropped, else neutral.
 */
internal fun ChirpyMood.settle(nowMs: Long): ChirpyMood = when {
    holding == null || nowMs < holdUntilMs -> this

    connectionLost ->
        copy(
            expression = ChirpyMoodEvent.CONNECTION_LOST.expression,
            holding = ChirpyMoodEvent.CONNECTION_LOST,
            holdUntilMs = Long.MAX_VALUE,
        )

    lowBatteryPending ->
        copy(
            expression = ChirpyMoodEvent.LOW_BATTERY.expression,
            holding = ChirpyMoodEvent.LOW_BATTERY,
            holdUntilMs = nowMs + ChirpyMoodEvent.LOW_BATTERY.holdMs,
            lowBatteryPending = false,
            lastFiredMs = lastFiredMs + (ChirpyMoodEvent.LOW_BATTERY to nowMs),
        )

    else -> copy(expression = ChirpyExpression.NEUTRAL, holding = null)
}

/** Chirpy's expression, what holds it and until when, when each event and the last clip fired, and what waits. */
internal data class ChirpyMood(
    val expression: ChirpyExpression = ChirpyExpression.NEUTRAL,
    val holding: ChirpyMoodEvent? = null,
    val holdUntilMs: Long = 0L,
    val connectionLost: Boolean = false,
    val lastFiredMs: Map<ChirpyMoodEvent, Long> = emptyMap(),
    val lastClipMs: Long? = null,
    val lowBatteryPending: Boolean = false,
)

/** What to show: the expression, a one-shot clip if one may play, and the hold (null holds until restored). */
internal data class ChirpyReaction(val expression: ChirpyExpression, val clip: String?, val holdMs: Long?)

/** A mesh event Chirpy reacts to, highest priority first. */
internal enum class ChirpyMoodEvent(
    val expression: ChirpyExpression,
    val clip: String?,
    val holdMs: Long,
    val cooldownMs: Long,
) {
    ALERT(ChirpyExpression.SURPRISED, CHIRPY_WIGGLE, LONG_HOLD_MS, SHORT_COOLDOWN_MS),
    CONNECTION_LOST(ChirpyExpression.SLEEPY, null, LONG_HOLD_MS, 0L),
    DIRECT_MESSAGE(ChirpyExpression.HEARTS, CHIRPY_HOP, LONG_HOLD_MS, SHORT_COOLDOWN_MS),
    LOW_BATTERY(ChirpyExpression.SLEEPY, null, LONG_HOLD_MS, BATTERY_COOLDOWN_MS),
    MESSAGE(ChirpyExpression.HAPPY, CHIRPY_HOP, SHORT_HOLD_MS, SHORT_COOLDOWN_MS),
    TRACEROUTE_SUCCESS(ChirpyExpression.HAPPY, CHIRPY_WAVE, SHORT_HOLD_MS, SHORT_COOLDOWN_MS),
    CONNECTION_RESTORED(ChirpyExpression.HAPPY, null, SHORT_HOLD_MS, 0L),
    NODE_JOINED(ChirpyExpression.HAPPY, null, SHORT_HOLD_MS, NODE_JOIN_COOLDOWN_MS),

    /** The battery left the low range: shows nothing, only cancels a low battery still waiting to show. */
    BATTERY_OK(ChirpyExpression.NEUTRAL, null, 0L, 0L),
}

internal const val CHIRPY_CLIP_GAP_MS = 20_000L
private const val SHORT_HOLD_MS = 3_000L
private const val LONG_HOLD_MS = 5_000L
private const val SHORT_COOLDOWN_MS = 5_000L
private const val NODE_JOIN_COOLDOWN_MS = 60_000L
private const val BATTERY_COOLDOWN_MS = 600_000L
