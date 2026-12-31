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

import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemoryLayout
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.invoke.MethodHandle
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val CALL_TIMEOUT_SECONDS = 5L

/**
 * [WindowsToastBridge] over WinRT. Every call runs on one thread of its own, which [WinRt.start] puts in the
 * multithreaded apartment: no other code has chosen an apartment for it, and it needs no message loop.
 */
internal class WinRtToastBridge : WindowsToastBridge {
    private val thread by lazy {
        Executors.newSingleThreadExecutor { Thread(it, "windows-toast").apply { isDaemon = true } }
    }
    private val winRt by lazy { WinRt() }

    override fun prepare(appId: String): Boolean = onToastThread {
        winRt.isRegistered(appId) &&
            run {
                winRt.start(appId)
                true
            }
    }

    override fun show(appId: String, xml: String, tag: String, group: String): Boolean = onToastThread {
        winRt.show(appId, xml, tag, group)
        true
    }

    private fun onToastThread(block: () -> Boolean): Boolean =
        thread.submit(Callable(block)).get(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
}

// IIDs and vtable slots are those of the Windows SDK's windows.ui.notifications.h and windows.data.xml.dom.h.
private const val IID_TOAST_MANAGER_STATICS = "50ac103f-d235-4598-bbef-98fe4d1a3ad4"
private const val IID_TOAST_FACTORY = "04124b20-82c6-4229-b109-fd9ed4662b53"
private const val IID_TOAST_2 = "9dfb9fd1-143a-490e-90bf-b9fba7132de7"
private const val IID_XML_DOCUMENT = "f7f3a506-1e87-42d6-bcfb-b8c809fa5494"
private const val IID_XML_DOCUMENT_IO = "6cd0e74e-ee65-4489-9ebf-ca43e87ba637"

private const val SLOT_QUERY_INTERFACE = 0
private const val SLOT_RELEASE = 2
private const val SLOT_CREATE_TOAST_NOTIFIER_WITH_ID = 7
private const val SLOT_CREATE_TOAST_NOTIFICATION = 6
private const val SLOT_SHOW = 6
private const val SLOT_PUT_TAG = 6
private const val SLOT_PUT_GROUP = 8
private const val SLOT_LOAD_XML = 6

private const val RO_INIT_MULTITHREADED = 1
private const val RPC_E_CHANGED_MODE = 0x80010106.toInt()
private const val HKEY_CURRENT_USER = 0x80000001.toInt()
private const val HKEY_LOCAL_MACHINE = 0x80000002.toInt()
private const val RRF_RT_REG_SZ = 0x2
private const val HEX_RADIX = 16

/** The bytes of a Windows `GUID`: its first three fields are little-endian, the last eight bytes are in order. */
internal fun guidBytes(guid: String): ByteArray {
    val uuid = UUID.fromString(guid)
    val high = uuid.mostSignificantBits
    return ByteBuffer.allocate(Long.SIZE_BYTES * 2)
        .order(ByteOrder.LITTLE_ENDIAN)
        .putInt((high ushr Int.SIZE_BITS).toInt())
        .putShort((high ushr Short.SIZE_BITS).toInt().toShort())
        .putShort(high.toInt().toShort())
        .order(ByteOrder.BIG_ENDIAN)
        .putLong(uuid.leastSignificantBits)
        .array()
}

private class WinRt {
    private val linker = Linker.nativeLinker()
    private val combase = SymbolLookup.libraryLookup("combase.dll", Arena.global())
    private val shell32 = SymbolLookup.libraryLookup("shell32.dll", Arena.global())
    private val advapi32 = SymbolLookup.libraryLookup("advapi32.dll", Arena.global())

    private val roInitialize = function(combase, "RoInitialize", JAVA_INT)
    private val roGetActivationFactory = function(combase, "RoGetActivationFactory", ADDRESS, ADDRESS, ADDRESS)
    private val roActivateInstance = function(combase, "RoActivateInstance", ADDRESS, ADDRESS)
    private val windowsCreateString = function(combase, "WindowsCreateString", ADDRESS, JAVA_INT, ADDRESS)
    private val windowsDeleteString = function(combase, "WindowsDeleteString", ADDRESS)
    private val setAppId = function(shell32, "SetCurrentProcessExplicitAppUserModelID", ADDRESS)
    private val regGetValue =
        function(advapi32, "RegGetValueW", ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS)

    /** Windows drops the toasts of an unregistered app ID without an error, so such a run must not send any. */
    fun isRegistered(appId: String): Boolean = Arena.ofConfined().use { arena ->
        val key = arena.wide("Software\\Classes\\AppUserModelId\\$appId")
        val value = arena.wide("DisplayName")
        val nothing = MemorySegment.NULL
        listOf(HKEY_CURRENT_USER, HKEY_LOCAL_MACHINE).any { hive ->
            val root = MemorySegment.ofAddress(hive.toLong())
            regGetValue.invokeWithArguments(root, key, value, RRF_RT_REG_SZ, nothing, nothing, nothing) == 0
        }
    }

