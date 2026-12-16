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
package org.meshtastic.core.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.air_quality_icon
import org.meshtastic.core.resources.close
import org.meshtastic.core.resources.iaq_level_excellent
import org.meshtastic.core.resources.iaq_level_extremely_polluted
import org.meshtastic.core.resources.iaq_level_good
import org.meshtastic.core.resources.iaq_level_heavily_polluted
import org.meshtastic.core.resources.iaq_level_lightly_polluted
import org.meshtastic.core.resources.iaq_level_moderately_polluted
import org.meshtastic.core.resources.iaq_level_range
import org.meshtastic.core.resources.iaq_level_range_open
import org.meshtastic.core.resources.iaq_level_severely_polluted
import org.meshtastic.core.resources.iaq_value
import org.meshtastic.core.resources.indoor_air_quality_iaq
import org.meshtastic.core.resources.preview_dot
import org.meshtastic.core.resources.preview_gauge
import org.meshtastic.core.resources.preview_gradient
import org.meshtastic.core.resources.preview_pill
import org.meshtastic.core.resources.preview_text
import org.meshtastic.core.resources.show_iaq_legend
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.ThumbUp
import org.meshtastic.core.ui.icon.Warning
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.core.ui.theme.AqiSeverityColors
import org.meshtastic.core.ui.theme.IAQColors
import org.meshtastic.core.ui.theme.IAQColors.IAQExcellent
import org.meshtastic.core.ui.theme.IAQColors.IAQExtremelyPolluted
import org.meshtastic.core.ui.theme.IAQColors.IAQGood
import org.meshtastic.core.ui.theme.IAQColors.IAQHeavilyPolluted
import org.meshtastic.core.ui.theme.IAQColors.IAQLightlyPolluted
import org.meshtastic.core.ui.theme.IAQColors.IAQModeratelyPolluted
import org.meshtastic.core.ui.theme.IAQColors.IAQSeverelyPolluted

private const val DARK_SURFACE_LUMINANCE = 0.5f

@Suppress("MagicNumber")
enum class Iaq(val color: Color, val tones: AqiSeverityColors.Tones, val label: StringResource, val range: IntRange) {
    Excellent(IAQExcellent, IAQColors.Text.Excellent, Res.string.iaq_level_excellent, 0..50),
    Good(IAQGood, IAQColors.Text.Good, Res.string.iaq_level_good, 51..100),
    LightlyPolluted(
        IAQLightlyPolluted,
        IAQColors.Text.LightlyPolluted,
        Res.string.iaq_level_lightly_polluted,
        101..150,
    ),
    ModeratelyPolluted(
        IAQModeratelyPolluted,
        IAQColors.Text.ModeratelyPolluted,
        Res.string.iaq_level_moderately_polluted,
        151..200,
    ),
    HeavilyPolluted(
        IAQHeavilyPolluted,
        IAQColors.Text.HeavilyPolluted,
        Res.string.iaq_level_heavily_polluted,
        201..250,
    ),
    SeverelyPolluted(
        IAQSeverelyPolluted,
        IAQColors.Text.SeverelyPolluted,
        Res.string.iaq_level_severely_polluted,
        251..350,
    ),
    ExtremelyPolluted(
        IAQExtremelyPolluted,
        IAQColors.Text.ExtremelyPolluted,
        Res.string.iaq_level_extremely_polluted,
        351..Int.MAX_VALUE,
    ),
    ;

    /** The text tone for [darkTheme], legible on `surface` and `surfaceVariant`; [color] is the pill and dot fill. */
    fun textColorFor(darkTheme: Boolean): Color = if (darkTheme) tones.dark else tones.light

    /** The text tone for the applied theme, resolved from the surface in use as `PmAqiSeverity.color` does. */
    @Composable
    fun textColor(): Color = textColorFor(MaterialTheme.colorScheme.surface.luminance() < DARK_SURFACE_LUMINANCE)
}

fun getIaq(iaq: Int): Iaq? = when {
    iaq == Int.MIN_VALUE -> null
    iaq in Iaq.Excellent.range -> Iaq.Excellent
    iaq in Iaq.Good.range -> Iaq.Good
    iaq in Iaq.LightlyPolluted.range -> Iaq.LightlyPolluted
    iaq in Iaq.ModeratelyPolluted.range -> Iaq.ModeratelyPolluted
    iaq in Iaq.HeavilyPolluted.range -> Iaq.HeavilyPolluted
    iaq in Iaq.SeverelyPolluted.range -> Iaq.SeverelyPolluted
    else -> Iaq.ExtremelyPolluted
}

