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

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eygraber.uri.toKmpUri
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.qualifier.named
import org.meshtastic.core.common.di.GOOGLE_SERVICES_AVAILABLE
import org.meshtastic.core.common.util.UnitsOverride
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.navigation.FirmwareRoute
import org.meshtastic.core.navigation.Route
import org.meshtastic.core.navigation.SettingsRoute
import org.meshtastic.core.navigation.WifiProvisionRoute
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.app_functions_settings
import org.meshtastic.core.resources.app_functions_settings_summary
import org.meshtastic.core.resources.app_settings
import org.meshtastic.core.resources.bottom_nav_settings
import org.meshtastic.core.resources.device_links
import org.meshtastic.core.resources.export_configuration
import org.meshtastic.core.resources.filter_settings
import org.meshtastic.core.resources.help_and_documentation
import org.meshtastic.core.resources.import_configuration
import org.meshtastic.core.resources.node_layout_section_title
import org.meshtastic.core.resources.preferences_language
import org.meshtastic.core.resources.wifi_devices
import org.meshtastic.core.ui.component.ListItem
import org.meshtastic.core.ui.component.MeshtasticDialog
import org.meshtastic.core.ui.icon.Device
import org.meshtastic.core.ui.icon.FilterList
import org.meshtastic.core.ui.icon.HelpOutline
import org.meshtastic.core.ui.icon.List
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.SettingsRemote
import org.meshtastic.core.ui.icon.Wifi
import org.meshtastic.core.ui.util.isBluetoothSupported
import org.meshtastic.feature.settings.component.AppInfoSection
import org.meshtastic.feature.settings.component.AppearanceSettingsContent
import org.meshtastic.feature.settings.component.ExpressiveSection
import org.meshtastic.feature.settings.component.PermissionsSettingsContent
import org.meshtastic.feature.settings.component.PersistenceSettingsContent
import org.meshtastic.feature.settings.component.PrivacySettingsContent
import org.meshtastic.feature.settings.component.RadioAdminAppBar
import org.meshtastic.feature.settings.component.ThemePickerDialog
import org.meshtastic.feature.settings.component.UnitsOption
import org.meshtastic.feature.settings.component.UnitsPickerDialog
import org.meshtastic.feature.settings.navigation.ConfigRoute
import org.meshtastic.feature.settings.navigation.ModuleRoute
import org.meshtastic.feature.settings.radio.RadioConfigItemList
import org.meshtastic.feature.settings.radio.RadioConfigViewModel
import org.meshtastic.feature.settings.radio.component.EditDeviceProfileDialog
import org.meshtastic.feature.settings.radio.rememberDatabaseBackupActions
import org.meshtastic.feature.settings.search.SettingsSearchBar
import org.meshtastic.feature.settings.search.SettingsSearchViewModel
import org.meshtastic.feature.settings.util.LanguageUtils
import org.meshtastic.feature.settings.util.LanguageUtils.languageMap
import org.meshtastic.feature.settings.util.deviceProfileExportFileName
import org.meshtastic.proto.DeviceProfile
import kotlin.time.Instant.Companion.fromEpochMilliseconds

