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

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.state.HiddenFeaturesUnlock
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.apply
import org.meshtastic.core.resources.duration_custom_option
import org.meshtastic.core.resources.duration_hint_max
import org.meshtastic.core.resources.duration_hint_min
import org.meshtastic.core.resources.duration_hint_min_or_unset
import org.meshtastic.core.resources.duration_hours_short
import org.meshtastic.core.resources.duration_minutes_short
import org.meshtastic.core.resources.duration_value_label_milliseconds
import org.meshtastic.core.resources.plurals_hours
import org.meshtastic.core.resources.plurals_milliseconds
import org.meshtastic.core.resources.plurals_seconds
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.feature.settings.navigation.ProvideCustomDurationsUnlock
import org.meshtastic.feature.settings.util.DurationUnit
import org.meshtastic.feature.settings.util.FixedOutputDurations
import org.meshtastic.feature.settings.util.IntervalConfiguration
import org.meshtastic.feature.settings.util.toDisplayString
import org.meshtastic.proto.Config
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.nag_timeout
import org.meshtastic.proto.node_info_broadcast_secs
import org.meshtastic.proto.output_ms
import org.meshtastic.proto.publish_interval_secs
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class DurationPreferenceTest {

    @Test
    fun defaultMode_hidesCustomOptionAndDisplaysNonPresetStoredValue() = runComposeUiTest {
        var selected = 5400
        var selectCount = 0
        lateinit var storedLabel: String
        lateinit var threeHours: String
        lateinit var customOption: String

        setContent {
            AppTheme {
                storedLabel = pluralStringResource(Res.plurals.plurals_seconds, 5400, 5400)
                threeHours = pluralStringResource(Res.plurals.plurals_hours, 3, 3)
                customOption = stringResource(Res.string.duration_custom_option)
                var current by remember { mutableIntStateOf(selected) }
                IntervalPreference(
                    title = "Node Info Broadcast Interval",
                    selectedValue = current,
                    configuration = IntervalConfiguration.NODE_INFO_BROADCAST,
                    metadata = Config.DeviceConfig.node_info_broadcast_secs,
                    enabled = true,
                    onValueSelect = {
                        selectCount++
                        current = it
                        selected = it
                    },
                )
            }
        }

        onNodeWithText(storedLabel).assertIsDisplayed()
        onNodeWithText(storedLabel).performClick()

        onNodeWithTag(CUSTOM_DURATION_OPTION_TEST_TAG).assertDoesNotExist()
        onNodeWithText(customOption).assertDoesNotExist()
        // The stored non-preset menu item is shown in the dropdown but disabled while locked
        onAllNodesWithText(storedLabel).onLast().assertIsNotEnabled().performClick()
        runOnIdle {
            assertEquals(0, selectCount)
            assertEquals(5400, selected)
        }

        onNodeWithText(threeHours).performClick()

        runOnIdle {
            assertEquals(1, selectCount)
            assertEquals(10_800, selected)
        }
        onNodeWithText(threeHours).assertIsDisplayed()
    }

    @Test
    fun customEnabled_nodeInfoInterval_enforcesSchemaMinWhileAllowingUnsetZero() = runComposeUiTest {
        var selected = 10_800
        lateinit var threeHours: String
        lateinit var expectedBoundsText: String
        lateinit var applyLabel: String
        lateinit var appliedLabel: String
        lateinit var previewText: String

        setContent {
            AppTheme {
                threeHours = pluralStringResource(Res.plurals.plurals_hours, 3, 3)
                val minLabel = pluralStringResource(Res.plurals.plurals_seconds, 3600, 3600)
                expectedBoundsText = stringResource(Res.string.duration_hint_min_or_unset, minLabel)
                applyLabel = stringResource(Res.string.apply)
                appliedLabel = pluralStringResource(Res.plurals.plurals_seconds, 5400, 5400)
                val hoursShort = stringResource(Res.string.duration_hours_short, 1)
                val minutesShort = stringResource(Res.string.duration_minutes_short, 30)
                previewText = "$hoursShort $minutesShort · $expectedBoundsText"
                CompositionLocalProvider(LocalAllowCustomDurations provides true) {
                    var current by remember { mutableIntStateOf(selected) }
                    IntervalPreference(
                        title = "Node Info Broadcast Interval",
                        selectedValue = current,
                        configuration = IntervalConfiguration.NODE_INFO_BROADCAST,
                        metadata = Config.DeviceConfig.node_info_broadcast_secs,
                        enabled = true,
                        onValueSelect = {
                            current = it
                            selected = it
                        },
                    )
                }
            }
        }

        onNodeWithText(threeHours).performClick()
        onNodeWithTag(CUSTOM_DURATION_OPTION_TEST_TAG).assertIsDisplayed().performClick()

        // Out-of-bounds value disables Apply and displays explicit bounds
        onNodeWithTag(CUSTOM_DURATION_INPUT_TEST_TAG).performTextReplacement("60")
        onNodeWithText(expectedBoundsText).assertIsDisplayed()
        onNodeWithText(applyLabel).assertIsNotEnabled()

        // 0 (Unset) is permitted because NODE_INFO_BROADCAST includes UNSET
        onNodeWithTag(CUSTOM_DURATION_INPUT_TEST_TAG).performTextReplacement("0")
        onNodeWithText(applyLabel).assertIsEnabled()

        // Valid custom value shows live preview and applies cleanly
        onNodeWithTag(CUSTOM_DURATION_INPUT_TEST_TAG).performTextReplacement("5400")
        onNodeWithText(previewText).assertIsDisplayed()
        onNodeWithText(applyLabel).assertIsEnabled().performClick()

        runOnIdle { assertEquals(5400, selected) }
        onNodeWithText(appliedLabel).assertIsDisplayed()
    }

    @Test
    fun customEnabled_mapPublishInterval_rejectsZeroAndDisplaysMinBound() = runComposeUiTest {
        lateinit var oneHour: String
        lateinit var expectedBoundsText: String
        lateinit var applyLabel: String

        setContent {
            AppTheme {
                oneHour = pluralStringResource(Res.plurals.plurals_hours, 1, 1)
                val minLabel = pluralStringResource(Res.plurals.plurals_seconds, 3600, 3600)
                expectedBoundsText = stringResource(Res.string.duration_hint_min, minLabel)
                applyLabel = stringResource(Res.string.apply)
                CompositionLocalProvider(LocalAllowCustomDurations provides true) {
                    var current by remember { mutableIntStateOf(3600) }
                    IntervalPreference(
                        title = "Map Publish Interval",
                        selectedValue = current,
                        configuration = IntervalConfiguration.BROADCAST_MEDIUM,
                        metadata = ModuleConfig.MapReportSettings.publish_interval_secs,
                        enabled = true,
                        onValueSelect = { current = it },
                    )
                }
            }
        }

        onNodeWithText(oneHour).performClick()
        onNodeWithTag(CUSTOM_DURATION_OPTION_TEST_TAG).performClick()

        onNodeWithTag(CUSTOM_DURATION_INPUT_TEST_TAG).performTextReplacement("0")
        onNodeWithText(expectedBoundsText).assertIsDisplayed()
        onNodeWithText(applyLabel).assertIsNotEnabled()
    }

    @Test
    fun customEnabled_millisecondsOutputDuration_usesMillisecondsUnitAndAppliesValue() = runComposeUiTest {
        var selected = 1000
        lateinit var oneSecond: String
        lateinit var msLabel: String
        lateinit var applyLabel: String
        lateinit var appliedMsLabel: String

        setContent {
            AppTheme {
                oneSecond = pluralStringResource(Res.plurals.plurals_seconds, 1, 1)
                msLabel = stringResource(Res.string.duration_value_label_milliseconds)
                applyLabel = stringResource(Res.string.apply)
                appliedMsLabel = pluralStringResource(Res.plurals.plurals_milliseconds, 250, 250)
                CompositionLocalProvider(LocalAllowCustomDurations provides true) {
                    var current by remember { mutableIntStateOf(selected) }
                    DurationPreference(
                        title = "GPIO Output Duration",
                        presets =
                        FixedOutputDurations.allowed.map {
                            DurationPreset(it.value.toInt(), it.toDisplayString())
                        },
                        selectedValue = current,
                        unit = DurationUnit.MILLISECONDS,
                        metadata = ModuleConfig.ExternalNotificationConfig.output_ms,
                        enabled = true,
                        onValueSelect = {
                            current = it
                            selected = it
                        },
                    )
                }
            }
        }

        onNodeWithText(oneSecond).performClick()
        onNodeWithTag(CUSTOM_DURATION_OPTION_TEST_TAG).performClick()

        onNodeWithText(msLabel).assertIsDisplayed()
        onNodeWithTag(CUSTOM_DURATION_INPUT_TEST_TAG).performTextReplacement("250")
        onNodeWithText(applyLabel).assertIsEnabled().performClick()

        runOnIdle { assertEquals(250, selected) }
        onNodeWithText(appliedMsLabel).assertIsDisplayed()
    }

    @Test
    fun customDialog_whenFieldBecomesDisabled_disablesApplyAndBlocksEdit() = runComposeUiTest {
        var selected = 10_800
        var selectCount = 0
        var isEnabled by mutableStateOf(true)
        lateinit var threeHours: String
        lateinit var applyLabel: String

        setContent {
            AppTheme {
                threeHours = pluralStringResource(Res.plurals.plurals_hours, 3, 3)
                applyLabel = stringResource(Res.string.apply)
                CompositionLocalProvider(LocalAllowCustomDurations provides true) {
                    IntervalPreference(
                        title = "Node Info Broadcast Interval",
                        selectedValue = selected,
                        configuration = IntervalConfiguration.NODE_INFO_BROADCAST,
                        metadata = Config.DeviceConfig.node_info_broadcast_secs,
                        enabled = isEnabled,
                        onValueSelect = {
                            selectCount++
                            selected = it
                        },
                    )
                }
            }
        }

        onNodeWithText(threeHours).performClick()
        onNodeWithTag(CUSTOM_DURATION_OPTION_TEST_TAG).performClick()
        onNodeWithTag(CUSTOM_DURATION_INPUT_TEST_TAG).performTextReplacement("5400")
        onNodeWithText(applyLabel).assertIsEnabled()

        runOnIdle { isEnabled = false }

        onNodeWithTag(CUSTOM_DURATION_INPUT_TEST_TAG).assertIsNotEnabled()
        onNodeWithText(applyLabel).assertIsNotEnabled().performClick()
        runOnIdle {
            assertEquals(0, selectCount)
            assertEquals(10_800, selected)
        }
    }

    @Test
    fun provideCustomDurationsUnlock_togglesCustomOptionWithHiddenFeaturesUnlock() = runComposeUiTest {
        val unlock = HiddenFeaturesUnlock()
        lateinit var threeHours: String

        setContent {
            AppTheme {
                threeHours = pluralStringResource(Res.plurals.plurals_hours, 3, 3)
                ProvideCustomDurationsUnlock(unlock) {
                    IntervalPreference(
                        title = "Node Info Broadcast Interval",
                        selectedValue = 10_800,
                        configuration = IntervalConfiguration.NODE_INFO_BROADCAST,
                        metadata = Config.DeviceConfig.node_info_broadcast_secs,
                        enabled = true,
                        onValueSelect = {},
                    )
                }
            }
        }

        onNodeWithText(threeHours).performClick()
        onNodeWithTag(CUSTOM_DURATION_OPTION_TEST_TAG).assertDoesNotExist()
        onAllNodesWithText(threeHours).onLast().performClick()

        runOnIdle { unlock.unlock() }

        onNodeWithText(threeHours).performClick()
        onNodeWithTag(CUSTOM_DURATION_OPTION_TEST_TAG).assertIsDisplayed()
    }

    @Test
    fun customEnabled_nagTimeout_enforcesMaxCap() = runComposeUiTest {
        var selected = 10
        lateinit var tenSeconds: String
        lateinit var expectedMaxHint: String
        lateinit var applyLabel: String

        setContent {
            AppTheme {
                tenSeconds = pluralStringResource(Res.plurals.plurals_seconds, 10, 10)
                val maxLabel = pluralStringResource(Res.plurals.plurals_seconds, 65_535, 65_535)
                expectedMaxHint = stringResource(Res.string.duration_hint_max, maxLabel)
                applyLabel = stringResource(Res.string.apply)
                CompositionLocalProvider(LocalAllowCustomDurations provides true) {
                    IntervalPreference(
                        title = "Nag Timeout",
                        selectedValue = selected,
                        configuration = IntervalConfiguration.NAG_TIMEOUT,
                        metadata = ModuleConfig.ExternalNotificationConfig.nag_timeout,
                        maxValue = 65_535,
                        enabled = true,
                        onValueSelect = { selected = it },
                    )
                }
            }
        }

        onNodeWithText(tenSeconds).performClick()
        onNodeWithTag(CUSTOM_DURATION_OPTION_TEST_TAG).performClick()

        onNodeWithTag(CUSTOM_DURATION_INPUT_TEST_TAG).performTextReplacement("65536")
        onNodeWithText(expectedMaxHint).assertIsDisplayed()
        onNodeWithText(applyLabel).assertIsNotEnabled()

        onNodeWithTag(CUSTOM_DURATION_INPUT_TEST_TAG).performTextReplacement("65535")
        onNodeWithText(applyLabel).assertIsEnabled().performClick()

        runOnIdle { assertEquals(65_535, selected) }
    }
}