@Composable
private fun iaqDescriptionWithRange(iaqEnum: Iaq): String = if (iaqEnum.range.last == Int.MAX_VALUE) {
    stringResource(Res.string.iaq_level_range_open, stringResource(iaqEnum.label), iaqEnum.range.first)
} else {
    stringResource(
        Res.string.iaq_level_range,
        stringResource(iaqEnum.label),
        iaqEnum.range.first,
        iaqEnum.range.last,
    )
}

enum class IaqDisplayMode {
    Pill,
    Dot,
    Text,
    Gauge,
    Gradient,
}

@Suppress("LongMethod", "UnusedPrivateProperty")
@Composable
fun IndoorAirQuality(iaq: Int?, displayMode: IaqDisplayMode = IaqDisplayMode.Pill) {
    if (iaq == null || iaq == Int.MIN_VALUE) {
        return
    }
    var isLegendOpen by remember { mutableStateOf(false) }
    val iaqEnum = getIaq(iaq)
    if (iaqEnum != null) {
        Column {
            when (displayMode) {
                IaqDisplayMode.Pill -> {
                    val legendLabel = stringResource(Res.string.show_iaq_legend)
                    Box(
                        modifier =
                        Modifier.clip(RoundedCornerShape(10.dp))
                            .background(iaqEnum.color)
                            .width(125.dp)
                            .height(30.dp)
                            .clickable(
                                onClickLabel = legendLabel,
                                role = Role.Button,
                                onClick = { isLegendOpen = true },
                            ),
                    ) {
                        Row(
                            modifier = Modifier.padding(4.dp).align(Alignment.CenterStart),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(Res.string.iaq_value, iaq),
                                color = Color.White,
                                style = MaterialTheme.typography.bodyLargeEmphasized,
                            )
                            Icon(
                                imageVector =
                                if (iaqEnum.range.first < 100) MeshtasticIcons.ThumbUp else MeshtasticIcons.Warning,
                                contentDescription = stringResource(Res.string.air_quality_icon),
                                tint = Color.White,
                            )
                        }
                    }
                }

                IaqDisplayMode.Dot -> {
                    val legendLabel = stringResource(Res.string.show_iaq_legend)
                    Column(
                        modifier =
                        Modifier.clickable(
                            onClickLabel = legendLabel,
                            role = Role.Button,
                            onClick = { isLegendOpen = true },
                        ),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(text = "$iaq")
                            Spacer(modifier = Modifier.width(4.dp))
                            Box(modifier = Modifier.size(10.dp).background(iaqEnum.color, shape = CircleShape))
                        }
                    }
                }

                IaqDisplayMode.Text -> {
                    val legendLabel = stringResource(Res.string.show_iaq_legend)
                    Text(
                        text = iaqDescriptionWithRange(iaqEnum),
                        style = MaterialTheme.typography.bodySmall,
                        modifier =
                        Modifier.clickable(
                            onClickLabel = legendLabel,
                            role = Role.Button,
                            onClick = { isLegendOpen = true },
                        ),
                    )
                }

                IaqDisplayMode.Gauge -> {
                    val legendLabel = stringResource(Res.string.show_iaq_legend)
                    CircularProgressIndicator(
                        progress = { iaq / 500f },
                        modifier =
                        Modifier.minimumInteractiveComponentSize()
                            .clickable(
                                onClickLabel = legendLabel,
                                role = Role.Button,
                                onClick = { isLegendOpen = true },
                            ),
                        color = iaqEnum.color,
                    )
                    Text(text = stringResource(iaqEnum.label))
                }

                IaqDisplayMode.Gradient -> {
                    val legendLabel = stringResource(Res.string.show_iaq_legend)
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier =
                        Modifier.clickable(
                            onClickLabel = legendLabel,
                            role = Role.Button,
                            onClick = { isLegendOpen = true },
                        ),
                    ) {
                        LinearProgressIndicator(
                            progress = { iaq / 500f },
                            modifier = Modifier.fillMaxWidth(),
                            color = iaqEnum.color,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(iaqEnum.label), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (isLegendOpen) {
                MeshtasticDialog(
                    onDismiss = { isLegendOpen = false },
                    dismissText = stringResource(Res.string.close),
                    title = stringResource(Res.string.indoor_air_quality_iaq),
                    text = { IAQScale() },
                )
            }
        }
    }
}

@Composable
fun IAQScale(modifier: Modifier = Modifier) {
    Column(modifier = modifier.padding(16.dp), horizontalAlignment = Alignment.Start) {
        Spacer(modifier = Modifier.height(16.dp))
        for (iaq in Iaq.entries) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.size(20.dp, 15.dp).clip(RoundedCornerShape(5.dp)).background(iaq.color))
                Spacer(modifier = Modifier.width(8.dp))
                Text(iaqDescriptionWithRange(iaq), style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

@Preview(showBackground = true)
@Composable
fun IAQScalePreview() {
    AppTheme { IAQScale() }
}

@Suppress("LongMethod")
@Preview(showBackground = true)
@Composable
private fun IndoorAirQualityPreview() {
    AppTheme {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(Res.string.preview_pill), style = MaterialTheme.typography.titleLarge)
            Row {
                IndoorAirQuality(iaq = 6)
                IndoorAirQuality(iaq = 51)
            }
            Row {
                IndoorAirQuality(iaq = 101)
                IndoorAirQuality(iaq = 201)
            }
            Row {
                IndoorAirQuality(iaq = 350)
                IndoorAirQuality(iaq = 351)
            }

            Text(stringResource(Res.string.preview_dot), style = MaterialTheme.typography.titleLarge)
            Row {
                IndoorAirQuality(iaq = 6, displayMode = IaqDisplayMode.Dot)
                IndoorAirQuality(iaq = 51, displayMode = IaqDisplayMode.Dot)
                IndoorAirQuality(iaq = 101, displayMode = IaqDisplayMode.Dot)
                IndoorAirQuality(iaq = 201, displayMode = IaqDisplayMode.Dot)
                IndoorAirQuality(iaq = 350, displayMode = IaqDisplayMode.Dot)
                IndoorAirQuality(iaq = 351, displayMode = IaqDisplayMode.Dot)
            }

            Text(stringResource(Res.string.preview_text), style = MaterialTheme.typography.titleLarge)
            Row {
                IndoorAirQuality(iaq = 6, displayMode = IaqDisplayMode.Text)
                IndoorAirQuality(iaq = 51, displayMode = IaqDisplayMode.Text)
                IndoorAirQuality(iaq = 101, displayMode = IaqDisplayMode.Text)
            }
            Row {
                IndoorAirQuality(iaq = 201, displayMode = IaqDisplayMode.Text)
                IndoorAirQuality(iaq = 350, displayMode = IaqDisplayMode.Text)
                IndoorAirQuality(iaq = 500, displayMode = IaqDisplayMode.Text)
            }

            Text(stringResource(Res.string.preview_gauge), style = MaterialTheme.typography.titleLarge)
            Row {
                IndoorAirQuality(iaq = 6, displayMode = IaqDisplayMode.Gauge)
                IndoorAirQuality(iaq = 51, displayMode = IaqDisplayMode.Gauge)
                IndoorAirQuality(iaq = 101, displayMode = IaqDisplayMode.Gauge)
                IndoorAirQuality(iaq = 151, displayMode = IaqDisplayMode.Gauge)
            }
            Row {
                IndoorAirQuality(iaq = 201, displayMode = IaqDisplayMode.Gauge)
                IndoorAirQuality(iaq = 251, displayMode = IaqDisplayMode.Gauge)
                IndoorAirQuality(iaq = 301, displayMode = IaqDisplayMode.Gauge)
                IndoorAirQuality(iaq = 351, displayMode = IaqDisplayMode.Gauge)
            }
            Row {
                IndoorAirQuality(iaq = 401, displayMode = IaqDisplayMode.Gauge)
                IndoorAirQuality(iaq = 500, displayMode = IaqDisplayMode.Gauge)
            }

            Text(stringResource(Res.string.preview_gradient), style = MaterialTheme.typography.titleLarge)
            IndoorAirQuality(iaq = 6, displayMode = IaqDisplayMode.Gradient)
            IndoorAirQuality(iaq = 51, displayMode = IaqDisplayMode.Gradient)
            IndoorAirQuality(iaq = 101, displayMode = IaqDisplayMode.Gradient)
            IndoorAirQuality(iaq = 201, displayMode = IaqDisplayMode.Gradient)
            IndoorAirQuality(iaq = 351, displayMode = IaqDisplayMode.Gradient)
            IndoorAirQuality(iaq = 401, displayMode = IaqDisplayMode.Gradient)
            IndoorAirQuality(iaq = 500, displayMode = IaqDisplayMode.Gradient)
        }
    }
}
