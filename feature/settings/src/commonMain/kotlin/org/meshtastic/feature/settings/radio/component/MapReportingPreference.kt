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
package org.meshtastic.feature.settings.radio.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.di.graphAccessor
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.model.util.precisionRadiusMetersOrNull
import org.meshtastic.core.model.util.toDistanceString
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.i_agree
import org.meshtastic.core.resources.i_agree_to_share_my_location
import org.meshtastic.core.resources.map_reporting_consent_header
import org.meshtastic.core.resources.map_reporting_consent_text
import org.meshtastic.core.resources.schema_mapreportsettings_publish_interval_secs
import org.meshtastic.core.resources.schema_mapreportsettings_publish_interval_secs_description
import org.meshtastic.core.resources.schema_mapreportsettings_should_report_location
import org.meshtastic.core.resources.schema_mqtt_map_reporting_enabled
import org.meshtastic.core.resources.schema_mqtt_map_reporting_enabled_description
import org.meshtastic.core.ui.component.SwitchPreference
import org.meshtastic.feature.settings.di.FeatureSettingsCommonAccessors
import org.meshtastic.feature.settings.util.IntervalConfiguration
import org.meshtastic.feature.settings.util.minIntValue
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.publish_interval_secs
import kotlin.math.roundToInt

private const val POSITION_PRECISION_MIN = 12
private const val POSITION_PRECISION_MAX = 15
private const val PUBLISH_INTERVAL_DEFAULT_SECS = 3600

@Suppress("LongMethod")
@Composable
fun MapReportingPreference(
    mapReportingEnabled: Boolean = false,
    onMapReportingEnabledChanged: (Boolean) -> Unit = {},
    shouldReportLocation: Boolean = false,
    onShouldReportLocationChanged: (Boolean) -> Unit = {},
    positionPrecision: Int = 14,
    onPositionPrecisionChanged: (Int) -> Unit = {},
    publishIntervalSecs: Int = PUBLISH_INTERVAL_DEFAULT_SECS,
    onPublishIntervalSecsChanged: (Int) -> Unit = {},
    enabled: Boolean,
) {
    Column {
        // Tracks the switch locally so the consent card can show before the config round-trips; re-keyed on
        // [mapReportingEnabled] so an externally-changed config wins over a stale local toggle.
        var showMapReportingWarning by rememberSaveable(mapReportingEnabled) { mutableStateOf(mapReportingEnabled) }
        SwitchPreference(
            title = stringResource(Res.string.schema_mqtt_map_reporting_enabled),
            modifier = Modifier.settingsField(Res.string.schema_mqtt_map_reporting_enabled),
            summary = stringResource(Res.string.schema_mqtt_map_reporting_enabled_description),
            checked = showMapReportingWarning,
            enabled = enabled,
            onCheckedChange = { checked ->
                showMapReportingWarning = checked
                if (checked && shouldReportLocation) {
                    onMapReportingEnabledChanged(true)
                } else if (!checked) {
                    onMapReportingEnabledChanged(false)
                }
            },
        )
        AnimatedVisibility(showMapReportingWarning) {
            Card(modifier = Modifier.padding(16.dp)) {
                Text(text = stringResource(Res.string.map_reporting_consent_header), modifier = Modifier.padding(16.dp))
                HorizontalDivider()
                Text(stringResource(Res.string.map_reporting_consent_text), modifier = Modifier.padding(16.dp))

                SwitchPreference(
                    title = stringResource(Res.string.i_agree),
                    modifier = Modifier.settingsField(Res.string.schema_mapreportsettings_should_report_location),
                    summary = stringResource(Res.string.i_agree_to_share_my_location),
                    checked = shouldReportLocation,
                    enabled = enabled,
                    onCheckedChange = { checked ->
                        if (checked) {
                            onMapReportingEnabledChanged(true)
                            onShouldReportLocationChanged(true)
                        } else {
                            onShouldReportLocationChanged(false)
                        }
                    },
                    containerColor = CardDefaults.cardColors().containerColor,
                )
                if (shouldReportLocation && mapReportingEnabled) {
                    Slider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        value = positionPrecision.toFloat(),
                        onValueChange = { onPositionPrecisionChanged(it.roundToInt()) },
                        enabled = enabled,
                        valueRange = POSITION_PRECISION_MIN.toFloat()..POSITION_PRECISION_MAX.toFloat(),
                        steps = POSITION_PRECISION_MAX - POSITION_PRECISION_MIN - 1,
                    )
                    val precisionMeters = precisionRadiusMetersOrNull(positionPrecision)?.toInt()
                    val unit =
                        if (LocalInspectionMode.current) {
                            // Previews and screenshot tests render with no DI graph; the value itself is
                            // arbitrary there.
                            MeasurementSystem.METRIC
                        } else {
                            remember { graphAccessor<FeatureSettingsCommonAccessors>().localeUnitsProvider }
                                .measurementSystem
                                .collectAsStateWithLifecycle()
                                .value
                        }
                    Text(
                        text = "± ${precisionMeters?.toDistanceString(unit).orEmpty()}",
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                        style = MaterialTheme.typography.bodyLarge,
                        overflow = TextOverflow.Companion.Ellipsis,
                        maxLines = 1,
                    )
                    // Firmware treats 0 (or anything under 3600s) as the 3600s default
                    val minPublishIntervalSecs =
                        ModuleConfig.MapReportSettings.publish_interval_secs.minIntValue
                            ?: PUBLISH_INTERVAL_DEFAULT_SECS
                    val effectivePublishIntervalSecs = publishIntervalSecs.coerceAtLeast(minPublishIntervalSecs)
                    IntervalPreference(
                        modifier =
                        Modifier.settingsField(Res.string.schema_mapreportsettings_publish_interval_secs)
                            .padding(bottom = 16.dp),
                        title = stringResource(Res.string.schema_mapreportsettings_publish_interval_secs),
                        summary = stringResource(Res.string.schema_mapreportsettings_publish_interval_secs_description),
                        configuration = IntervalConfiguration.BROADCAST_MEDIUM,
                        metadata = ModuleConfig.MapReportSettings.publish_interval_secs,
                        selectedValue = effectivePublishIntervalSecs,
                        enabled = enabled,
                        onValueSelect = onPublishIntervalSecsChanged,
                    )
                }
            }
        }
    }
}

@Composable
fun MapReportingPreview() {
    MapReportingPreference(
        mapReportingEnabled = true,
        onMapReportingEnabledChanged = {},
        shouldReportLocation = true,
        onShouldReportLocationChanged = {},
        positionPrecision = 5,
        onPositionPrecisionChanged = {},
        enabled = true,
    )
}
