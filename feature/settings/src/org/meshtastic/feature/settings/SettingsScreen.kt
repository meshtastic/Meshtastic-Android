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
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.common.util.UnitsOverride
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.navigation.FirmwareRoute
import org.meshtastic.core.navigation.Route
import org.meshtastic.core.navigation.SettingsRoute
import org.meshtastic.core.navigation.WifiProvisionRoute
import org.meshtastic.core.repository.ConnectionIdentity
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.app_functions_settings
import org.meshtastic.core.resources.app_functions_settings_summary
import org.meshtastic.core.resources.app_settings
import org.meshtastic.core.resources.bottom_nav_settings
import org.meshtastic.core.resources.device_links
import org.meshtastic.core.resources.filter_settings
import org.meshtastic.core.resources.fr_HT
import org.meshtastic.core.resources.glasses_status_speak
import org.meshtastic.core.resources.glasses_status_speak_summary
import org.meshtastic.core.resources.help_and_documentation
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
import org.meshtastic.core.ui.icon.FilterList
import org.meshtastic.core.ui.icon.FormatPaint
import org.meshtastic.core.ui.icon.HelpOutline
import org.meshtastic.core.ui.icon.Language
import org.meshtastic.core.ui.icon.List
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.SettingsRemote
import org.meshtastic.core.ui.icon.VolumeUp
import org.meshtastic.core.ui.icon.Wifi
import org.meshtastic.core.ui.util.LocalGlassesStatusLauncher
import org.meshtastic.core.ui.util.isBluetoothSupported
import org.meshtastic.core.ui.util.rememberNotificationPermissionState
import org.meshtastic.feature.settings.component.AppInfoSection
import org.meshtastic.feature.settings.component.CacheLimitPreference
import org.meshtastic.feature.settings.component.DataExportItems
import org.meshtastic.feature.settings.component.ExpressiveSection
import org.meshtastic.feature.settings.component.FullMessageTimestampsSetting
import org.meshtastic.feature.settings.component.NotificationSection
import org.meshtastic.feature.settings.component.PermissionsSettingsContent
import org.meshtastic.feature.settings.component.PrivacySettingsContent
import org.meshtastic.feature.settings.component.RadioAdminAppBar
import org.meshtastic.feature.settings.component.ThemePickerDialog
import org.meshtastic.feature.settings.component.UnitsOption
import org.meshtastic.feature.settings.component.UnitsPickerDialog
import org.meshtastic.feature.settings.navigation.ConfigRoute
import org.meshtastic.feature.settings.navigation.ModuleRoute
import org.meshtastic.feature.settings.radio.DatabaseBackupActions
import org.meshtastic.feature.settings.radio.DeviceProfileTransfer
import org.meshtastic.feature.settings.radio.RadioConfigItemList
import org.meshtastic.feature.settings.radio.RadioConfigState
import org.meshtastic.feature.settings.radio.RadioConfigViewModel
import org.meshtastic.feature.settings.radio.rememberDatabaseBackupActions
import org.meshtastic.feature.settings.radio.rememberDeviceProfileTransfer
import org.meshtastic.feature.settings.search.SettingsSearchBar
import org.meshtastic.feature.settings.search.SettingsSearchViewModel

/**
 * The Settings tab on every platform: radio configuration, then this app's own settings while the local node is
 * selected. [settingsPlatform] decides which rows the shell can serve.
 */
