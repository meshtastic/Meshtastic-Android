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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/** The WinRT calls themselves only run on Windows; this covers what reaches them and what happens when they fail. */
class WindowsToastNotificationSenderTest {

    private class FakeBridge(var prepare: () -> Boolean = { true }, var show: () -> Boolean = { true }) :
        WindowsToastBridge {
        val shown = CopyOnWriteArrayList<Toast>()
        var preparations = 0
        var click: (launch: String) -> Unit = {}

        override fun prepare(appId: String, onClick: (launch: String) -> Unit): Boolean {
            preparations++
            click = onClick
            return prepare.invoke()
        }

        override fun show(toast: Toast, isStillWanted: () -> Boolean): Boolean {
            shown.add(toast)
            return show.invoke()
        }
    }

    private val bridge = FakeBridge()
    private val sender = WindowsToastNotificationSender(bridge)

    private fun xml(notification: Notification) = assertNotNull(toastXml(notification))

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

        val xml = xml(Notification(title, message))

        assertEquals(listOf(title, message), texts(xml))
        assertEquals("", elements(xml, "toast").single().getAttribute("launch"))
        assertFalse('\'' in xml, "an unescaped single quote: $xml")
    }

    @Test
    fun `a toast carries its destination as the launch attribute`() {
        val deepLink = "messages/0!a1b2c3d4?x=1&y=%20"

        val xml = xml(Notification("Title", "Message", deepLink = deepLink))

        assertEquals(deepLink, elements(xml, "toast").single().getAttribute("launch"))
        assertEquals(listOf("Title", "Message"), texts(xml))
        assertFalse(elements(xml(Notification("Title", "Message")), "toast").single().hasAttribute("launch"))
    }

    @Test
    fun `a destination holding a node's unusual ID is left off the toast`() {
        val links = listOf("messages/0!a1 meshtastic://meshtastic/connections", "messages/0\"x", "messages/0<x>", "")

        val toasts = links.map { elements(xml(Notification("Title", "Message", deepLink = it)), "toast").single() }

        assertEquals(List(links.size) { false }, toasts.map { it.hasAttribute("launch") })
    }

    @Test
    fun `a clicked toast reports its destination, and none when it has none`() {
        val clicks = CopyOnWriteArrayList<String?>()
        val clickable = WindowsToastNotificationSender(bridge, onClick = { clicks.add(it) })
        assertTrue(clickable.send(Notification("Title", "Message", deepLink = "messages/0^all")))

        bridge.click("messages/0^all")
        bridge.click("")

        assertEquals(listOf("messages/0^all", null), clicks)
    }

    @Test
    fun `characters XML cannot hold are dropped`() {
        val xml = xml(Notification("a\u0000b\u0007c\u001Bd", "e\uFFFEf\uFFFFg\uD800h 📡"))

        assertEquals(listOf("abcd", "efgh 📡"), texts(xml))
    }

    @Test
    fun `long text is cut so the toast stays within what Windows accepts`() {
        val xml = xml(Notification(title = "'".repeat(10_000), message = "\"".repeat(10_000)))

        assertTrue(xml.encodeToByteArray().size <= 5 * 1024, "toast XML is ${xml.encodeToByteArray().size} bytes")
        assertEquals(listOf(100, 500), texts(xml).map { it.length })
    }

    @Test
    fun `a cut never splits a character`() {
        val xml = xml(Notification(title = "📡".repeat(200), message = "hi"))

        assertEquals("📡".repeat(100), texts(xml).first())
    }

    @Test
    fun `only a silent notification silences the toast`() {
        val silent = elements(xml(Notification("a", "b", isSilent = true)), "audio")
        val loud = elements(xml(Notification("a", "b")), "audio")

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
    fun `a notification with nothing to show goes to the tray`() {
        assertFalse(sender.send(Notification(title = "\u0000", message = "")))
        assertEquals(0, bridge.shown.size)
    }

    @Test
    fun `a repeat that may only alert once updates without popping up or sounding`() {
        val advisory = Notification("a", "b", category = Notification.Category.Client, id = 7, onlyAlertOnce = true)
        bridge.show = { false }
        sender.send(advisory)
        bridge.show = { true }
        sender.send(advisory)
        sender.send(advisory)
        sender.send(advisory.copy(onlyAlertOnce = false))

        assertEquals(listOf(false, false, true, false), bridge.shown.map { it.suppressPopup })
        assertEquals(listOf(0, 0, 1, 0), bridge.shown.map { elements(it.xml, "audio").size })
    }

    @Test
    fun `a call that times out turns toasts off and its late toast is not shown`() {
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        var wantedLate = true
        val slow =
            object : WindowsToastBridge {
                var calls = 0

                override fun prepare(appId: String, onClick: (launch: String) -> Unit) = true

                override fun show(toast: Toast, isStillWanted: () -> Boolean): Boolean {
                    calls++
                    release.await()
                    wantedLate = isStillWanted()
                    finished.countDown()
                    return true
                }
            }
        val impatient = WindowsToastNotificationSender(slow, callTimeout = 200.milliseconds)

        assertFalse(impatient.send(Notification("a", "b")))
        release.countDown()
        assertTrue(finished.await(5, TimeUnit.SECONDS))
        assertFalse(wantedLate)
        assertFalse(impatient.send(Notification("c", "d")))
        assertEquals(1, slow.calls)
    }

    @Test
    fun `an interrupted send stays interrupted`() {
        val release = CountDownLatch(1)
        assertTrue(sender.send(Notification("a", "b")))
        bridge.show = {
            release.await()
            true
        }

        Thread.currentThread().interrupt()
        val isShown = sender.send(Notification("c", "d"))
        val wasInterrupted = Thread.interrupted()
        release.countDown()

        assertFalse(isShown)
        assertTrue(wasInterrupted)
    }

    @Test
    fun `one release that throws does not stop the others`() {
        val released = mutableListOf<Int>()
        val releases = Releases()
        releases.add { released.add(1) }
        releases.add { error("boom") }
        releases.add { released.add(3) }

        releases.close()

        assertEquals(listOf(3, 1), released)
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
