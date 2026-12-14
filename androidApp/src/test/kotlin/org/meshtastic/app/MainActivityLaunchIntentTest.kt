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

import android.content.Intent
import android.hardware.usb.UsbManager
import android.nfc.NfcAdapter
import kotlin.test.Test
import kotlin.test.assertEquals

class MainActivityLaunchIntentTest {

    private val fileUri = "content://org.meshtastic.test.launchintent/first.geojson"

    @Test
    fun `recreating the activity does not handle its launch intent again`() {
        val spec = LaunchIntentSpec(Intent.ACTION_VIEW, data = fileUri)

        assertEquals(LaunchAction.ImportMapFile(fileUri), routeLaunchIntent(spec, recreated = false))
        assertEquals(LaunchAction.None, routeLaunchIntent(spec, recreated = true))
    }

    @Test
    fun `a viewed file is imported and a viewed deep link is opened`() {
        val deepLink = "meshtastic://meshtastic/map"

        assertEquals(
            LaunchAction.ImportMapFile(fileUri),
            routeLaunchIntent(LaunchIntentSpec(Intent.ACTION_VIEW, fileUri)),
        )
        assertEquals(
            LaunchAction.ImportMapFile("file:///sdcard/a.kml"),
            routeLaunchIntent(LaunchIntentSpec(Intent.ACTION_VIEW, "file:///sdcard/a.kml")),
        )
        assertEquals(
            LaunchAction.OpenMeshtasticUri(deepLink),
            routeLaunchIntent(LaunchIntentSpec(Intent.ACTION_VIEW, deepLink)),
        )
        assertEquals(LaunchAction.None, routeLaunchIntent(LaunchIntentSpec(Intent.ACTION_VIEW)))
    }

    @Test
    fun `an nfc tag routes its first record unless the intent already carries data`() {
        val first = "https://meshtastic.org/e/#first"

        assertEquals(
            LaunchAction.OpenMeshtasticUri(first),
            routeLaunchIntent(LaunchIntentSpec(NfcAdapter.ACTION_NDEF_DISCOVERED, ndefFirstRecordUri = first)),
        )
        assertEquals(
            LaunchAction.OpenMeshtasticUri("meshtastic://meshtastic/data"),
            routeLaunchIntent(
                LaunchIntentSpec(
                    NfcAdapter.ACTION_NDEF_DISCOVERED,
                    data = "meshtastic://meshtastic/data",
                    ndefFirstRecordUri = first,
                ),
            ),
        )
        assertEquals(LaunchAction.None, routeLaunchIntent(LaunchIntentSpec(NfcAdapter.ACTION_NDEF_DISCOVERED)))
    }

    @Test
    fun `a shared stream wins over shared text`() {
        val spec = LaunchIntentSpec(Intent.ACTION_SEND, streamUri = fileUri, text = "hello")

        assertEquals(LaunchAction.ImportMapFile(fileUri), routeLaunchIntent(spec))
    }

    @Test
    fun `usb attach main and unknown actions are told apart`() {
        assertEquals(
            LaunchAction.UsbAttached,
            routeLaunchIntent(LaunchIntentSpec(UsbManager.ACTION_USB_DEVICE_ATTACHED)),
        )
        assertEquals(LaunchAction.None, routeLaunchIntent(LaunchIntentSpec(Intent.ACTION_MAIN)))
        assertEquals(LaunchAction.Unexpected("x.y"), routeLaunchIntent(LaunchIntentSpec("x.y")))
    }
}
