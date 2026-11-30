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
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.matcher.capture.capture
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.apply
import org.meshtastic.core.resources.plurals_hours
import org.meshtastic.core.resources.plurals_minutes
import org.meshtastic.core.resources.plurals_seconds
import org.meshtastic.core.resources.save_changes
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.feature.settings.radio.RadioConfigViewModelTestBase
import org.meshtastic.feature.settings.search.LocalSettingsFieldFocus
import org.meshtastic.feature.settings.search.SettingsFieldFocus
import org.meshtastic.proto.Config
import org.meshtastic.proto.LocalConfig
import org.meshtastic.proto.LocalModuleConfig
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.sdk.AdminResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DurationConfigScreensTest : RadioConfigViewModelTestBase() {

    private fun seedLocalNode() {
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
    }

    @Test
    fun externalNotificationScreen_nagTimeoutEnforcesUInt16CapAndSaves65535() = runComposeUiTest {
        seedLocalNode()
        radioConfigRepository.setLocalModuleConfigDirect(
            LocalModuleConfig.Builder()
                .also {
                    it.external_notification =
                        ModuleConfig.ExternalNotificationConfig.Builder()
                            .also { ext ->
                                ext.enabled = true
                                ext.nag_timeout = 10
                            }
                            .build()
                }
                .build(),
        )
        val savedModules = mutableListOf<ModuleConfig>()
        everySuspend { adminController.setModuleConfig(any(), capture(savedModules)) } returns AdminResult.Success(Unit)
        viewModel = createViewModel(destNum = 123)

        lateinit var tenSeconds: String
        lateinit var applyLabel: String
        lateinit var saveLabel: String

        setContent {
            AppTheme {
                tenSeconds = pluralStringResource(Res.plurals.plurals_seconds, 10, 10)
                applyLabel = stringResource(Res.string.apply)
                saveLabel = stringResource(Res.string.save_changes)
                CompositionLocalProvider(
                    LocalAllowCustomDurations provides true,
                    LocalSettingsFieldFocus provides SettingsFieldFocus(),
                ) {
                    ExternalNotificationConfigScreenCommon(onBack = {}, viewModel = viewModel)
                }
            }
        }

        onNode(hasScrollAction()).performScrollToNode(hasText(tenSeconds))
        onNodeWithText(tenSeconds).performClick()
        onNodeWithTag(CUSTOM_DURATION_OPTION_TEST_TAG).performClick()

        onNodeWithTag(CUSTOM_DURATION_INPUT_TEST_TAG).performTextReplacement("65536")
        onNodeWithText(applyLabel).assertIsNotEnabled()

        onNodeWithTag(CUSTOM_DURATION_INPUT_TEST_TAG).performTextReplacement("65535")
        onNodeWithText(applyLabel).assertIsEnabled().performClick()

        onNode(hasScrollAction()).performScrollToNode(hasText(saveLabel))
        onNodeWithText(saveLabel).performClick()
        runOnIdle { assertEquals(65_535, savedModules.single().external_notification?.nag_timeout) }
    }

    @Test
    fun positionConfigScreen_preservesStoredNonPresetIntervalsWithoutWritingOnOpen() = runComposeUiTest {
        seedLocalNode()
        radioConfigRepository.setLocalConfigDirect(
            LocalConfig.Builder()
                .also {
                    it.position =
                        Config.PositionConfig.Builder()
                            .also { pos ->
                                pos.position_broadcast_secs = 5400
                                pos.position_broadcast_smart_enabled = true
                                pos.broadcast_smart_minimum_interval_secs = 75
                                pos.gps_mode = Config.PositionConfig.GpsMode.ENABLED
                                pos.gps_update_interval = 450
                            }
                            .build()
                }
                .build(),
        )
        val savedConfigs = mutableListOf<Config>()
        everySuspend { adminController.setConfig(any(), capture(savedConfigs)) } returns AdminResult.Success(Unit)
        viewModel = createViewModel(destNum = 123)

        lateinit var positionBroadcastLabel: String
        lateinit var smartMinimumLabel: String
        lateinit var gpsUpdateLabel: String

        setContent {
            AppTheme {
                positionBroadcastLabel = pluralStringResource(Res.plurals.plurals_seconds, 5400, 5400)
                smartMinimumLabel = pluralStringResource(Res.plurals.plurals_seconds, 75, 75)
                gpsUpdateLabel = pluralStringResource(Res.plurals.plurals_seconds, 450, 450)
                CompositionLocalProvider(LocalSettingsFieldFocus provides SettingsFieldFocus()) {
                    PositionConfigScreenCommon(viewModel = viewModel, onBack = {})
                }
            }
        }

        onNode(hasScrollAction()).performScrollToNode(hasText(positionBroadcastLabel))
        onNodeWithText(positionBroadcastLabel).assertIsDisplayed()

        onNode(hasScrollAction()).performScrollToNode(hasText(smartMinimumLabel))
        onNodeWithText(smartMinimumLabel).assertIsDisplayed()

        onNode(hasScrollAction()).performScrollToNode(hasText(gpsUpdateLabel))
        onNodeWithText(gpsUpdateLabel).assertIsDisplayed()

        runOnIdle { assertTrue(savedConfigs.isEmpty()) }
    }

    @Test
    fun powerConfigScreen_displaysStoredNonPresetAndSavesSelectedPreset() = runComposeUiTest {
        seedLocalNode()
        radioConfigRepository.setLocalConfigDirect(
            LocalConfig.Builder()
                .also {
                    it.power =
                        Config.PowerConfig.Builder()
                            .also { power -> power.on_battery_shutdown_after_secs = 777 }
                            .build()
                }
                .build(),
        )
        val savedConfigs = mutableListOf<Config>()
        everySuspend { adminController.setConfig(any(), capture(savedConfigs)) } returns AdminResult.Success(Unit)
        viewModel = createViewModel(destNum = 123)

        lateinit var storedLabel: String
        lateinit var oneHourLabel: String
        lateinit var saveLabel: String

        setContent {
            AppTheme {
                storedLabel = pluralStringResource(Res.plurals.plurals_seconds, 777, 777)
                oneHourLabel = pluralStringResource(Res.plurals.plurals_hours, 1, 1)
                saveLabel = stringResource(Res.string.save_changes)
                CompositionLocalProvider(LocalSettingsFieldFocus provides SettingsFieldFocus()) {
                    PowerConfigScreen(viewModel = viewModel, onBack = {})
                }
            }
        }

        onNode(hasScrollAction()).performScrollToNode(hasText(storedLabel))
        onNodeWithText(storedLabel).assertIsDisplayed().performClick()
        onNodeWithText(oneHourLabel).performScrollTo().performClick()

        onNode(hasScrollAction()).performScrollToNode(hasText(saveLabel))
        onNodeWithText(saveLabel).performClick()
        runOnIdle { assertEquals(3600, savedConfigs.single().power?.on_battery_shutdown_after_secs) }
    }

    @Test
    fun displayConfigScreen_displaysStoredNonPresetAndSavesSelectedPreset() = runComposeUiTest {
        seedLocalNode()
        radioConfigRepository.setLocalConfigDirect(
            LocalConfig.Builder()
                .also {
                    it.display = Config.DisplayConfig.Builder().also { display -> display.screen_on_secs = 123 }.build()
                }
                .build(),
        )
        val savedConfigs = mutableListOf<Config>()
        everySuspend { adminController.setConfig(any(), capture(savedConfigs)) } returns AdminResult.Success(Unit)
        viewModel = createViewModel(destNum = 123)

        lateinit var storedLabel: String
        lateinit var oneMinuteLabel: String
        lateinit var saveLabel: String

        setContent {
            AppTheme {
                storedLabel = pluralStringResource(Res.plurals.plurals_seconds, 123, 123)
                oneMinuteLabel = pluralStringResource(Res.plurals.plurals_minutes, 1, 1)
                saveLabel = stringResource(Res.string.save_changes)
                CompositionLocalProvider(LocalSettingsFieldFocus provides SettingsFieldFocus()) {
                    DisplayConfigScreen(viewModel = viewModel, onBack = {})
                }
            }
        }

        onNode(hasScrollAction()).performScrollToNode(hasText(storedLabel))
        onNodeWithText(storedLabel).assertIsDisplayed().performClick()
        onNodeWithText(oneMinuteLabel).performClick()

        onNode(hasScrollAction()).performScrollToNode(hasText(saveLabel))
        onNodeWithText(saveLabel).performClick()
        runOnIdle { assertEquals(60, savedConfigs.single().display?.screen_on_secs) }
    }
}
