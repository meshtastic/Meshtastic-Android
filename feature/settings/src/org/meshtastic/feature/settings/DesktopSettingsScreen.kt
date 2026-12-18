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
package org.meshtastic.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.UnitsOverride
import org.meshtastic.core.navigation.DiscoveryRoute
import org.meshtastic.core.navigation.FirmwareRoute
import org.meshtastic.core.navigation.Route
import org.meshtastic.core.navigation.SettingsRoute
import org.meshtastic.core.navigation.WifiProvisionRoute
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.about
import org.meshtastic.core.resources.app_settings
import org.meshtastic.core.resources.bottom_nav_settings
import org.meshtastic.core.resources.device_links
import org.meshtastic.core.resources.discovery_local_mesh
import org.meshtastic.core.resources.fr_HT
import org.meshtastic.core.resources.help_and_documentation
import org.meshtastic.core.resources.info
import org.meshtastic.core.resources.intro_show
import org.meshtastic.core.resources.location_precise_blocked_toast
import org.meshtastic.core.resources.node_layout_section_title
import org.meshtastic.core.resources.permission_blocked_in_browser_notice
import org.meshtastic.core.resources.preferences_language
import org.meshtastic.core.resources.preferences_system_default
import org.meshtastic.core.resources.pt_BR
import org.meshtastic.core.resources.supportedLocaleTags
import org.meshtastic.core.resources.theme
import org.meshtastic.core.resources.units
import org.meshtastic.core.resources.wifi_devices
import org.meshtastic.core.resources.zh_CN
import org.meshtastic.core.resources.zh_TW
import org.meshtastic.core.ui.component.ListItem
import org.meshtastic.core.ui.component.ListScrollbar
import org.meshtastic.core.ui.component.MeshtasticDialog
import org.meshtastic.core.ui.icon.ChevronRight
import org.meshtastic.core.ui.icon.Device
import org.meshtastic.core.ui.icon.Distance
import org.meshtastic.core.ui.icon.FormatPaint
import org.meshtastic.core.ui.icon.HelpOutline
import org.meshtastic.core.ui.icon.Info
import org.meshtastic.core.ui.icon.Language
import org.meshtastic.core.ui.icon.List
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.PermScanWifi
import org.meshtastic.core.ui.icon.WavingHand
import org.meshtastic.core.ui.icon.Wifi
import org.meshtastic.core.ui.util.rememberNotificationPermissionState
import org.meshtastic.feature.settings.component.AppVersionRows
import org.meshtastic.feature.settings.component.CacheLimitPreference
import org.meshtastic.feature.settings.component.DataExportItems
import org.meshtastic.feature.settings.component.ExpressiveSection
import org.meshtastic.feature.settings.component.FullMessageTimestampsSetting
import org.meshtastic.feature.settings.component.HomoglyphSetting
import org.meshtastic.feature.settings.component.NotificationSection
import org.meshtastic.feature.settings.component.PrivacySettingsContent
import org.meshtastic.feature.settings.component.RadioAdminAppBar
import org.meshtastic.feature.settings.component.ThemePickerDialog
import org.meshtastic.feature.settings.component.UnitsOption
import org.meshtastic.feature.settings.component.UnitsPickerDialog
import org.meshtastic.feature.settings.navigation.ConfigRoute
import org.meshtastic.feature.settings.navigation.ModuleRoute
import org.meshtastic.feature.settings.radio.RadioConfigItemList
import org.meshtastic.feature.settings.radio.RadioConfigViewModel
import org.meshtastic.feature.settings.radio.rememberDatabaseBackupActions
import org.meshtastic.feature.settings.radio.rememberDeviceProfileTransfer
import org.meshtastic.feature.settings.search.SettingsSearchBar
import org.meshtastic.feature.settings.search.SettingsSearchViewModel

/**
 * Desktop-specific top-level settings screen. Replaces the Android `SettingsScreen` which uses Android-specific APIs
 * (Activity, permissions, etc.).
 *
 * Shows radio configuration entry points that are fully shared in commonMain, plus app-level settings (theme,
 * homoglyph, DB cache limit) and an App Info section (About link, version easter egg).
 */
