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
package org.meshtastic.web.di

import androidx.lifecycle.Lifecycle
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import org.meshtastic.core.common.BuildConfigProvider
import org.meshtastic.core.common.database.DatabaseManager
import org.meshtastic.core.common.di.PROCESS_LIFECYCLE
import org.meshtastic.web.WebBuildConfig
import org.meshtastic.web.db.WebDatabaseManager
import org.meshtastic.web.lifecycle.WebProcessLifecycleOwner

/** Web platform infrastructure: [BuildConfigProvider], the process [Lifecycle] and the single-database manager. */
@ContributesTo(AppScope::class)
@BindingContainer
object WebPlatformBindings {

    /** Values generated at build time by `generateWebBuildConfig`. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideBuildConfigProvider(): BuildConfigProvider = object : BuildConfigProvider {
        override val isDebug: Boolean = WebBuildConfig.IS_DEBUG
        override val applicationId: String = WebBuildConfig.APPLICATION_ID
        override val versionCode: Int = WebBuildConfig.VERSION_CODE
        override val versionName: String = WebBuildConfig.VERSION_NAME
        override val absoluteMinFwVersion: String = WebBuildConfig.ABS_MIN_FW_VERSION
        override val minFwVersion: String = WebBuildConfig.MIN_FW_VERSION
    }

    @Provides
    @SingleIn(AppScope::class)
    fun provideProcessLifecycleOwner(): WebProcessLifecycleOwner = WebProcessLifecycleOwner()

    @Provides
    @SingleIn(AppScope::class)
    @Named(PROCESS_LIFECYCLE)
    fun provideProcessLifecycle(owner: WebProcessLifecycleOwner): Lifecycle = owner.lifecycle

    /** One OPFS database serves every device, so there is nothing to switch, evict or associate. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideDatabaseManager(): DatabaseManager = WebDatabaseManager()
}
