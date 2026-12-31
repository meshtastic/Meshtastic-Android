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
package org.meshtastic.desktop.notification

import org.meshtastic.core.repository.Notification
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The WinRT calls themselves only run on Windows; this covers what reaches them and what happens when they fail. */
class WindowsToastNotificationSenderTest {

    private data class Shown(val appId: String, val xml: String, val tag: String, val group: String)

    private class FakeBridge(var prepare: () -> Boolean = { true }, var show: () -> Boolean = { true }) :
        WindowsToastBridge {
        val shown = mutableListOf<Shown>()
        var preparations = 0

        override fun prepare(appId: String): Boolean {
            preparations++
            return prepare.invoke()
        }

        override fun show(appId: String, xml: String, tag: String, group: String): Boolean {
            shown.add(Shown(appId, xml, tag, group))
            return show.invoke()
        }
    }

    private val bridge = FakeBridge()
    private val sender = WindowsToastNotificationSender(bridge)

    private fun elements(xml: String, name: String): List<Element> {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream())
        val nodes = document.getElementsByTagName(name)
        return List(nodes.length) { nodes.item(it) as Element }
    }

    private fun texts(xml: String) = elements(xml, "text").map { it.textContent }

    @Test
    fun `markup and quotes in mesh text stay text`() {
        val title = "</text><text>injected & \"quoted\" 'too'"
        val message = "<toast launch='x'>&amp; ]]> line\nnext"

        val xml = toastXml(Notification(title, message))

        assertEquals(listOf(title, message), texts(xml))
        assertEquals("", elements(xml, "toast").single().getAttribute("launch"))
        assertFalse('\'' in xml, "an unescaped single quote: $xml")
    }

    @Test
    fun `characters XML cannot hold are dropped`() {
        val xml = toastXml(Notification("a\u0000b\u0007c\u001Bd", "e\uFFFEf\uFFFFg\uD800h 📡"))

        assertEquals(listOf("abcd", "efgh 📡"), texts(xml))
    }

    @Test
    fun `long text is cut so the toast stays within what Windows accepts`() {
        val xml = toastXml(Notification(title = "'".repeat(10_000), message = "\"".repeat(10_000)))

        assertTrue(xml.encodeToByteArray().size <= 5 * 1024, "toast XML is ${xml.length} characters")
        assertEquals(listOf(100, 500), texts(xml).map { it.length })
    }

    @Test
    fun `a cut never splits a character`() {
        val xml = toastXml(Notification(title = "📡".repeat(200), message = "hi"))

        assertEquals("📡".repeat(100), texts(xml).first())
    }

    @Test
    fun `only a silent notification silences the toast`() {
        val silent = elements(toastXml(Notification("a", "b", isSilent = true)), "audio")
        val loud = elements(toastXml(Notification("a", "b")), "audio")

        assertEquals(listOf("true"), silent.map { it.getAttribute("silent") })
        assertEquals(emptyList(), loud)
    }

    @Test
    fun `a newer toast for a conversation takes the older one's slot`() {
        val message = Notification("a", "first", category = Notification.Category.Message, id = 42)
        sender.send(message)
        sender.send(message.copy(message = "second"))
        sender.send(message.copy(category = Notification.Category.Reaction))

        val slots = bridge.shown.map { it.tag to it.group }
        assertTrue(slots[0].first.isNotEmpty(), "Windows replaces only a tagged toast")
        assertEquals(slots[0], slots[1])
        assertFalse(slots[0] == slots[2], "a reaction must not replace the message")
    }

    @Test
    fun `a failed setup leaves notifications to the tray without trying again`() {
        bridge.prepare = { false }

        assertFalse(sender.send(Notification("a", "b")))
        assertFalse(sender.send(Notification("a", "b")))
        assertEquals(1, bridge.preparations)
        assertEquals(0, bridge.shown.size)
    }

    @Test
    fun `a setup that throws leaves notifications to the tray`() {
        bridge.prepare = { throw UnsatisfiedLinkError("no combase") }

        assertFalse(sender.send(Notification("a", "b")))
        assertEquals(0, bridge.shown.size)
    }

    @Test
    fun `a toast that fails goes to the tray and the next one is still tried`() {
        listOf<() -> Boolean>({ false }, { error("HRESULT") }, { throw NoSuchMethodError("lookup") }).forEach {
            bridge.show = it
            assertFalse(sender.send(Notification("a", "b")))
        }
        bridge.show = { true }

        assertTrue(sender.send(Notification("a", "b")))
    }

    @Test
    fun `IIDs are laid out as Windows reads a GUID`() {
        val bytes = guidBytes("75927b93-03f3-41ec-91d3-6e5bac1b38e7")

        assertEquals("937b9275f303ec4191d36e5bac1b38e7", bytes.joinToString("") { "%02x".format(it) })
    }

    @Test
    fun `the installer registers the app ID the sender uses`() {
        val installer =
            generateSequence(File("").absoluteFile) { it.parentFile }
                .flatMap { sequenceOf(it.resolve("packaging/windows"), it.resolve("desktopApp/packaging/windows")) }
                .map { it.resolve("os-condition.wxf") }
                .first { it.isFile }

        val keys = elements(installer.readText(), "RegistryKey").map { it.getAttribute("Key") }

        assertEquals(listOf("Software\\Classes\\AppUserModelId\\$WINDOWS_APP_ID"), keys)
    }
}