@Composable
fun SettingsScreen(
    settingsViewModel: SettingsViewModel,
    radioConfigViewModel: RadioConfigViewModel,
    onNavigate: (Route) -> Unit,
    modifier: Modifier = Modifier,
    onClickNodeChip: (Int) -> Unit = {},
    onBack: (() -> Unit)? = null,
) {
    val state by radioConfigViewModel.radioConfigState.collectAsStateWithLifecycle()
    val destNode by radioConfigViewModel.destNode.collectAsStateWithLifecycle()
    val ourNode by settingsViewModel.ourNodeInfo.collectAsStateWithLifecycle()
    val isConnected by settingsViewModel.isConnected.collectAsStateWithLifecycle(false)
    val connectionIdentity by radioConfigViewModel.connectionIdentity.collectAsStateWithLifecycle()
    val localConfig by settingsViewModel.localConfig.collectAsStateWithLifecycle()
    val isOtaCapable by settingsViewModel.isOtaCapable.collectAsStateWithLifecycle()
    val databaseBackup = rememberDatabaseBackupActions()
    val profileTransfer = rememberDeviceProfileTransfer(radioConfigViewModel)

    Scaffold(
        modifier = modifier,
        topBar = {
            RadioAdminAppBar(
                title = stringResource(Res.string.bottom_nav_settings),
                isLocal = state.isLocal,
                destNode = destNode,
                onNavigateUp = { onBack?.invoke() },
                localSubtitle = ourNode?.effectiveLongName,
                ourNode = ourNode,
                onClickChip = { node -> onClickNodeChip(node.num) },
                showNodeChip = ourNode != null && isConnected && state.isLocal,
                // A back arrow only while administering another node from a pushed screen.
                canNavigateUp = onBack != null && !state.isLocal,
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
                    // This device's own settings are hidden below while administering another node; search hides them
                    // too.
                    includeAppLocal = state.isLocal,
                )
                RadioConfigSection(
                    state = state,
                    isManaged = localConfig.security?.is_managed ?: false,
                    connectionIdentity = connectionIdentity,
                    isOtaCapable = isOtaCapable,
                    destNum = destNode?.num,
                    databaseBackup = databaseBackup,
                    profileTransfer = profileTransfer,
                    onNavigate = onNavigate,
                )
                if (state.isLocal) {
                    AppSettingsSections(
                        ui = appSettingsUi(settingsViewModel, radioConfigViewModel),
                        onNavigate = onNavigate,
                    )
                }
                HelpSection(isLocal = state.isLocal, onNavigate = onNavigate)
            }
            ListScrollbar(scrollState)
        }
    }
}

@Composable
private fun RadioConfigSection(
    state: RadioConfigState,
    isManaged: Boolean,
    connectionIdentity: ConnectionIdentity?,
    isOtaCapable: Boolean,
    destNum: Int?,
    databaseBackup: DatabaseBackupActions,
    profileTransfer: DeviceProfileTransfer,
    onNavigate: (Route) -> Unit,
) {
    RadioConfigItemList(
        state = state,
        isManaged = isManaged,
        connectionIdentity = connectionIdentity,
        isOtaCapable = isOtaCapable,
        onRouteClick = { route ->
            when (route) {
                is ConfigRoute -> route.route
                is ModuleRoute -> route.route
                else -> null
            }?.let(onNavigate)
        },
        databaseBackupAvailable = databaseBackup.available,
        onBackupDatabase = databaseBackup.onBackup,
        onRestoreDatabase = databaseBackup.onRestore,
        destNum = destNum,
        onNavigate = onNavigate,
        onImport = profileTransfer.onImport,
        onExport = profileTransfer.onExport,
    )
}

/** This app's own settings, read from and written to the two view models the screen holds. */
private data class AppSettingsUi(
    val provideLocation: Boolean,
    val onToggleLocation: (Boolean) -> Unit,
    val startProvideLocation: () -> Unit,
    val stopProvideLocation: () -> Unit,
    val analyticsEnabled: Boolean,
    val onToggleAnalytics: () -> Unit,
    val homoglyphEnabled: Boolean,
    val onToggleHomoglyph: () -> Unit,
    val appearance: AppearanceUi,
    val cacheLimit: Int,
    val onCheckEvictionCount: suspend (Int) -> Int,
    val onSetCacheLimit: (Int) -> Unit,
    val nodeShortName: String,
    val onExportRangeTest: (CommonUri) -> Unit,
    val onExportData: (CommonUri) -> Unit,
    val onExportNodeDb: (CommonUri) -> Unit,
    val notifications: NotificationsUi,
    val hiddenFeaturesUnlocked: Boolean,
    val onUnlockHiddenFeatures: () -> Unit,
    val appVersionName: String,
    val onShowAppIntro: () -> Unit,
)

