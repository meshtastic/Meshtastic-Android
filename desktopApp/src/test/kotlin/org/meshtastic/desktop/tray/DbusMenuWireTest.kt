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
package org.meshtastic.desktop.tray

import org.freedesktop.dbus.bin.EmbeddedDBusDaemon
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.connections.transports.TransportBuilder
import org.freedesktop.dbus.interfaces.Introspectable
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

private const val MENU_PATH = "/MenuBar"

/** Calls the menu across a bus, because a type dbus-java cannot marshal still works when called directly. */
class DbusMenuWireTest {

    private val address = TransportBuilder.createDynamicSession("UNIX", false)
    private val daemon = EmbeddedDBusDaemon("$address,listen=true")
    private lateinit var app: DBusConnection
    private lateinit var host: DBusConnection

    private val clicked = mutableListOf<String>()

    @BeforeTest
    fun connect() {
        daemon.startInBackgroundAndWait()
        app = DBusConnectionBuilder.forAddress(address).withShared(false).build()
        host = DBusConnectionBuilder.forAddress(address).withShared(false).build()
        val menu = listOf(TrayMenuItem("Show") { clicked += "Show" }, TrayMenuItem("Quit") { clicked += "Quit" })
        app.exportObject(MENU_PATH, DbusMenuExport(MENU_PATH, { menu }, { it.onClick() }))
    }

    @AfterTest
    fun disconnect() {
        host.close()
        app.close()
        daemon.close()
    }

    private fun remoteMenu() = host.getRemoteObject(app.uniqueName, MENU_PATH, DbusMenu::class.java)

    @Test
    fun `a grouped click activates its row and reports the ids the menu does not have`() {
        val unknown = ROOT_ID + 99
        val events = listOf(ROOT_ID + 2, unknown).map { DbusMenuEvent(it, "clicked", Variant(0), UInt32(0L)) }

        val idErrors = remoteMenu().EventGroup(events)

        assertEquals(listOf("Quit"), clicked)
        assertEquals(listOf(unknown), idErrors)
    }

    @Test
    fun `a grouped AboutToShow asks for an update of the root and reports unknown ids`() {
        val unknown = ROOT_ID + 99

        val result = remoteMenu().AboutToShowGroup(listOf(ROOT_ID, unknown))

        assertEquals(listOf(ROOT_ID), result.updatesNeeded)
        assertEquals(listOf(unknown), result.idErrors)
    }

    @Test
    fun `EventGroup has the signature dbusmenu defines`() {
        val xml = host.getRemoteObject(app.uniqueName, MENU_PATH, Introspectable::class.java).Introspect()

        assertEquals(listOf("in a(isvu)", "out ai"), argumentsOf("EventGroup", xml))
    }

    private fun argumentsOf(method: String, xml: String): List<String> {
        val body = xml.substringAfter("<method name=\"$method\"").substringBefore("</method>")
        return Regex("<arg [^>]*>")
            .findAll(body)
            .map { arg ->
                val direction = Regex("direction=\"(\\w+)\"").find(arg.value)?.groupValues?.get(1)
                val type = Regex("type=\"([^\"]+)\"").find(arg.value)?.groupValues?.get(1)
                "$direction $type"
            }
            .toList()
    }
}
