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
package org.meshtastic.feature.node.component

import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.pluralStringResource
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.plurals_seconds
import org.meshtastic.core.ui.component.LabelTooltipBox

internal const val COOL_DOWN_TIME_MS = 30000L
internal const val REQUEST_NEIGHBORS_COOL_DOWN_TIME_MS = 180000L // 3 minutes

/** An icon button that counts down after a request. [label] names it while the countdown stands in for [content]. */
@Suppress("LongParameterList")
@Composable
@NonRestartableComposable
fun CooldownIconButton(
    onClick: () -> Unit,
    label: String,
    cooldownTimestamp: Long?,
    modifier: Modifier = Modifier,
    cooldownDuration: Long = COOL_DOWN_TIME_MS,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    content: @Composable () -> Unit,
) = CooldownBaseButton(
    onClick = onClick,
    label = label,
    cooldownTimestamp = cooldownTimestamp,
    cooldownDuration = cooldownDuration,
    modifier = modifier,
    outlined = false,
    onLongClick = onLongClick,
    onLongClickLabel = onLongClickLabel,
    content = content,
)

@Suppress("LongParameterList")
@Composable
@NonRestartableComposable
fun CooldownOutlinedIconButton(
    onClick: () -> Unit,
    label: String,
    cooldownTimestamp: Long?,
    modifier: Modifier = Modifier,
    cooldownDuration: Long = COOL_DOWN_TIME_MS,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    content: @Composable () -> Unit,
) {
    CooldownBaseButton(
        onClick = onClick,
        label = label,
        cooldownTimestamp = cooldownTimestamp,
        cooldownDuration = cooldownDuration,
        modifier = modifier,
        outlined = true,
        onLongClick = onLongClick,
        onLongClickLabel = onLongClickLabel,
        content = content,
    )
}

private const val TICK = 100L
private const val MS_PER_SECOND = 1000L

/** Whole seconds left until [endTime], rounded up so the last second still reads 1; 0 once it has passed. */
internal fun cooldownSecondsLeft(endTime: Long): Long =
    ((endTime - nowMillis).coerceAtLeast(0L) + MS_PER_SECOND - 1) / MS_PER_SECOND

@Suppress("LongParameterList")
@Composable
private fun CooldownBaseButton(
    onClick: () -> Unit,
    label: String,
    cooldownTimestamp: Long?,
    cooldownDuration: Long,
    modifier: Modifier = Modifier,
    outlined: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    content: @Composable () -> Unit,
) {
    var progress by remember { mutableStateOf(0f) }
    var remainingSeconds by remember { mutableLongStateOf(0L) }
    var isCoolingDown by remember { mutableStateOf(false) }

    LaunchedEffect(cooldownTimestamp, cooldownDuration) {
        val endTime = (cooldownTimestamp ?: 0L) + cooldownDuration
        isCoolingDown = nowMillis < endTime

        while (isCoolingDown) {
            val remainingTime = endTime - nowMillis
            if (remainingTime <= 0) break
            progress = (remainingTime.toFloat() / cooldownDuration).coerceIn(0f, 1f)
            remainingSeconds = cooldownSecondsLeft(endTime)
            delay(TICK)
            isCoolingDown = nowMillis < endTime
        }
        progress = 0f
        isCoolingDown = false
    }

    val buttonContent: @Composable () -> Unit = {
        if (isCoolingDown) {
            // The seconds left say when the radio will take the next request, before it would refuse one.
            val seconds = remainingSeconds.toInt()
            val description = "$label, ${pluralStringResource(Res.plurals.plurals_seconds, seconds, seconds)}"
            Box(modifier = Modifier.clearAndSetSemantics { contentDescription = description }) {
                LabelTooltipBox(text = label) {
                    Box(contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            progress = { progress },
                            // 28dp: the ring encloses the countdown digits inside the icon button.
                            modifier = Modifier.size(28.dp),
                            strokeCap = StrokeCap.Round,
                        )
                        Text(text = seconds.toString(), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        } else {
            content()
        }
    }

    val enabled = !isCoolingDown
    when {
        onLongClick != null -> {
            LongPressCooldownIconButton(
                onClick = onClick,
                enabled = enabled,
                outlined = outlined,
                onLongClick = onLongClick,
                onLongClickLabel = onLongClickLabel,
                modifier = modifier,
                content = buttonContent,
            )
        }

        outlined -> {
            OutlinedIconButton(
                onClick = onClick,
                enabled = enabled,
                modifier = modifier,
                content = buttonContent,
            )
        }

        else -> {
            IconButton(
                onClick = onClick,
                enabled = enabled,
                modifier = modifier,
                content = buttonContent,
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun LongPressCooldownIconButton(
    onClick: () -> Unit,
    enabled: Boolean,
    outlined: Boolean,
    onLongClick: () -> Unit,
    onLongClickLabel: String?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val borderColor =
        if (enabled) {
            MaterialTheme.colorScheme.outline
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_BORDER_ALPHA)
        }
    val contentColor =
        if (enabled) {
            LocalContentColor.current
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_CONTENT_ALPHA)
        }
    Box(
        modifier =
        modifier
            .size(ICON_BUTTON_TOUCH_TARGET)
            .clip(CircleShape)
            .combinedClickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
                onLongClick = if (enabled) onLongClick else null,
                onLongClickLabel = if (enabled) onLongClickLabel else null,
            )
            .onSecondaryClick(enabled = enabled, onSecondaryClick = onLongClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
            Modifier.size(ICON_BUTTON_SIZE)
                .then(if (outlined) Modifier.border(1.dp, borderColor, CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(LocalContentColor provides contentColor) { content() }
        }
    }
}

private val ICON_BUTTON_SIZE = 40.dp
private val ICON_BUTTON_TOUCH_TARGET = 48.dp
private const val DISABLED_BORDER_ALPHA = 0.12f
private const val DISABLED_CONTENT_ALPHA = 0.38f
