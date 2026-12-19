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

import org.meshtastic.app.manifest.ManifestIntentFilter
import org.meshtastic.app.manifest.MergedManifest
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The glasses status readout must stay off the phone: without its display category any app could start it on the phone
 * screen, and a launcher category would put a second icon in the app drawer.
 */
class GlassesStatusManifestTest {

    private val manifest = MergedManifest.load()

    private val activity =
        checkNotNull(manifest.activity(GLASSES_STATUS_ACTIVITY)) {
            "$GLASSES_STATUS_ACTIVITY is not in the merged manifest"
        }

    @Test
    fun `the glasses status activity only starts on a projected display`() {
        assertEquals("android.hardware.display.category.XR_PROJECTED", activity.requiredDisplayCategory)
    }

    @Test
    fun `the glasses status activity is listed for the glasses launcher and nothing else`() {
        val glassesLauncher =
            ManifestIntentFilter(
                actions = setOf("android.intent.action.MAIN"),
                categories = setOf("android.intent.category.XR_PROJECTED_LAUNCHER"),
                hasData = false,
            )

        assertEquals(listOf(glassesLauncher), activity.intentFilters)
    }

    @Test
    fun `the glasses status activity is disabled below API 34 where its display category is ignored`() {
        assertEquals("@bool/glasses_status_enabled", activity.enabledAttribute)
        assertEquals("false", glassesStatusEnabled("values"))
    }

    @Test
    fun `the glasses status activity is enabled from API 34`() {
        assertEquals("@bool/glasses_status_enabled", activity.enabledAttribute)
        assertEquals("true", glassesStatusEnabled("values-v34"))
    }

    @Test
    fun `text to speech engines are visible to the app`() {
        assertTrue(
            "android.intent.action.TTS_SERVICE" in manifest.queriedIntentActions,
            "TextToSpeech finds no engine from API 30 without this <queries> entry",
        )
    }

    private fun glassesStatusEnabled(valuesDir: String): String? {
        val file =
            listOf("res/$valuesDir/bools.xml", "../../androidApp/src/main/res/$valuesDir/bools.xml")
                .map(::File)
                .firstOrNull(File::exists)
                ?: fail("Could not locate $valuesDir/bools.xml from working directory ${File(".").absolutePath}")
        val bools = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("bool")
        return (0 until bools.length)
            .map { bools.item(it) }
            .firstOrNull { it.attributes.getNamedItem("name")?.nodeValue == "glasses_status_enabled" }
            ?.textContent
            ?.trim()
    }

    private companion object {
        const val GLASSES_STATUS_ACTIVITY = "org.meshtastic.app.GlassesStatusActivity"
    }
}