@Suppress("LongMethod")
@Composable
fun DesktopSettingsScreen(
    radioConfigViewModel: RadioConfigViewModel,
    settingsViewModel: SettingsViewModel,
    onNavigate: (Route) -> Unit,
) {
    val state by radioConfigViewModel.radioConfigState.collectAsStateWithLifecycle()
    val databaseBackup = rememberDatabaseBackupActions()
    val profileTransfer = rememberDeviceProfileTransfer(radioConfigViewModel)
    val destNode by radioConfigViewModel.destNode.collectAsStateWithLifecycle()
    val connectionIdentity by radioConfigViewModel.connectionIdentity.collectAsStateWithLifecycle()
    val localConfig by settingsViewModel.localConfig.collectAsStateWithLifecycle()
    val homoglyphEnabled by radioConfigViewModel.homoglyphEncodingEnabledFlow.collectAsStateWithLifecycle(false)
    val hiddenFeaturesUnlocked by settingsViewModel.hiddenFeaturesUnlocked.collectAsStateWithLifecycle()
    val cacheLimit by settingsViewModel.dbCacheLimit.collectAsStateWithLifecycle()
    val ourNode by settingsViewModel.ourNodeInfo.collectAsStateWithLifecycle()
    val isOtaCapable by settingsViewModel.isOtaCapable.collectAsStateWithLifecycle()
    val showFullMessageTimestamps by settingsViewModel.showFullMessageTimestamps.collectAsStateWithLifecycle()

    var showThemePickerDialog by remember { mutableStateOf(false) }
    var showLanguagePickerDialog by remember { mutableStateOf(false) }
    var showUnitsPickerDialog by remember { mutableStateOf(false) }
    val unitsOverride = UnitsOverride.fromValue(settingsViewModel.unitsOverride.collectAsStateWithLifecycle().value)
    if (showUnitsPickerDialog) {
        UnitsPickerDialog(
            current = unitsOverride,
            onClickUnits = { settingsViewModel.setUnitsOverride(it) },
            onDismiss = { showUnitsPickerDialog = false },
        )
    }
    if (showThemePickerDialog) {
        ThemePickerDialog(
            onClickTheme = { settingsViewModel.setTheme(it) },
            onDismiss = { showThemePickerDialog = false },
        )
    }

    if (showLanguagePickerDialog) {
        LanguagePickerDialog(
            onSelectLanguage = { tag -> settingsViewModel.setLocale(tag) },
            onDismiss = { showLanguagePickerDialog = false },
        )
    }

    Scaffold(
        topBar = {
            RadioAdminAppBar(
                title = stringResource(Res.string.bottom_nav_settings),
                isLocal = state.isLocal,
                destNode = destNode,
                onNavigateUp = {},
                localSubtitle = null,
                canNavigateUp = false,
            )
        },
    ) { paddingValues ->
        val scrollState = rememberScrollState()
        Box(modifier = Modifier.padding(paddingValues)) {
            Column(
                modifier = Modifier.verticalScroll(scrollState).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                SettingsSearchBar(
                    viewModel = metroViewModel<SettingsSearchViewModel>(),
                    onNavigate = onNavigate,
                    // This phone's own settings are hidden below while administering another node; search hides them
                    // too.
                    includeAppLocal = state.isLocal,
                )

                RadioConfigItemList(
                    state = state,
                    isManaged = localConfig.security?.is_managed ?: false,
                    connectionIdentity = connectionIdentity,
                    isOtaCapable = isOtaCapable,
                    onRouteClick = { route ->
                        val navRoute =
                            when (route) {
                                is ConfigRoute -> route.route
                                is ModuleRoute -> route.route
                                else -> null
                            }
                        navRoute?.let { onNavigate(it) }
                    },
                    databaseBackupAvailable = databaseBackup.available,
                    onBackupDatabase = databaseBackup.onBackup,
                    onRestoreDatabase = databaseBackup.onRestore,
                    destNum = destNode?.num,
                    onNavigate = onNavigate,
                    onImport = profileTransfer.onImport,
                    onExport = profileTransfer.onExport,
                )

                // App-local settings are only relevant when configuring the local node
                if (state.isLocal) {
                    ExpressiveSection(title = stringResource(Res.string.app_settings)) {
                        ListItem(
                            text = stringResource(Res.string.theme),
                            leadingIcon = MeshtasticIcons.FormatPaint,
                            trailingIcon = null,
                        ) {
                            showThemePickerDialog = true
                        }

                        ListItem(
                            text = stringResource(Res.string.preferences_language),
                            leadingIcon = MeshtasticIcons.Language,
                            trailingIcon = null,
                        ) {
                            showLanguagePickerDialog = true
                        }

                        ListItem(
                            text = stringResource(Res.string.units),
                            supportingText =
                            stringResource(UnitsOption.entries.first { it.override == unitsOverride }.label),
                            leadingIcon = MeshtasticIcons.Distance,
                            trailingIcon = null,
                        ) {
                            showUnitsPickerDialog = true
                        }

                        FullMessageTimestampsSetting(
                            checked = showFullMessageTimestamps,
                            onCheckedChange = settingsViewModel::setShowFullMessageTimestamps,
                        )

                        if (settingsPlatform.deviceLocation) {
                            PrivacySettingsContent(
                                analyticsAvailable = false,
                                analyticsEnabled = false,
                                onToggleAnalytics = {},
                                provideLocation = settingsViewModel.provideLocation.collectAsStateWithLifecycle().value,
                                onToggleLocation = { settingsViewModel.setProvideLocation(it) },
                                homoglyphEnabled = homoglyphEnabled,
                                onToggleHomoglyph = { radioConfigViewModel.toggleHomoglyphCharactersEncodingEnabled() },
                                startProvideLocation = { settingsViewModel.startProvidingLocation() },
                                stopProvideLocation = { settingsViewModel.stopProvidingLocation() },
                                locationBlockedToast =
                                if (settingsPlatform.locationFailureHint) {
                                    Res.string.permission_blocked_in_browser_notice
                                } else {
                                    Res.string.location_precise_blocked_toast
                                },
                            )
                        } else {
                            HomoglyphSetting(
                                homoglyphEncodingEnabled = homoglyphEnabled,
                                onToggle = { radioConfigViewModel.toggleHomoglyphCharactersEncodingEnabled() },
                            )
                        }

                        if (settingsPlatform.databasePerDevice) {
                            CacheLimitPreference(
                                cacheLimit = cacheLimit,
                                onCheckEvictionCount = { settingsViewModel.cachedDeviceCountExceeding(it) },
                                onSetCacheLimit = { settingsViewModel.setDbCacheLimit(it) },
                            )
                        }

                        DataExportItems(
                            nodeShortName = ourNode?.user?.short_name.orEmpty(),
                            onExportRangeTest = { settingsViewModel.saveRangeTestCsv(it) },
                            onExportData = { settingsViewModel.saveDataCsv(it) },
                            onExportNodeDb = { settingsViewModel.saveNodeDbJson(it) },
                        )
                    }

                    ExpressiveSection(title = stringResource(Res.string.node_layout_section_title)) {
                        ListItem(
                            text = stringResource(Res.string.node_layout_section_title),
                            leadingIcon = MeshtasticIcons.List,
                        ) {
                            onNavigate(SettingsRoute.NodeList)
                        }
                    }

                    if (settingsPlatform.localMeshDiscovery) {
                        ExpressiveSection(title = stringResource(Res.string.discovery_local_mesh)) {
                            ListItem(
                                text = stringResource(Res.string.discovery_local_mesh),
                                leadingIcon = MeshtasticIcons.PermScanWifi,
                            ) {
                                onNavigate(DiscoveryRoute.DiscoveryGraph)
                            }
                        }
                    }

                    ExpressiveSection(title = stringResource(Res.string.device_links)) {
                        ListItem(text = stringResource(Res.string.device_links), leadingIcon = MeshtasticIcons.Device) {
                            onNavigate(SettingsRoute.DeviceLinks)
                        }
                    }

                    if (settingsPlatform.wifiProvisioning) {
                        ExpressiveSection(title = stringResource(Res.string.wifi_devices)) {
                            ListItem(
                                text = stringResource(Res.string.wifi_devices),
                                leadingIcon = MeshtasticIcons.Wifi,
                            ) {
                                onNavigate(WifiProvisionRoute.WifiProvision())
                            }
                        }
                    }

                    NotificationSection(
                        messagesEnabled = settingsViewModel.messagesEnabled.collectAsStateWithLifecycle().value,
                        onToggleMessages = { settingsViewModel.setMessagesEnabled(it) },
                        nodeEventsEnabled = settingsViewModel.nodeEventsEnabled.collectAsStateWithLifecycle().value,
                        onToggleNodeEvents = { settingsViewModel.setNodeEventsEnabled(it) },
                        lowBatteryEnabled = settingsViewModel.lowBatteryEnabled.collectAsStateWithLifecycle().value,
                        onToggleLowBattery = { settingsViewModel.setLowBatteryEnabled(it) },
                        reactionsEnabled = settingsViewModel.reactionsEnabled.collectAsStateWithLifecycle().value,
                        onToggleReactions = { settingsViewModel.setReactionsEnabled(it) },
                        newWaypointsEnabled = settingsViewModel.newWaypointsEnabled.collectAsStateWithLifecycle().value,
                        onToggleNewWaypoints = { settingsViewModel.setNewWaypointsEnabled(it) },
                        permission = rememberNotificationPermissionState(),
                    )

                    if (settingsPlatform.helpDocs) {
                        ExpressiveSection(title = stringResource(Res.string.help_and_documentation)) {
                            ListItem(
                                text = stringResource(Res.string.help_and_documentation),
                                leadingIcon = MeshtasticIcons.HelpOutline,
                            ) {
                                onNavigate(SettingsRoute.HelpDocs)
                            }
                        }
                    }

                    DesktopAppInfoSection(
                        appVersionName = settingsViewModel.appVersionName,
                        hiddenFeaturesUnlocked = hiddenFeaturesUnlocked,
                        onUnlockHiddenFeatures = { settingsViewModel.unlockHiddenFeatures() },
                        onShowAppIntro = { settingsViewModel.showAppIntro() }.takeIf { settingsPlatform.appIntro },
                        onNavigateToAbout = { onNavigate(SettingsRoute.About) },
                        onPlayChirpyHop = { onNavigate(FirmwareRoute.ChirpyHop) },
                    )
                }
            }
            ListScrollbar(scrollState)
        }
    }
}