@Suppress("LongMethod", "CyclomaticComplexMethod")
@Composable
fun SettingsScreen(
    settingsViewModel: SettingsViewModel,
    viewModel: RadioConfigViewModel,
    onClickNodeChip: (Int) -> Unit = {},
    onNavigate: (Route) -> Unit = {},
    onBack: (() -> Unit)? = null,
) {
    val appFunctionsAvailable: Boolean = koinInject(qualifier = named(GOOGLE_SERVICES_AVAILABLE))
    val hiddenFeaturesUnlocked by settingsViewModel.hiddenFeaturesUnlocked.collectAsStateWithLifecycle()
    val localConfig by settingsViewModel.localConfig.collectAsStateWithLifecycle()
    val ourNode by settingsViewModel.ourNodeInfo.collectAsStateWithLifecycle()
    val isConnected by settingsViewModel.isConnected.collectAsStateWithLifecycle(false)
    val isOtaCapable by settingsViewModel.isOtaCapable.collectAsStateWithLifecycle()
    val showFullMessageTimestamps by settingsViewModel.showFullMessageTimestamps.collectAsStateWithLifecycle()
    val allowCustomDurations by settingsViewModel.allowCustomDurations.collectAsStateWithLifecycle()
    val destNode by viewModel.destNode.collectAsStateWithLifecycle()
    val state by viewModel.radioConfigState.collectAsStateWithLifecycle()

    val databaseBackup = rememberDatabaseBackupActions()
    var deviceProfile by remember { mutableStateOf<DeviceProfile?>(null) }
    var showEditDeviceProfileDialog by remember { mutableStateOf(false) }

    val importConfigLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == Activity.RESULT_OK) {
                showEditDeviceProfileDialog = true
                it.data?.data?.let { uri ->
                    viewModel.importProfile(uri.toKmpUri()) { profile -> deviceProfile = profile }
                }
            }
        }

    val exportConfigLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == Activity.RESULT_OK) {
                val profile = deviceProfile
                val uri = it.data?.data
                if (uri != null && profile != null) viewModel.exportProfile(uri.toKmpUri(), profile)
            }
        }

    if (showEditDeviceProfileDialog) {
        EditDeviceProfileDialog(
            title =
            if (deviceProfile != null) {
                stringResource(Res.string.import_configuration)
            } else {
                stringResource(Res.string.export_configuration)
            },
            deviceProfile = deviceProfile ?: viewModel.currentDeviceProfile,
            onConfirm = {
                showEditDeviceProfileDialog = false
                if (deviceProfile != null) {
                    viewModel.installProfile(it)
                } else {
                    deviceProfile = it
                    val dateStr =
                        fromEpochMilliseconds(nowMillis)
                            .toLocalDateTime(TimeZone.currentSystemDefault())
                            .format(
                                LocalDateTime.Format {
                                    year()
                                    monthNumber()
                                    day()
                                },
                            )
                    val fileName = deviceProfileExportFileName(it.long_name, it.short_name, dateStr)
                    val intent =
                        Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "application/*"
                            putExtra(Intent.EXTRA_TITLE, fileName)
                        }
                    exportConfigLauncher.launch(intent)
                }
            },
            onDismiss = {
                showEditDeviceProfileDialog = false
                deviceProfile = null
            },
        )
    }

    var showLanguagePickerDialog by rememberSaveable { mutableStateOf(false) }
    if (showLanguagePickerDialog) {
        LanguagePickerDialog(
            onDismiss = { showLanguagePickerDialog = false },
            onSelect = { languageTag -> settingsViewModel.setLocale(languageTag) },
        )
    }

    var showThemePickerDialog by rememberSaveable { mutableStateOf(false) }
    var showUnitsPickerDialog by rememberSaveable { mutableStateOf(false) }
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

    Scaffold(
        topBar = {
            // Show back arrow when remotely administering (caller supplies onBack and we're not on the local node).
            val showBack = onBack != null && !state.isLocal
            RadioAdminAppBar(
                title = stringResource(Res.string.bottom_nav_settings),
                isLocal = state.isLocal,
                destNode = destNode,
                onNavigateUp = { onBack?.invoke() },
                localSubtitle = ourNode?.effectiveLongName,
                ourNode = ourNode,
                onClickChip = { node -> onClickNodeChip(node.num) },
                showNodeChip = ourNode != null && isConnected && state.isLocal,
                canNavigateUp = showBack,
            )
        },
    ) { paddingValues ->
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(paddingValues).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SettingsSearchBar(
                viewModel = koinViewModel<SettingsSearchViewModel>(),
                onNavigate = onNavigate,
                // This phone's own settings are hidden below while administering another node; search hides them too.
                includeAppLocal = state.isLocal,
            )

            RadioConfigItemList(
                state = state,
                isManaged = localConfig.security?.is_managed ?: false,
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
                onImport = {
                    viewModel.clearPacketResponse()
                    deviceProfile = null
                    val intent =
                        Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "application/*"
                        }
                    importConfigLauncher.launch(intent)
                },
                onExport = {
                    viewModel.clearPacketResponse()
                    deviceProfile = null
                    showEditDeviceProfileDialog = true
                },
                databaseBackupAvailable = databaseBackup.available,
                onBackupDatabase = databaseBackup.onBackup,
                onRestoreDatabase = databaseBackup.onRestore,
                destNum = destNode?.num,
                onNavigate = onNavigate,
            )

            // App-local settings are only relevant when configuring the local node
            if (state.isLocal) {
                val provideLocation = settingsViewModel.provideLocation.collectAsStateWithLifecycle().value
                // Ahead of the app settings block: onboarding runs once, so this is the only place a user who skipped
                // or declined a permission can find their way back to it.
                PermissionsSettingsContent(needsPreciseLocation = provideLocation)

                ExpressiveSection(title = stringResource(Res.string.app_settings)) {
                    PrivacySettingsContent(
                        analyticsAvailable = appFunctionsAvailable,
                        analyticsEnabled = viewModel.analyticsAllowedFlow.collectAsStateWithLifecycle(true).value,
                        onToggleAnalytics = { viewModel.toggleAnalyticsAllowed() },
                        provideLocation = provideLocation,
                        onToggleLocation = { settingsViewModel.setProvideLocation(it) },
                        homoglyphEnabled =
                        viewModel.homoglyphEncodingEnabledFlow.collectAsStateWithLifecycle(false).value,
                        onToggleHomoglyph = { viewModel.toggleHomoglyphCharactersEncodingEnabled() },
                        startProvideLocation = { settingsViewModel.startProvidingLocation() },
                        stopProvideLocation = { settingsViewModel.stopProvidingLocation() },
                    )
                    AppearanceSettingsContent(
                        showFullMessageTimestamps = showFullMessageTimestamps,
                        onShowFullMessageTimestampsChange = settingsViewModel::setShowFullMessageTimestamps,
                        allowCustomDurations = allowCustomDurations,
                        onAllowCustomDurationsChange = settingsViewModel::setAllowCustomDurations,
                        onShowLanguagePicker = { showLanguagePickerDialog = true },
                        onShowThemePicker = { showThemePickerDialog = true },
                        unitsSummary = stringResource(UnitsOption.entries.first { it.override == unitsOverride }.label),
                        onShowUnitsPicker = { showUnitsPickerDialog = true },
                    )
                    PersistenceSettingsContent(
                        cacheLimit = settingsViewModel.dbCacheLimit.collectAsStateWithLifecycle().value,
                        onCheckCacheLimitEvictionCount = { settingsViewModel.cachedDeviceCountExceeding(it) },
                        onSetCacheLimit = { settingsViewModel.setDbCacheLimit(it) },
                        nodeShortName = ourNode?.user?.short_name ?: "",
                        onExportData = { settingsViewModel.saveDataCsv(it.toKmpUri()) },
                        onExportNodeDb = { settingsViewModel.saveNodeDbJson(it) },
                    )
                    ListItem(
                        text = stringResource(Res.string.node_layout_section_title),
                        leadingIcon = MeshtasticIcons.List,
                    ) {
                        onNavigate(SettingsRoute.NodeList)
                    }
                    // Wi-Fi provisioning reaches the device over BLE.
                    if (isBluetoothSupported()) {
                        ListItem(text = stringResource(Res.string.wifi_devices), leadingIcon = MeshtasticIcons.Wifi) {
                            onNavigate(WifiProvisionRoute.WifiProvision())
                        }
                    }
                    ListItem(
                        text = stringResource(Res.string.filter_settings),
                        leadingIcon = MeshtasticIcons.FilterList,
                    ) {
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
                }

                AppInfoSection(
                    appVersionName = settingsViewModel.appVersionName,
                    hiddenFeaturesUnlocked = hiddenFeaturesUnlocked,
                    onUnlockHiddenFeatures = { settingsViewModel.unlockHiddenFeatures() },
                    onShowAppIntro = { settingsViewModel.showAppIntro() },
                    onNavigateToAbout = { onNavigate(SettingsRoute.About) },
                    onPlayChirpyHop = { onNavigate(FirmwareRoute.ChirpyHop) },
                )
            }

            ExpressiveSection(title = stringResource(Res.string.help_and_documentation)) {
                ListItem(
                    text = stringResource(Res.string.help_and_documentation),
                    leadingIcon = MeshtasticIcons.HelpOutline,
                ) {
                    onNavigate(SettingsRoute.HelpDocs)
                }
                if (state.isLocal) {
                    ListItem(text = stringResource(Res.string.device_links), leadingIcon = MeshtasticIcons.Device) {
                        onNavigate(SettingsRoute.DeviceLinks)
                    }
                }
            }
        }
    }
}

@Composable
private fun LanguagePickerDialog(onDismiss: () -> Unit, onSelect: (String) -> Unit) {
    MeshtasticDialog(
        title = stringResource(Res.string.preferences_language),
        onDismiss = onDismiss,
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                languageMap().forEach { (languageTag, languageName) ->
                    ListItem(text = languageName, trailingIcon = null) {
                        LanguageUtils.setAppLocale(languageTag)
                        onSelect(languageTag)
                        onDismiss()
                    }
                }
            }
        },
    )
}
