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
package org.meshtastic.core.common.di

import kotlin.concurrent.Volatile

/**
 * Holds the running app's Metro dependency graph for code the graph does not construct (Android framework classes,
 * Glance widgets, workers) and for composition-root glue. Composables get their dependencies through ViewModels, not
 * from here. The app entry point sets it once at startup and clears it on shutdown.
 */
object AppGraphHolder {
    @Volatile var graph: Any? = null
}

/**
 * Returns the held graph as [T], an accessor interface contributed with `@ContributesTo(AppScope::class)`.
 *
 * @throws IllegalStateException if the graph is not set yet or does not implement [T].
 */
inline fun <reified T : Any> graphAccessor(): T {
    val graph = checkNotNull(AppGraphHolder.graph) { "AppGraphHolder.graph is not set; create the graph at startup" }
    return graph as? T ?: error("${graph::class.simpleName} does not implement ${T::class.simpleName}")
}
