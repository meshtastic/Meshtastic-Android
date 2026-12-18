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
package org.meshtastic.desktop.di

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import org.meshtastic.core.common.BuildConfigProvider
import org.meshtastic.core.common.di.PROCESS_LIFECYCLE
import org.meshtastic.desktop.DesktopBuildConfig

/**
 * Synthetic [LifecycleOwner] that stays permanently in [Lifecycle.State.RESUMED]. Replaces Android's
 * `ProcessLifecycleOwner` for desktop.
 */
class DesktopProcessLifecycleOwner : LifecycleOwner {
    private val registry = LifecycleRegistry(this)

    init {
        registry.currentState = Lifecycle.State.RESUMED
    }

    override val lifecycle: Lifecycle
        get() = registry
}

/**
 * Desktop platform infrastructure: [BuildConfigProvider] and the process [Lifecycle].
 *
 * The DataStore instances the `commonMain` implementations need come from `core:prefs` (`JvmPrefsStoreFactory`) and
 * `core:datastore` (`JvmProtoStorePaths`, `CoreDatastoreJvmBindings`).
 */
@ContributesTo(AppScope::class)
@BindingContainer
object DesktopPlatformBindings {

    /** Values generated at build time by `generateDesktopBuildConfig`. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideBuildConfigProvider(): BuildConfigProvider = object : BuildConfigProvider {
        override val isDebug: Boolean = DesktopBuildConfig.IS_DEBUG
        override val applicationId: String = DesktopBuildConfig.APPLICATION_ID
        override val versionCode: Int = DesktopBuildConfig.VERSION_CODE
        override val versionName: String = DesktopBuildConfig.VERSION_NAME
        override val absoluteMinFwVersion: String = DesktopBuildConfig.ABS_MIN_FW_VERSION
        override val minFwVersion: String = DesktopBuildConfig.MIN_FW_VERSION
    }

    // LifecycleRegistry holds its owner weakly, so the owner is a scoped binding too:
    // once it is collected, addObserver silently stops registering.
    @Provides
    @SingleIn(AppScope::class)
    fun provideProcessLifecycleOwner(): DesktopProcessLifecycleOwner = DesktopProcessLifecycleOwner()

    @Provides
    @SingleIn(AppScope::class)
    @Named(PROCESS_LIFECYCLE)
    fun provideProcessLifecycle(owner: DesktopProcessLifecycleOwner): Lifecycle = owner.lifecycle
}