private data class AppearanceUi(
    val unitsOverride: UnitsOverride,
    val onSetUnits: (UnitsOverride) -> Unit,
    val onSetTheme: (Int) -> Unit,
    val onSetLocale: (String) -> Unit,
    val showFullMessageTimestamps: Boolean,
    val onSetFullMessageTimestamps: (Boolean) -> Unit,
)

private data class NotificationsUi(
    val messages: Boolean,
    val onMessages: (Boolean) -> Unit,
    val nodeEvents: Boolean,
    val onNodeEvents: (Boolean) -> Unit,
    val lowBattery: Boolean,
    val onLowBattery: (Boolean) -> Unit,
    val reactions: Boolean,
    val onReactions: (Boolean) -> Unit,
    val newWaypoints: Boolean,
    val onNewWaypoints: (Boolean) -> Unit,
)

@Composable
private fun appSettingsUi(settings: SettingsViewModel, radio: RadioConfigViewModel): AppSettingsUi {
    val ourNode by settings.ourNodeInfo.collectAsStateWithLifecycle()
    return AppSettingsUi(
        provideLocation = settings.provideLocation.collectAsStateWithLifecycle().value,
        onToggleLocation = settings::setProvideLocation,
        startProvideLocation = settings::startProvidingLocation,
        stopProvideLocation = settings::stopProvidingLocation,
        analyticsEnabled = radio.analyticsAllowedFlow.collectAsStateWithLifecycle(true).value,
        onToggleAnalytics = radio::toggleAnalyticsAllowed,
        homoglyphEnabled = radio.homoglyphEncodingEnabledFlow.collectAsStateWithLifecycle(false).value,
        onToggleHomoglyph = radio::toggleHomoglyphCharactersEncodingEnabled,
        appearance =
        AppearanceUi(
            unitsOverride = UnitsOverride.fromValue(settings.unitsOverride.collectAsStateWithLifecycle().value),
            onSetUnits = settings::setUnitsOverride,
            onSetTheme = settings::setTheme,
            onSetLocale = settings::setLocale,
            showFullMessageTimestamps = settings.showFullMessageTimestamps.collectAsStateWithLifecycle().value,
            onSetFullMessageTimestamps = settings::setShowFullMessageTimestamps,
        ),
        cacheLimit = settings.dbCacheLimit.collectAsStateWithLifecycle().value,
        onCheckEvictionCount = settings::cachedDeviceCountExceeding,
        onSetCacheLimit = settings::setDbCacheLimit,
        nodeShortName = ourNode?.user?.short_name.orEmpty(),
        onExportRangeTest = settings::saveRangeTestCsv,
        onExportData = { settings.saveDataCsv(it) },
        onExportNodeDb = settings::saveNodeDbJson,
        notifications =
        NotificationsUi(
            messages = settings.messagesEnabled.collectAsStateWithLifecycle().value,
            onMessages = settings::setMessagesEnabled,
            nodeEvents = settings.nodeEventsEnabled.collectAsStateWithLifecycle().value,
            onNodeEvents = settings::setNodeEventsEnabled,
            lowBattery = settings.lowBatteryEnabled.collectAsStateWithLifecycle().value,
            onLowBattery = settings::setLowBatteryEnabled,
            reactions = settings.reactionsEnabled.collectAsStateWithLifecycle().value,
            onReactions = settings::setReactionsEnabled,
            newWaypoints = settings.newWaypointsEnabled.collectAsStateWithLifecycle().value,
            onNewWaypoints = settings::setNewWaypointsEnabled,
        ),
        hiddenFeaturesUnlocked = settings.hiddenFeaturesUnlocked.collectAsStateWithLifecycle().value,
        onUnlockHiddenFeatures = settings::unlockHiddenFeatures,
        appVersionName = settings.appVersionName,
        onShowAppIntro = settings::showAppIntro,
    )
}

