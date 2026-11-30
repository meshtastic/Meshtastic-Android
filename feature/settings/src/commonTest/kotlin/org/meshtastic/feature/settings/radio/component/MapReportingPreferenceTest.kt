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

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import org.jetbrains.compose.resources.pluralStringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.getString
import org.meshtastic.core.resources.i_agree
import org.meshtastic.core.resources.plurals_hours
import org.meshtastic.core.resources.plurals_seconds
import org.meshtastic.core.resources.schema_mqtt_map_reporting_enabled
import org.meshtastic.core.resources.schema_mqtt_map_reporting_enabled_description
import org.meshtastic.core.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class MapReportingPreferenceTest {

    var mapReportingEnabled = false
    var shouldReportLocation = false
    var positionPrecision = 5
    var positionReportingInterval = 60

    var mapReportingEnabledChanged = { enabled: Boolean -> mapReportingEnabled = enabled }
    var shouldReportLocationChanged = { enabled: Boolean -> shouldReportLocation = enabled }
    var positionPrecisionChanged = { precision: Int -> positionPrecision = precision }
    var positionReportingIntervalChanged = { interval: Int -> positionReportingInterval = interval }

    @Test
    fun testMapReportingPreference_showsText() = runComposeUiTest {
        setContent {
            Column {
                MapReportingPreference(
                    mapReportingEnabled = mapReportingEnabled,
                    shouldReportLocation = shouldReportLocation,
                    positionPrecision = positionPrecision,
                    onMapReportingEnabledChanged = mapReportingEnabledChanged,
                    onShouldReportLocationChanged = shouldReportLocationChanged,
                    onPositionPrecisionChanged = positionPrecisionChanged,
                    publishIntervalSecs = positionReportingInterval,
                    onPublishIntervalSecsChanged = positionReportingIntervalChanged,
                    enabled = true,
                )
            }
        }
        // Verify that the dialog title is displayed
        onNodeWithText(getString(Res.string.schema_mqtt_map_reporting_enabled)).assertIsDisplayed()
        onNodeWithText(getString(Res.string.schema_mqtt_map_reporting_enabled_description)).assertIsDisplayed()
    }

    @Test
    fun testMapReportingPreference_toggleMapReporting() = runComposeUiTest {
        setContent {
            Column {
                MapReportingPreference(
                    mapReportingEnabled = mapReportingEnabled,
                    shouldReportLocation = shouldReportLocation,
                    positionPrecision = positionPrecision,
                    onMapReportingEnabledChanged = mapReportingEnabledChanged,
                    onShouldReportLocationChanged = shouldReportLocationChanged,
                    onPositionPrecisionChanged = positionPrecisionChanged,
                    publishIntervalSecs = positionReportingInterval,
                    onPublishIntervalSecsChanged = positionReportingIntervalChanged,
                    enabled = true,
                )
            }
        }
        onNodeWithText(getString(Res.string.i_agree)).assertDoesNotExist()
        onNodeWithText(getString(Res.string.schema_mqtt_map_reporting_enabled)).performClick()
        assertFalse(mapReportingEnabled)
        assertFalse(shouldReportLocation)
        onNodeWithText(getString(Res.string.i_agree)).assertIsDisplayed()
        onNodeWithText(getString(Res.string.i_agree)).performClick()
        assertTrue(shouldReportLocation)
        assertTrue(mapReportingEnabled)
        onNodeWithText(getString(Res.string.schema_mqtt_map_reporting_enabled)).performClick()
        onNodeWithText(getString(Res.string.i_agree)).assertDoesNotExist()
        assertTrue(shouldReportLocation)
        assertFalse(mapReportingEnabled)
    }

    @Test
    fun publishIntervalZero_readsAsOneHourInsteadOfZeroSeconds() = runComposeUiTest {
        var onChangedCalls = 0
        lateinit var oneHour: String
        lateinit var zeroSeconds: String

        setContent {
            AppTheme {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    oneHour = pluralStringResource(Res.plurals.plurals_hours, 1, 1)
                    zeroSeconds = pluralStringResource(Res.plurals.plurals_seconds, 0, 0)
                    Column {
                        MapReportingPreference(
                            mapReportingEnabled = true,
                            shouldReportLocation = true,
                            publishIntervalSecs = 0,
                            onPublishIntervalSecsChanged = { onChangedCalls++ },
                            enabled = true,
                        )
                    }
                }
            }
        }

        onNodeWithText(oneHour).assertIsDisplayed()
        onNodeWithText(zeroSeconds).assertDoesNotExist()
        runOnIdle { assertEquals(0, onChangedCalls) }
    }

    @Test
    fun publishIntervalZero_openingCustomDialog_prefillsMinimumWithoutMutatingOnOpen() = runComposeUiTest {
        var onChangedCalls = 0
        lateinit var oneHour: String

        setContent {
            AppTheme {
                CompositionLocalProvider(
                    LocalInspectionMode provides true,
                    LocalAllowCustomDurations provides true,
                ) {
                    oneHour = pluralStringResource(Res.plurals.plurals_hours, 1, 1)
                    Column {
                        MapReportingPreference(
                            mapReportingEnabled = true,
                            shouldReportLocation = true,
                            publishIntervalSecs = 0,
                            onPublishIntervalSecsChanged = { onChangedCalls++ },
                            enabled = true,
                        )
                    }
                }
            }
        }

        runOnIdle { assertEquals(0, onChangedCalls) }
        onNodeWithText(oneHour).performClick()
        onNodeWithTag(CUSTOM_DURATION_OPTION_TEST_TAG).performScrollTo().performClick()
        onNodeWithTag(CUSTOM_DURATION_INPUT_TEST_TAG).assertTextContains("3600")
        runOnIdle { assertEquals(0, onChangedCalls) }
    }

    @Test
    fun publishIntervalUnderMinimum_readsAsOneHour() = runComposeUiTest {
        lateinit var oneHour: String
        lateinit var sixtySeconds: String

        setContent {
            AppTheme {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    oneHour = pluralStringResource(Res.plurals.plurals_hours, 1, 1)
                    sixtySeconds = pluralStringResource(Res.plurals.plurals_seconds, 60, 60)
                    Column {
                        MapReportingPreference(
                            mapReportingEnabled = true,
                            shouldReportLocation = true,
                            publishIntervalSecs = 60,
                            enabled = true,
                        )
                    }
                }
            }
        }

        onNodeWithText(oneHour).assertIsDisplayed()
        onNodeWithText(sixtySeconds).assertDoesNotExist()
    }

    @Test
    fun publishIntervalCustomAboveMinimum_displaysRawSeconds() = runComposeUiTest {
        lateinit var customLabel: String

        setContent {
            AppTheme {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    customLabel = pluralStringResource(Res.plurals.plurals_seconds, 5400, 5400)
                    Column {
                        MapReportingPreference(
                            mapReportingEnabled = true,
                            shouldReportLocation = true,
                            publishIntervalSecs = 5400,
                            enabled = true,
                        )
                    }
                }
            }
        }

        onNodeWithText(customLabel).assertIsDisplayed()
    }
}