    fun start(appId: String) {
        val initialized = roInitialize.invokeWithArguments(RO_INIT_MULTITHREADED) as Int
        if (initialized != RPC_E_CHANGED_MODE) check("RoInitialize", initialized)
        Arena.ofConfined().use { check("set app ID", setAppId.invokeWithArguments(it.wide(appId)) as Int) }
    }

    fun show(appId: String, xml: String, tag: String, group: String) {
        ComScope().use { com ->
            val document = com.activate("Windows.Data.Xml.Dom.XmlDocument")
            com.call(com.query(document, IID_XML_DOCUMENT_IO), SLOT_LOAD_XML, com.string(xml))

            val factory = com.factory("Windows.UI.Notifications.ToastNotification", IID_TOAST_FACTORY)
            val content = com.query(document, IID_XML_DOCUMENT)
            val toast = com.create { com.call(factory, SLOT_CREATE_TOAST_NOTIFICATION, content, it) }

            if (tag.isNotEmpty()) {
                val slotted = com.query(toast, IID_TOAST_2)
                com.call(slotted, SLOT_PUT_TAG, com.string(tag))
                com.call(slotted, SLOT_PUT_GROUP, com.string(group))
            }

            val manager = com.factory("Windows.UI.Notifications.ToastNotificationManager", IID_TOAST_MANAGER_STATICS)
            val id = com.string(appId)
            val notifier = com.create { com.call(manager, SLOT_CREATE_TOAST_NOTIFIER_WITH_ID, id, it) }
            com.call(notifier, SLOT_SHOW, toast)
        }
    }

    /** The COM objects and strings of one toast, all released on [close], whether or not it was shown. */
    private inner class ComScope : AutoCloseable {
        private val arena = Arena.ofConfined()
        private val releases = mutableListOf<() -> Unit>()

        fun string(value: String): MemorySegment {
            val out = arena.allocate(ADDRESS)
            val created = windowsCreateString.invokeWithArguments(arena.wide(value), value.length, out) as Int
            check("WindowsCreateString", created)
            val string = out.get(ADDRESS, 0)
            releases.add { windowsDeleteString.invokeWithArguments(string) }
            return string
        }

        /** The object [constructor] writes to the out pointer it is given. */
        fun create(constructor: (out: MemorySegment) -> Unit): MemorySegment {
            val out = arena.allocate(ADDRESS)
            constructor(out)
            val created = out.get(ADDRESS, 0)
            releases.add { method(created, SLOT_RELEASE, 0).invokeWithArguments(created) }
            return created
        }

        fun activate(className: String): MemorySegment {
            val name = string(className)
            return create { check(className, roActivateInstance.invokeWithArguments(name, it) as Int) }
        }

        fun factory(className: String, iid: String): MemorySegment {
            val name = string(className)
            val id = guid(iid)
            return create { check(className, roGetActivationFactory.invokeWithArguments(name, id, it) as Int) }
        }

        fun query(target: MemorySegment, iid: String): MemorySegment {
            val id = guid(iid)
            return create { call(target, SLOT_QUERY_INTERFACE, id, it) }
        }

        /** Calls the method in vtable [slot] of [target]; every argument of those used here is a pointer. */
        fun call(target: MemorySegment, slot: Int, vararg arguments: MemorySegment) {
            val result = method(target, slot, arguments.size).invokeWithArguments(target, *arguments) as Int
            check("vtable slot $slot", result)
        }

        override fun close() {
            releases.asReversed().forEach { it() }
            arena.close()
        }

        private fun guid(value: String): MemorySegment {
            val bytes = guidBytes(value)
            val segment = arena.allocate(bytes.size.toLong(), Int.SIZE_BYTES.toLong())
            segment.asByteBuffer().put(bytes)
            return segment
        }
    }

    private fun method(target: MemorySegment, slot: Int, arguments: Int): MethodHandle {
        val vtable = target.reinterpret(ADDRESS.byteSize()).get(ADDRESS, 0)
        val function = vtable.reinterpret((slot + 1) * ADDRESS.byteSize()).getAtIndex(ADDRESS, slot.toLong())
        val pointers = Array(arguments + 1) { ADDRESS }
        return linker.downcallHandle(function, FunctionDescriptor.of(JAVA_INT, *pointers))
    }

    /** A function returning a 32-bit status, which all the ones used here do. */
    private fun function(library: SymbolLookup, name: String, vararg arguments: MemoryLayout) =
        linker.downcallHandle(library.findOrThrow(name), FunctionDescriptor.of(JAVA_INT, *arguments))

    private fun Arena.wide(value: String): MemorySegment = allocateFrom(value, Charsets.UTF_16LE)

    private fun check(what: String, result: Int) {
        check(result >= 0) { "$what failed: HRESULT 0x${result.toUInt().toString(HEX_RADIX)}" }
    }
}
