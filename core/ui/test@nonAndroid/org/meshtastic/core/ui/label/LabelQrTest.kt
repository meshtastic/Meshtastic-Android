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
package org.meshtastic.core.ui.label

import okio.ByteString.Companion.toByteString
import org.meshtastic.core.ble.niimbot.NiimbotModel
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.model.util.getChannelUrl
import org.meshtastic.core.model.util.toSharedContact
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.SharedContact
import org.meshtastic.proto.User
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The sizing rule is labeltastic's `qr_image` ((modules + 2) x dots must fit the 96-dot head, never under 2 dots) and
 * design#185 item 4. Module counts per payload length are the QR standard's version table at error correction L:
 * version 7 (45 modules) holds 154 bytes, version 8 (49 modules) is the first that no longer fits.
 */
class LabelQrTest {
    private val key = ByteArray(32) { it.toByte() }.toByteString()

    private fun contact(longName: String) = SharedContact.Builder()
        .also {
            it.node_num = 0xDEADBEEF.toInt()
            it.user =
                User.Builder()
                    .also { user ->
                        user.id = "!deadbeef"
                        user.long_name = longName
                        user.short_name = "WPG"
                        user.public_key = key
                    }
                    .build()
        }
        .build()

    private fun nameTag(longName: String) =
        LabelSpec.NameTag(NameTagContent("WPG", longName, "!deadbeef"), contact(longName), "HELLO MY NODE IS")

    private fun longNameIn(payload: String) = CommonUri.parse(payload).toSharedContact().user?.long_name

    @Test
    fun `a code prints at the largest whole number of dots that fits and never under 2`() {
        assertEquals(listOf(4, 3, 2, 2, null, null), listOf(21, 29, 45, 46, 47, 49).map { dotsPerModule(it) })
    }

    @Test
    fun `a contact whose code fits keeps its whole long name in the QR`() {
        val fitted = assertNotNull(fitQr(contactQrPayloads(contact("Wandering Packet Goblin")), LabelQrEncoder))

        assertEquals("Wandering Packet Goblin", longNameIn(fitted.payload))
        assertEquals(45 to 2, fitted.modules.size to fitted.dotsPerModule)
    }

    @Test
    fun `a long name is cut in the QR payload until the code fits and still printed whole`() {
        // 38 bytes of name make the link 158 bytes, 4 over what a version 7 code holds; 32 bytes of it fit.
        val name = "Wandering Packet Goblin Extraordinaire"
        val fitted = assertNotNull(fitQr(contactQrPayloads(contact(name)), LabelQrEncoder))

        assertEquals("Wandering Packet Goblin Extraord", longNameIn(fitted.payload))
        assertEquals(2, fitted.dotsPerModule)

        val layout = assertNotNull(nameTag(name).layout(labelLengthDots(40), FixedWidthMeasurer))
        val printed = layout.ops.filterIsInstance<LabelOp.Text>().joinToString(" ") { it.text }
        assertTrue("Wandering Packet Goblin Extraordinaire" in printed, "label prints '$printed'")
    }

    @Test
    fun `a long name is cut by UTF-8 bytes on a character boundary`() {
        assertEquals("🐛", "🐛🐛🐛".utf8Prefix(6))
        assertEquals("añ", "añá".utf8Prefix(4))
    }

    @Test
    fun `a channel set too dense for 2 dots per module is refused and a small one is laid out`() {
        fun channels(count: Int) = ChannelSet.Builder()
            .also {
                it.settings =
                    List(count) { index ->
                        ChannelSettings.Builder()
                            .also { settings ->
                                settings.name = "Channel$index"
                                settings.psk = key
                            }
                            .build()
                    }
            }
            .build()
        fun spec(count: Int) = LabelSpec.Channels(
            ChannelLabelContent("Channel0", "US", "Replaces channels"),
            channels(count).getChannelUrl().toString(),
            "JOIN MY MESH",
        )

        assertNull(spec(8).layout(labelLengthDots(40), FixedWidthMeasurer))
        val one = assertNotNull(spec(1).layout(labelLengthDots(40), FixedWidthMeasurer))
        assertTrue(one.ops.filterIsInstance<LabelOp.Qr>().single().dotsPerModule >= 2)
    }

    // design#185 items 8 and 9: the connect label is the name tag around the connect link, and can drop the PIN.
    @Test
    fun `a connect label encodes its link and is the name tag's layout under its own band`() {
        val content = NameTagContent("WPG", "Wandering Packet Goblin", "!deadbeef")
        val link = "meshtastic://meshtastic/connections?address=xAA:BB:CC:DD:EE:FF&pin=123456"
        val connect =
            LabelSpec.Connect(content, link, link.substringBefore("&pin"), "SCAN TO CONNECT", "Bluetooth", "PIN")
        val encoded = mutableListOf<String>()
        // A 45-module code, so the positions are the ones labeltastic's render_connect_compact gives the same node on
        // 40 mm (see LabelLayoutTest).
        val recording = QrEncoder { text ->
            encoded += text
            QrModules(45, BooleanArray(45 * 45))
        }

        val layout = assertNotNull(connect.layout(labelLengthDots(40), FixedWidthMeasurer, recording))

        assertEquals(listOf(link), encoded)
        assertEquals(
            listOf(
                LabelOp.Band(x = 103, y = 2, width = 210, height = 22, text = "SCAN TO CONNECT", size = 21),
                LabelOp.Mark(right = 313, bottom = 94, height = 18),
                LabelOp.Text("WPG", x = 103, yCenter = 39, size = 32),
                LabelOp.Text("Wandering Packet Goblin", x = 103, yCenter = 64, size = 15),
                LabelOp.Text("Bluetooth · PIN", x = 103, yCenter = 85, size = 16),
            ),
            layout.ops.filterNot { it is LabelOp.Qr },
        )
    }

