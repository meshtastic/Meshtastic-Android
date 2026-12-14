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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MergedManifestTest {

    private val manifest =
        MergedManifest.parse(
            """
                    <manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.example">
                      <uses-permission android:name="android.permission.INTERNET"/>
                      <uses-permission-sdk-23 android:name="android.permission.CAMERA"/>
                      <uses-feature android:glEsVersion="0x00030000" android:required="false"/>
                      <uses-feature android:name="android.hardware.bluetooth"/>
                      <application>
                        <meta-data android:name="key.a" android:value="v"/>
                        <activity android:name=".Main" android:exported="true"/>
                        <activity android:name="Bare"/>
                        <activity android:name="com.lib.Filtered"><intent-filter><action android:name="a.VIEW"/></intent-filter></activity>
                        <activity-alias android:name=".Alias" android:targetActivity=".Main" android:exported="true"/>
                        <service android:name="com.lib.Svc" android:exported="false" android:enabled="false"/>
                        <provider android:name=".Prov"><intent-filter><action android:name="a.P"/></intent-filter></provider>
                        <receiver android:name=".Rcv"/>
            <service android:name=".Res" android:enabled="@bool/flag"/>
                      </application>
                    </manifest>
            """
                .trimIndent(),
        )

    @Test
    fun `a leading dot or bare class name is qualified with the manifest package`() {
        assertNotNull(manifest.activity("com.example.Main"))
        assertNotNull(manifest.activity("com.example.Bare"))
        assertNotNull(manifest.activity("com.lib.Filtered"))
    }

    @Test
    fun `every uses-permission variant is collected`() {
        assertEquals(setOf("android.permission.INTERNET", "android.permission.CAMERA"), manifest.permissions)
    }

    @Test
    fun `uses-feature carries the GL ES version and defaults to required`() {
        val gles = manifest.features.single { it.glEsVersion != null }
        assertEquals(0x00030000, gles.glEsVersion)
        assertFalse(gles.required)
        assertTrue(manifest.features.single { it.name == "android.hardware.bluetooth" }.required)
    }

    @Test
    fun `exported follows the attribute, else whether an intent filter exists, and providers default to false`() {
        assertTrue(manifest.activity("com.example.Main")!!.exported)
        assertFalse(manifest.activity("com.example.Bare")!!.exported)
        assertTrue(manifest.activity("com.lib.Filtered")!!.exported)
        assertFalse(manifest.components.single { it.name == "com.example.Prov" }.exported)
        assertFalse(manifest.components.single { it.name == "com.example.Rcv" }.exported)
    }

    @Test
    fun `an activity alias reports its target class and is listed with the exported classes`() {
        assertEquals("com.example.Main", manifest.activity("com.example.Alias")!!.targetActivity)
        assertEquals(
            listOf("com.example.Main", "com.lib.Filtered", "com.example.Main"),
            manifest.exportedActivityClasses(),
        )
    }

    @Test
    fun `a resource-referenced enabled flag falls back to enabled`() {
        assertTrue(manifest.service("com.example.Res")!!.enabled)
        assertFalse(manifest.service("com.lib.Svc")!!.enabled)
    }

    @Test
    fun `application meta-data is read and absent keys are absent`() {
        assertEquals("v", manifest.applicationMetaData["key.a"])
        assertNull(manifest.applicationMetaData["key.b"])
    }

    @Test
    fun `an element of another kind is not found under the wrong kind`() {
        assertNull(manifest.service("com.example.Main"))
        assertNull(manifest.activity("com.lib.Svc"))
    }
}
