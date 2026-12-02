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
package org.meshtastic.feature.settings.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import org.meshtastic.core.common.BuildConfigProvider
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.repository.TakPrefs
import org.meshtastic.core.takserver.TAKMeshIntegration
import org.meshtastic.core.takserver.TAKServerManager
import org.meshtastic.core.takserver.TakCertificateProvider
import org.meshtastic.core.ui.util.SnackbarManager

@ContributesTo(AppScope::class)
interface FeatureSettingsNonWebAccessors {
    val takPrefs: TakPrefs
    val takServerManager: TAKServerManager
    val takCertificateProvider: TakCertificateProvider
    val snackbarManager: SnackbarManager
    val nodeRepository: NodeRepository
    val radioConfigRepository: RadioConfigRepository
    val buildConfigProvider: BuildConfigProvider
    val takMeshIntegration: TAKMeshIntegration
}
