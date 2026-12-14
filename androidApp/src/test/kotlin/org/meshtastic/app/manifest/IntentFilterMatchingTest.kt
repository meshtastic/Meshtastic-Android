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
package org.meshtastic.app.manifest

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IntentFilterMatchingTest {

    private fun manifest(services: String) = MergedManifest.parse(
        """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.example">
              <application>$services</application>
            </manifest>
            """
            .trimIndent(),
    )

    private fun service(name: String, filter: String, extra: String = "") =
        """<service android:name="$name" $extra><intent-filter>$filter</intent-filter></service>"""

    private fun action(name: String) = """<action android:name="$name"/>"""

    private fun category(name: String) = """<category android:name="$name"/>"""

    @Test
    fun `an intent action must be one of the filter's actions`() {
        val m = manifest(service("S", action("a.ONE") + action("a.TWO")))

        assertEquals(listOf("com.example.S"), m.queryServices("a.TWO").map { it.name })
        assertTrue(m.queryServices("a.OTHER").isEmpty())
    }

    @Test
    fun `an intent without an action passes a filter that lists at least one action`() {
        val m = manifest(service("S", action("a.ONE")) + service("Empty", ""))

        assertEquals(listOf("com.example.S"), m.queryServices(null).map { it.name })
    }

    @Test
    fun `every category on the intent must be in the filter`() {
        val m = manifest(service("S", action("a.ONE") + category("c.A") + category("c.B")))

        assertEquals(1, m.queryServices("a.ONE", setOf("c.A", "c.B")).size)
        assertEquals(1, m.queryServices("a.ONE", setOf("c.A")).size)
        assertTrue(m.queryServices("a.ONE", setOf("c.A", "c.C")).isEmpty())
    }

    @Test
    fun `a filter with extra categories still matches an intent that names none`() {
        val m = manifest(service("S", action("a.ONE") + category("c.A")))

        assertEquals(1, m.queryServices("a.ONE").size)
    }

    @Test
    fun `an intent with no data fails a filter that declares data`() {
        val m = manifest(service("S", action("a.ONE") + """<data android:scheme="https"/>"""))

        assertTrue(m.queryServices("a.ONE").isEmpty())
    }

    @Test
    fun `only services are returned and a disabled service is skipped`() {
        val m =
            manifest(
                """<activity android:name="A"><intent-filter>${action("a.ONE")}</intent-filter></activity>""" +
                    service("Off", action("a.ONE"), extra = """android:enabled="false"""") +
                    service("On", action("a.ONE")),
            )

        assertEquals(listOf("com.example.On"), m.queryServices("a.ONE").map { it.name })
    }

    @Test
    fun `any one of several filters on a service is enough`() {
        val m =
            manifest(
                """<service android:name="S"><intent-filter>${action("a.ONE")}</intent-filter>""" +
                    """<intent-filter>${action("a.TWO")}</intent-filter></service>""",
            )

        assertEquals(1, m.queryServices("a.TWO").size)
    }
}