    // labeltastic's `render_card` gives the code the 188 dots under the band: (45 + 2) modules x 4 dots fit, x 5 don't.
    @Test
    fun `a keyed contact prints on the B1 as the one-size card with 4 dots per module`() {
        val layout = assertNotNull(nameTag("Wandering Packet Goblin").layout(NiimbotModel.B1, 40, FixedWidthMeasurer))

        val qr = layout.ops.filterIsInstance<LabelOp.Qr>().single()
        assertEquals(listOf(384, 236, 45, 4), listOf(layout.width, layout.height, qr.modules.size, qr.dotsPerModule))
    }

    // labeltastic asks 3 dots per module of a card's contact and connect codes (`min_module_px=3`) and 2 of a channel
    // code. 300 bytes need version 11, 61 modules: (61 + 2) x 3 is one dot more than the 188 there are.
    @Test
    fun `a link too dense for 3 dots per module is refused on a connect card and printed at 2 on a channel card`() {
        val link = "meshtastic://meshtastic/connections?address=t" + "a".repeat(255)
        val content = NameTagContent("WPG", "Wandering Packet Goblin", "!deadbeef")
        val connect = LabelSpec.Connect(content, link, null, "SCAN TO CONNECT", "Network", "PIN")
        val channels = LabelSpec.Channels(ChannelLabelContent("Hiking", "US", "Adds 1 channel"), link, "JOIN MY MESH")

        assertEquals(300, link.length)
        assertNull(connect.cardLayout(FixedWidthMeasurer))
        val qr = assertNotNull(channels.cardLayout(FixedWidthMeasurer)).ops.filterIsInstance<LabelOp.Qr>().single()
        assertEquals(61 to 2, qr.modules.size to qr.dotsPerModule)
    }

    // labeltastic's `render_badge` asks 4 dots per module of the same 188 dots (`min_module_px=4`), which the 49
    // modules of this name's 158-byte link miss: (49 + 2) x 4 is 204. The cut to 32 bytes is back in 45 modules.
    @Test
    fun `a long name is cut in the QR for a badge to keep 4 dots per module where a card prints it whole at 3`() {
        val tag = nameTag("Wandering Packet Goblin Extraordinaire")

        val badge = assertNotNull(tag.cardLayout(FixedWidthMeasurer, 70))
        val card = assertNotNull(tag.cardLayout(FixedWidthMeasurer, 30))

        assertEquals(
            listOf(556 to 384, 45 to 4, 384 to 236, 49 to 3),
            listOf(badge, card).flatMap { layout ->
                val qr = layout.ops.filterIsInstance<LabelOp.Qr>().single()
                listOf(layout.width to layout.height, qr.modules.size to qr.dotsPerModule)
            },
        )
    }

    // `qr_image` never refuses a contact: past its last cut it prints what fits, and 188 dots hold (49 + 2) x 3.
    // `render_connect_badge` asks 3 of a connect code.
    @Test
    fun `a code of 49 modules prints at 3 dots per module on a name badge and on a connect badge`() {
        val dense = QrEncoder { QrModules(49, BooleanArray(49 * 49)) }
        val content = NameTagContent("WPG", "Wandering Packet Goblin", "!deadbeef")
        val connect = LabelSpec.Connect(content, "meshtastic://x", null, "SCAN TO CONNECT", "Bluetooth", "PIN")

        val printed =
            listOf(nameTag("Wandering Packet Goblin"), connect).map { spec ->
                spec.cardLayout(FixedWidthMeasurer, 70, dense)?.ops?.filterIsInstance<LabelOp.Qr>()?.single()
            }

        assertEquals(listOf(49 to 3, 49 to 3), printed.map { qr -> qr?.let { it.modules.size to it.dotsPerModule } })
    }

    // The badge's floors past the contact's: `render_connect_badge` refuses under 3 dots per module and
    // `render_channel_badge` under 2. 300 bytes need 61 modules, and (61 + 2) x 3 is one dot more than the 188.
    @Test
    fun `a link too dense for 3 dots per module is refused on a connect badge and printed at 2 on a channel badge`() {
        val link = "meshtastic://meshtastic/connections?address=t" + "a".repeat(255)
        val content = NameTagContent("WPG", "Wandering Packet Goblin", "!deadbeef")
        val connect = LabelSpec.Connect(content, link, null, "SCAN TO CONNECT", "Network", "PIN")
        val channels = LabelSpec.Channels(ChannelLabelContent("Hiking", "US", "Adds 1 channel"), link, "JOIN MY MESH")

        assertNull(connect.cardLayout(FixedWidthMeasurer, 70))
        val layout = assertNotNull(channels.cardLayout(FixedWidthMeasurer, 70))
        val qr = layout.ops.filterIsInstance<LabelOp.Qr>().single()
        assertEquals(listOf(556, 384, 61, 2), listOf(layout.width, layout.height, qr.modules.size, qr.dotsPerModule))
    }

    @Test
    fun `a connect label printed without the PIN encodes the link that has none`() {
        val content = NameTagContent("WPG", "Wandering Packet Goblin", "!deadbeef")
        val plain = "meshtastic://meshtastic/connections?address=xAA:BB:CC:DD:EE:FF"
        val connect = LabelSpec.Connect(content, "$plain&pin=123456", plain, "SCAN TO CONNECT", "Bluetooth", "PIN")

        assertEquals(connect, connect.withPin(include = true))
        assertEquals(
            LabelSpec.Connect(content, plain, null, "SCAN TO CONNECT", "Bluetooth", "PIN"),
            connect.withPin(include = false),
        )
    }
}