@Composable
private fun ColumnScope.AppSettingsSections(ui: AppSettingsUi, onNavigate: (Route) -> Unit) {
    val actions = rememberPlatformSettingsActions()
    // Ahead of the app settings: onboarding runs once, so this is the only way back to a skipped or declined
    // permission.
    PermissionsSettingsContent(
        needsPreciseLocation = ui.provideLocation,
        inBrowser = settingsPlatform.browserPermissions,
    )

    ExpressiveSection(title = stringResource(Res.string.app_settings)) {
        PrivacySettingsContent(
            analyticsAvailable = actions.analyticsAvailable,
            analyticsEnabled = ui.analyticsEnabled,
            onToggleAnalytics = ui.onToggleAnalytics,
            locationAvailable = settingsPlatform.deviceLocation,
            provideLocation = ui.provideLocation,
            onToggleLocation = ui.onToggleLocation,
            homoglyphEnabled = ui.homoglyphEnabled,
            onToggleHomoglyph = ui.onToggleHomoglyph,
            startProvideLocation = ui.startProvideLocation,
            stopProvideLocation = ui.stopProvideLocation,
            locationBlockedToast =
            if (settingsPlatform.browserPermissions) {
                Res.string.permission_blocked_in_browser_notice
            } else {
                Res.string.location_precise_blocked_toast
            },
        )
        AppearanceItems(ui.appearance, actions)
        if (settingsPlatform.databasePerDevice) {
            CacheLimitPreference(
                cacheLimit = ui.cacheLimit,
                onCheckEvictionCount = ui.onCheckEvictionCount,
                onSetCacheLimit = ui.onSetCacheLimit,
            )
        }
        DataExportItems(
            nodeShortName = ui.nodeShortName,
            onExportRangeTest = ui.onExportRangeTest,
            onExportData = ui.onExportData,
            onExportNodeDb = ui.onExportNodeDb,
        )
        AppScreenLinks(appFunctionsAvailable = actions.appFunctionsAvailable, onNavigate = onNavigate)
    }

    if (settingsPlatform.notificationToggles) {
        val n = ui.notifications
        NotificationSection(
            messagesEnabled = n.messages,
            onToggleMessages = n.onMessages,
            nodeEventsEnabled = n.nodeEvents,
            onToggleNodeEvents = n.onNodeEvents,
            lowBatteryEnabled = n.lowBattery,
            onToggleLowBattery = n.onLowBattery,
            reactionsEnabled = n.reactions,
            onToggleReactions = n.onReactions,
            newWaypointsEnabled = n.newWaypoints,
            onToggleNewWaypoints = n.onNewWaypoints,
            permission = rememberNotificationPermissionState(),
        )
    }

    AppInfoSection(
        appVersionName = ui.appVersionName,
        hiddenFeaturesUnlocked = ui.hiddenFeaturesUnlocked,
        onUnlockHiddenFeatures = ui.onUnlockHiddenFeatures,
        onShowAppIntro = ui.onShowAppIntro.takeIf { settingsPlatform.appIntro },
        onOpenNotificationSettings = actions.openAppNotificationSettings,
        onOpenSystemSettings = actions.openSystemSettings,
        onNavigateToAbout = { onNavigate(SettingsRoute.About) },
        onPlayChirpyHop = { onNavigate(FirmwareRoute.ChirpyHop) },
    )
}

