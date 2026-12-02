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
package org.meshtastic.app.di

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metrox.viewmodel.ViewModelGraph
import org.meshtastic.core.service.worker.MetroWorkerFactory

/**
 * The Android app's dependency graph. Every `@ContributesTo`, `@ContributesBinding` and `@ContributesIntoMap`
 * declaration on the classpath aggregates into it; the flavor source sets contribute their own bindings.
 */
@DependencyGraph(AppScope::class)
interface AndroidAppGraph : ViewModelGraph {
    /** Installed as WorkManager's worker factory in [org.meshtastic.app.MeshUtilApplication]. */
    val workerFactory: MetroWorkerFactory

    @DependencyGraph.Factory
    fun interface Factory {
        fun create(@Provides application: Application): AndroidAppGraph
    }
}
