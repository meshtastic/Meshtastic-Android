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
package org.meshtastic.app

import android.content.ComponentName
import android.content.pm.PackageManager
import org.meshtastic.app.manifest.ComponentKind
import org.meshtastic.app.manifest.MergedManifest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BundledSqliteGuardTest {

    @Test
    fun `a library that fails to link means the device is unsupported`() {
        assertFalse(
            bundledSqliteLoads(supportedAbis = { listOf("x86") }) {
                throw UnsatisfiedLinkError("dlopen failed: library not found")
            },
        )
    }

    @Test
    fun `a library that loads means the device is supported`() {
        assertTrue(bundledSqliteLoads {})
    }

    @Test
    fun `a failure other than linking is not mistaken for an unsupported device`() {
        assertFailsWith<IllegalStateException> { bundledSqliteLoads { throw IllegalStateException("bug") } }
    }

    @Test
    fun `library components are not entry points`() {
        assertFalse(isAppEntryPoint("androidx.work.impl.background.systemjob.SystemJobService"))
        assertFalse(isAppEntryPoint("androidx.glance.appwidget.MyPackageReplacedReceiver"))
        assertFalse(isAppEntryPoint("com.google.firebase.provider.FirebaseInitProvider"))
    }

    @Test
    fun `entry points are every receiver and service the app declares and nothing from a library`() {
        val expected = buildSet {
            add("org.meshtastic.core.service.BootCompleteReceiver")
            add("org.meshtastic.core.service.MeshService")
            add("org.meshtastic.core.service.ConversationActionService")
            add("org.meshtastic.core.service.LiveUpdateStopReceiver")
            add("org.meshtastic.core.service.MeshQuickSettingsTileService")
            add("org.meshtastic.core.nfc.MeshtasticHostApduService")
            add("org.meshtastic.feature.widget.LocalStatsWidgetReceiver")
            add("org.meshtastic.feature.widget.NodeTrackerWidgetReceiver")
            add("org.meshtastic.feature.widget.TelemetryWidgetReceiver")
            if (BuildConfig.FLAVOR == "google") add("org.meshtastic.app.ai.appfunctions.MeshtasticAppFunctionService")
        }

        val declared =
            MergedManifest.load()
                .components
                .filter { it.kind == ComponentKind.RECEIVER || it.kind == ComponentKind.SERVICE }
                .map { it.name }
                .filter(::isAppEntryPoint)
                .toSet()

        assertEquals(expected, declared)
    }

    private class FakeComponentEnabler(initial: Map<ComponentName, Int>) : ComponentEnabler {
        val states = initial.toMutableMap()

        override fun enabledSetting(component: ComponentName) = states.getValue(component)

        override fun setEnabledSetting(component: ComponentName, state: Int) {
            states[component] = state
        }
    }

    private val meshService = ComponentName("org.meshtastic.app", "org.meshtastic.core.service.MeshService")
    private val bootReceiver = ComponentName("org.meshtastic.app", "org.meshtastic.core.service.BootCompleteReceiver")
    private val entryPoints = listOf(meshService, bootReceiver)

    @Test
    fun `disabling then restoring returns every entry point to its manifest default`() {
        val components =
            FakeComponentEnabler(entryPoints.associateWith { PackageManager.COMPONENT_ENABLED_STATE_DEFAULT })

        disableAppEntryPoints(entryPoints, components)
        entryPoints.forEach {
            assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, components.states.getValue(it), it.className)
        }

        restoreAppEntryPoints(entryPoints, components)
        entryPoints.forEach {
            assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, components.states.getValue(it), it.className)
        }
    }

    @Test
    fun `restoring leaves a component someone else enabled as it is`() {
        val components =
            FakeComponentEnabler(
                mapOf(
                    meshService to PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    bootReceiver to PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                ),
            )

        restoreAppEntryPoints(entryPoints, components)

        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, components.states.getValue(meshService))
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, components.states.getValue(bootReceiver))
    }
}