@Composable
private fun ColumnScope.AppearanceItems(ui: AppearanceUi, actions: PlatformSettingsActions) {
    var showLanguagePicker by rememberSaveable { mutableStateOf(false) }
    var showThemePicker by rememberSaveable { mutableStateOf(false) }
    var showUnitsPicker by rememberSaveable { mutableStateOf(false) }

    if (showLanguagePicker) {
        LanguagePickerDialog(
            onSelectLanguage = { tag ->
                ui.onSetLocale(tag)
                actions.applyLocale(tag)
            },
            onDismiss = { showLanguagePicker = false },
        )
    }
    if (showThemePicker) {
        ThemePickerDialog(onClickTheme = ui.onSetTheme, onDismiss = { showThemePicker = false })
    }
    if (showUnitsPicker) {
        UnitsPickerDialog(
            current = ui.unitsOverride,
            onClickUnits = ui.onSetUnits,
            onDismiss = { showUnitsPicker = false },
        )
    }

    val systemLanguageSettings = actions.openSystemLanguageSettings
    ListItem(
        text = stringResource(Res.string.preferences_language),
        leadingIcon = MeshtasticIcons.Language,
        trailingIcon = if (systemLanguageSettings != null) MeshtasticIcons.ChevronRight else null,
    ) {
        systemLanguageSettings?.invoke() ?: run { showLanguagePicker = true }
    }
    ListItem(text = stringResource(Res.string.theme), leadingIcon = MeshtasticIcons.FormatPaint, trailingIcon = null) {
        showThemePicker = true
    }
    ListItem(
        text = stringResource(Res.string.units),
        supportingText = stringResource(UnitsOption.entries.first { it.override == ui.unitsOverride }.label),
        leadingIcon = MeshtasticIcons.Distance,
        trailingIcon = null,
    ) {
        showUnitsPicker = true
    }
    FullMessageTimestampsSetting(
        checked = ui.showFullMessageTimestamps,
        onCheckedChange = ui.onSetFullMessageTimestamps,
    )
}

@Composable
private fun ColumnScope.AppScreenLinks(appFunctionsAvailable: Boolean, onNavigate: (Route) -> Unit) {
    ListItem(text = stringResource(Res.string.node_layout_section_title), leadingIcon = MeshtasticIcons.List) {
        onNavigate(SettingsRoute.NodeList)
    }
    // Wi-Fi provisioning reaches the device over BLE.
    if (settingsPlatform.wifiProvisioning && isBluetoothSupported()) {
        ListItem(text = stringResource(Res.string.wifi_devices), leadingIcon = MeshtasticIcons.Wifi) {
            onNavigate(WifiProvisionRoute.WifiProvision())
        }
    }
    ListItem(text = stringResource(Res.string.filter_settings), leadingIcon = MeshtasticIcons.FilterList) {
        onNavigate(SettingsRoute.FilterSettings)
    }
    if (appFunctionsAvailable) {
        ListItem(
            text = stringResource(Res.string.app_functions_settings),
            supportingText = stringResource(Res.string.app_functions_settings_summary),
            leadingIcon = MeshtasticIcons.SettingsRemote,
        ) {
            onNavigate(SettingsRoute.AppFunctionsSettings)
        }
    }
    LocalGlassesStatusLauncher.current()?.let { speakOnGlasses ->
        ListItem(
            text = stringResource(Res.string.glasses_status_speak),
            supportingText = stringResource(Res.string.glasses_status_speak_summary),
            leadingIcon = MeshtasticIcons.VolumeUp,
            trailingIcon = null,
            onClick = speakOnGlasses,
        )
    }
}

@Composable
private fun HelpSection(isLocal: Boolean, onNavigate: (Route) -> Unit) {
    if (!settingsPlatform.helpDocs && !isLocal) return
    ExpressiveSection(title = stringResource(Res.string.help_and_documentation)) {
        if (settingsPlatform.helpDocs) {
            ListItem(
                text = stringResource(Res.string.help_and_documentation),
                leadingIcon = MeshtasticIcons.HelpOutline,
            ) {
                onNavigate(SettingsRoute.HelpDocs)
            }
        }
        if (isLocal) {
            ListItem(text = stringResource(Res.string.device_links), leadingIcon = MeshtasticIcons.Device) {
                onNavigate(SettingsRoute.DeviceLinks)
            }
        }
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
