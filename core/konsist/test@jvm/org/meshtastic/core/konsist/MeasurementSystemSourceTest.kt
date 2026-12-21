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
package org.meshtastic.core.konsist

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * UI formatting follows the OS locale, never the radio's `DisplayConfig.DisplayUnits` — that field configures the
 * device's own screen and honoring it in-app produced a split-brain where distance obeyed the radio while temperature
 * obeyed the phone (#6840). App code takes units from `MeasurementSystem`/`getSystemMeasurementSystem()` in
 * `core/common` instead.
 *
 * Enforced as an architecture rule because the proto enum is one import away everywhere and a single new call site
 * silently reintroduces the split for every screen it formats.
 */
class MeasurementSystemSourceTest {

    /**
     * The schema label map and profile picker enumerate values for the device's own screen. Neither uses them to format
     * measurements in the app.
     */
    private val deviceConfigAllowlist =
        setOf(
            "/core/model/src/org/meshtastic/core/model/SchemaEnumLabels.kt",
            "/core/model/src/org/meshtastic/core/model/ProfileEnumValues.kt",
        )

    // The rule enforcer itself names the forbidden symbol in its strings, so it is excluded from its own scan.
    private fun scannedFiles() = repoFiles().filterNot { "/core/konsist/" in it.scanPath }

    @Test
    fun `the scan actually reaches the display sources`() {
        val paths = scannedFiles().map { it.scanPath }

        assertTrue(paths.isNotEmpty(), emptyScanMessage("project-wide units scan"))
        assertTrue(
            paths.any { it.endsWith("NodeItem.kt") },
            "expected core/ui sources in scope; got ${paths.size} files, e.g. ${paths.take(3)}",
        )
    }

    @Test
    fun `every device-config exception still enumerates display units`() {
        val files = scannedFiles()
        deviceConfigAllowlist.forEach { path ->
            assertTrue(
                files.any { it.scanPath == path && "DisplayConfig.DisplayUnits" in it.text },
                "Remove the stale display units exception for $path",
            )
        }
    }

    @Test
    fun `DisplayConfig DisplayUnits never reaches display code`() {
        val offenders =
            scannedFiles()
                .filterNot { it.scanPath in deviceConfigAllowlist }
                .filter { "DisplayConfig.DisplayUnits" in it.text }
                .map { it.scanPath }

        assertTrue(
            offenders.isEmpty(),
            "UI units come from the OS locale (MeasurementSystem), never the radio's DisplayConfig.DisplayUnits. " +
                "Offending files:\n" +
                offenders.joinToString("\n"),
        )
    }

    /**
     * Direct reads of the OS resolution bypass the user's in-app units choice: such a call site follows the locale but
     * ignores the setting, splitting the app between two unit sources. Everything outside `core/common` (where the
     * provider itself lives) takes units from `LocaleUnitsProvider`.
     */
    @Test
    fun `OS unit resolution is only read inside the provider`() {
        val offenders =
            repoFiles()
                .filterNot { it.isTestSource }
                .filterNot { "/core/common/" in it.scanPath }
                .filter {
                    "getSystemMeasurementSystem(" in it.text ||
                        "getSystemTemperatureUnit(" in it.text ||
                        "DistanceUnit.getFromLocale(" in it.text
                }
                .map { it.scanPath }

        assertTrue(
            offenders.isEmpty(),
            "Units come from LocaleUnitsProvider (which folds in the in-app override), never from the OS " +
                "resolution directly. Offending files:\n" +
                offenders.joinToString("\n"),
        )
    }
}