/** Desktop App Info section: About link and version with hidden-features unlock easter egg. */
@Composable
private fun DesktopAppInfoSection(
    appVersionName: String,
    hiddenFeaturesUnlocked: Boolean,
    onUnlockHiddenFeatures: () -> Unit,
    onShowAppIntro: (() -> Unit)?,
    onNavigateToAbout: () -> Unit,
    onPlayChirpyHop: () -> Unit,
) {
    ExpressiveSection(title = stringResource(Res.string.info)) {
        if (onShowAppIntro != null) {
            ListItem(
                text = stringResource(Res.string.intro_show),
                leadingIcon = MeshtasticIcons.WavingHand,
                trailingIcon = null,
                onClick = onShowAppIntro,
            )
        }
        ListItem(
            text = stringResource(Res.string.about),
            leadingIcon = MeshtasticIcons.Info,
            trailingIcon = MeshtasticIcons.ChevronRight,
        ) {
            onNavigateToAbout()
        }

        AppVersionRows(
            hiddenFeaturesUnlocked = hiddenFeaturesUnlocked,
            appVersionName = appVersionName,
            onUnlockHiddenFeatures = onUnlockHiddenFeatures,
            onPlayChirpyHop = onPlayChirpyHop,
        )
    }
}

/** Empty tag means system default; the rest are the shipped locales, each named in its own language. */
@Composable
private fun languageOptions(): List<Pair<String, String>> {
    val overrides =
        mapOf(
            "" to stringResource(Res.string.preferences_system_default),
            "ht" to stringResource(Res.string.fr_HT),
            "pt-BR" to stringResource(Res.string.pt_BR),
            "zh" to stringResource(Res.string.zh_CN),
            "zh-TW" to stringResource(Res.string.zh_TW),
        )
    return (listOf("") + supportedLocaleTags).map { tag -> tag to (overrides[tag] ?: nativeLanguageName(tag)) }
}

@Composable
private fun LanguagePickerDialog(onSelectLanguage: (String) -> Unit, onDismiss: () -> Unit) {
    MeshtasticDialog(
        title = stringResource(Res.string.preferences_language),
        onDismiss = onDismiss,
        text = {
            val options = languageOptions()
            LazyColumn {
                items(options) { (tag, displayName) ->
                    ListItem(text = displayName, trailingIcon = null) {
                        onSelectLanguage(tag)
                        onDismiss()
                    }
                }
            }
        },
    )
}
