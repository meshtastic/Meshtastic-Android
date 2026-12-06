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
import dev.zacsweers.metro.gradle.ExperimentalMetroGradleApi
import dev.zacsweers.metro.gradle.MetroPluginExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.apply
import org.gradle.kotlin.dsl.configure
import org.meshtastic.buildlogic.libs
import org.meshtastic.buildlogic.plugin

class MetroConventionPlugin : Plugin<Project> {
    @OptIn(ExperimentalMetroGradleApi::class)
    override fun apply(target: Project) {
        with(target) {
            // The Metro plugin adds dev.zacsweers.metro:runtime to every Kotlin target itself.
            apply(plugin = libs.plugin("metro").get().pluginId)
            // A contribution behind an `implementation` edge never reaches the graph; Metro checks only JVM and
            // Android.
            if (path in HIDDEN_DEPENDENCY_CHECKED_GRAPHS) {
                extensions.configure<MetroPluginExtension> { hiddenDependencies { checkOnCompile.set(true) } }
            }
        }
    }
}

private val HIDDEN_DEPENDENCY_CHECKED_GRAPHS = setOf(":androidApp", ":desktopApp")
