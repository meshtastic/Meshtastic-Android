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
package org.meshtastic.core.model.util

import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config.LoRaConfig
import org.meshtastic.proto.Config.LoRaConfig.ModemPreset
import org.meshtastic.proto.Config.LoRaConfig.RegionCode
import org.meshtastic.proto.ModuleSettings
import org.meshtastic.proto.SharedContact
import org.meshtastic.proto.User
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChannelSetUrlTest {

    @Test
    fun `host and path variants parse to the encoded channel set`() {
        val variants =
            listOf(
                "https://www.meshtastic.org/e/#$ENCODED",
                "HTTPS://MESHTASTIC.ORG/E/#$ENCODED",
                "HTTPS://mEsHtAsTiC.OrG/e/#$ENCODED",
                "https://meshtastic.org/e#$ENCODED",
                "https://meshtastic.org/channel/e/#$ENCODED",
            )
        for (url in variants) {
            val parsed = CommonUri.parse(url).toChannelSet()
            assertEquals(SET.settings, parsed.settings, url)
            assertEquals(SET.lora_config, parsed.lora_config, url)
        }
    }

    @Test
    fun `add in the fragment or the query parses with the lora config cleared`() {
        val addLinks =
            listOf(
                "https://meshtastic.org/e/#$ENCODED?add=true",
                "https://meshtastic.org/e/#$ENCODED?source=ios&add=true",
                "https://meshtastic.org/e/?add=true#$ENCODED",
            )
        for (url in addLinks) {
            val parsed = CommonUri.parse(url).toChannelSet()
            assertEquals(SET.settings, parsed.settings, url)
            assertNull(parsed.lora_config, url)
        }
    }

    @Test
    fun `a contact parses on the www host and a long path`() {
        val contact =
            SharedContact.Builder()
                .also { wb ->
                    wb.user = User.Builder().also { ub -> ub.long_name = "Suzume" }.build()
                    wb.node_num = 12345
                }
                .build()
        val url = contact.getSharedContactUrl().toString()
        val variants = listOf(url.replace("meshtastic.org", "www.meshtastic.org"), url.replace("/v/", "/contact/v/"))
        for (variant in variants) {
            val parsed = CommonUri.parse(variant).toSharedContact()
            assertEquals(contact.node_num, parsed.node_num, variant)
            assertEquals(contact.user, parsed.user, variant)
        }
    }

    // The Android android.net.Uri bridge (UriBridge.kt) only delegates here and cannot run on the android.jar stubs.
    @Test
    fun `a python generated url decodes to LongFast and re-encodes byte identical`() {
        val url = "https://meshtastic.org/e/#CgMSAQESBggBQANIAQ"

        val set = CommonUri.parse(url).toChannelSet()

        assertEquals("LongFast", set.primaryChannel!!.name)
        assertEquals(url, set.getChannelUrl(false).toString())
    }

    @Test
    fun `a rejected channel link surfaces as the app's malformed url exception`() {
        val bad = listOf("https://example.com/e/#$PAYLOAD", "https://meshtastic.org/e/", "$HOST/e/#!!!!")
        for (url in bad) {
            assertFailsWith<MalformedMeshtasticUrlException>(url) { CommonUri.parse(url).toChannelSet() }
        }
    }

    @Test
    fun `a rejected contact link surfaces as the app's malformed url exception`() {
        val bad = listOf("https://example.com/v/#$PAYLOAD", "https://meshtastic.org/v/", "$HOST/v/#!!!!")
        for (url in bad) {
            assertFailsWith<MalformedMeshtasticUrlException>(url) { CommonUri.parse(url).toSharedContact() }
        }
    }

    @Test
    fun `an empty channel payload before the add flag is rejected rather than imported as an empty set`() {
        assertFailsWith<MalformedMeshtasticUrlException> {
            CommonUri.parse("https://meshtastic.org/e/#?add=true").toChannelSet()
        }
    }

    @Test
    fun `all supported channel counts preserve settings for replace and add`() {
        for (channelCount in 1..8) {
            val original = channelSet(channelCount)
            val replaceUrl = original.getChannelUrl()
            val addUrl = original.getChannelUrl(shouldAdd = true)
            val replace = replaceUrl.toChannelSet()
            val add = addUrl.toChannelSet()
            assertTrue(replaceUrl.toString().startsWith(CHANNEL_URL_PREFIX), "$channelCount-channel replace prefix")
            val replacePayload = replaceUrl.encodedChannelSet()
            val addPayload = addUrl.encodedChannelSet()

            assertEquals(original.settings, replacePayload.settings, "$channelCount-channel replace payload settings")
            assertEquals(
                original.lora_config,
                replacePayload.lora_config,
                "$channelCount-channel replace payload LoRa config",
            )
            assertEquals(original.settings, replace.settings, "$channelCount-channel replace settings")
            assertEquals(original.lora_config, replace.lora_config, "$channelCount-channel replace LoRa config")
            assertEquals(original.settings, addPayload.settings, "$channelCount-channel add payload settings")
            assertNull(addPayload.lora_config, "$channelCount-channel add payload must omit LoRa config")
            assertEquals(original.settings, add.settings, "$channelCount-channel add settings")
            assertNull(add.lora_config, "$channelCount-channel add must not retune")
        }
    }

    private fun CommonUri.encodedChannelSet(): ChannelSet {
        val base64 = requireNotNull(fragment).substringBefore('?').replace('-', '+').replace('_', '/')
        val bytes = requireNotNull(base64.decodeBase64())
        return ChannelSet.ADAPTER.decode(bytes)
    }

    private fun channelSet(channelCount: Int): ChannelSet = ChannelSet.Builder()
        .also { wb ->
            wb.settings =
                (0 until channelCount).map { index ->
                    ChannelSettings.Builder()
                        .also { wb ->
                            wb.name = "Conference-$index"
                            wb.psk = byteArrayOf(index.toByte(), (index + 16).toByte()).toByteString()
                            wb.module_settings =
                                ModuleSettings.Builder().also { wb -> wb.position_precision = index }.build()
                        }
                        .build()
                }
            wb.lora_config =
                LoRaConfig.Builder()
                    .also { wb ->
                        wb.use_preset = true
                        wb.modem_preset = ModemPreset.LONG_FAST
                        wb.region = RegionCode.US
                        wb.hop_limit = 5
                        wb.channel_num = 13
                        wb.tx_enabled = true
                    }
                    .build()
        }
        .build()

    private companion object {
        val SET: ChannelSet =
            ChannelSet.Builder()
                .also { wb ->
                    wb.settings = listOf(ChannelSettings.Builder().also { cb -> cb.name = "Conference" }.build())
                    wb.lora_config =
                        LoRaConfig.Builder()
                            .also { lb ->
                                lb.use_preset = true
                                lb.modem_preset = ModemPreset.LONG_FAST
                                lb.region = RegionCode.US
                            }
                            .build()
                }
                .build()
        val ENCODED: String = ChannelSet.ADAPTER.encode(SET).toByteString().base64Url().trimEnd('=')

        /** The default LongFast channel with use_preset, hop limit 3 and TX on, as the Python CLI encodes it. */
        const val PAYLOAD = "CgMSAQESBggBQANIAQ"
        const val HOST = "https://meshtastic.org"
        const val REPLACE_CHANNEL_URL = "https://meshtastic.org/e/#$PAYLOAD"
    }
}
