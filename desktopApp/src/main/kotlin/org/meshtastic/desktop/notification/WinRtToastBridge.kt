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

import co.touchlab.kermit.Logger
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemoryLayout
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_LONG
import java.lang.invoke.MethodHandle
import java.lang.invoke.MethodHandles
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * [WindowsToastBridge] over WinRT. [prepare] puts its thread in the multithreaded apartment, which needs no message
 * loop, and [show] has to run on that same thread.
 */
internal class WinRtToastBridge : WindowsToastBridge {
    private val winRt by lazy { WinRt() }

    override fun prepare(appId: String, onClick: (launch: String) -> Unit): Boolean = winRt.isRegistered(appId) &&
        run {
            winRt.start(onClick)
            true
        }

    override fun show(toast: Toast, isStillWanted: () -> Boolean): Boolean = winRt.show(toast, isStillWanted)
}

// IIDs and vtable slots are those of the Windows SDK's windows.ui.notifications.h and windows.data.xml.dom.h.
private const val IID_TOAST_MANAGER_STATICS = "50ac103f-d235-4598-bbef-98fe4d1a3ad4"
private const val IID_TOAST_FACTORY = "04124b20-82c6-4229-b109-fd9ed4662b53"
private const val IID_TOAST_2 = "9dfb9fd1-143a-490e-90bf-b9fba7132de7"
private const val IID_XML_DOCUMENT = "f7f3a506-1e87-42d6-bcfb-b8c809fa5494"
private const val IID_XML_DOCUMENT_IO = "6cd0e74e-ee65-4489-9ebf-ca43e87ba637"
private const val IID_TOAST_ACTIVATED_EVENT_ARGS = "e3bf92f3-c197-436f-8265-0625824f8dac"

// What the click handler answers to: IUnknown, IAgileObject, which lets Windows call it from any thread, and
// ITypedEventHandler<ToastNotification, IInspectable>.
private val CLICK_HANDLER_IIDS =
    listOf(
        "00000000-0000-0000-c000-000000000046",
        "94ea2b94-e9cc-49e0-c0ff-ee64ca8f5b90",
        "ab54de2d-97d9-5528-b6ad-105afe156530",
    )
        .map(::guidBytes)

private const val SLOT_QUERY_INTERFACE = 0
private const val SLOT_RELEASE = 2
private const val SLOT_CREATE_TOAST_NOTIFIER_WITH_ID = 7
private const val SLOT_CREATE_TOAST_NOTIFICATION = 6
private const val SLOT_SHOW = 6
private const val SLOT_PUT_TAG = 6
private const val SLOT_PUT_GROUP = 8
private const val SLOT_PUT_SUPPRESS_POPUP = 10
private const val SLOT_LOAD_XML = 6
private const val SLOT_ADD_ACTIVATED = 11
private const val SLOT_GET_ARGUMENTS = 6

private const val S_OK = 0
private const val E_NOINTERFACE = 0x80004002.toInt()

private const val RO_INIT_MULTITHREADED = 1
private const val RPC_E_CHANGED_MODE = 0x80010106.toInt()
private const val HKEY_CURRENT_USER = 0x80000001.toInt()
private const val HKEY_LOCAL_MACHINE = 0x80000002.toInt()
private const val RRF_RT_REG_SZ = 0x2
private const val HEX_RADIX = 16
private const val GUID_BYTES = 16L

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

/** Runs every release added to it, last first, on [close]; one that throws is logged and the rest still run. */
internal class Releases : AutoCloseable {
    private val releases = mutableListOf<() -> Unit>()

    fun add(release: () -> Unit) {
        releases.add(release)
    }

    override fun close() {
        releases.asReversed().forEach { release ->
            runCatching(release).onFailure { Logger.w(it) { "Releasing a Windows object failed" } }
        }
    }
}

private class WinRt {
    private val linker = Linker.nativeLinker()
    private val combase = SymbolLookup.libraryLookup("combase.dll", Arena.global())
    private val advapi32 = SymbolLookup.libraryLookup("advapi32.dll", Arena.global())

    private val roInitialize = function(combase, "RoInitialize", JAVA_INT)
    private val roGetActivationFactory = function(combase, "RoGetActivationFactory", ADDRESS, ADDRESS, ADDRESS)
    private val roActivateInstance = function(combase, "RoActivateInstance", ADDRESS, ADDRESS)
    private val windowsCreateString = function(combase, "WindowsCreateString", ADDRESS, JAVA_INT, ADDRESS)
    private val windowsDeleteString = function(combase, "WindowsDeleteString", ADDRESS)
    private val windowsGetStringRawBuffer =
        linker.downcallHandle(
            combase.findOrThrow("WindowsGetStringRawBuffer"),
            FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS),
        )
    private val regGetValue =
        function(advapi32, "RegGetValueW", ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS)

    private var clickHandler = MemorySegment.NULL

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

    fun start(onClick: (launch: String) -> Unit) {
        val initialized = roInitialize.invokeWithArguments(RO_INIT_MULTITHREADED) as Int
        if (initialized != RPC_E_CHANGED_MODE) check("RoInitialize", initialized)
        clickHandler = ClickHandler(onClick).pointer
    }

    fun show(toast: Toast, isStillWanted: () -> Boolean): Boolean = ComScope().use { com ->
        val document = com.activate("Windows.Data.Xml.Dom.XmlDocument")
        com.call(com.query(document, IID_XML_DOCUMENT_IO), SLOT_LOAD_XML, com.string(toast.xml))

        val factory = com.factory("Windows.UI.Notifications.ToastNotification", IID_TOAST_FACTORY)
        val content = com.query(document, IID_XML_DOCUMENT)
        val notification = com.create { com.call(factory, SLOT_CREATE_TOAST_NOTIFICATION, content, it) }

        if (toast.tag.isNotEmpty()) {
            val slotted = com.query(notification, IID_TOAST_2)
            com.call(slotted, SLOT_PUT_TAG, com.string(toast.tag))
            com.call(slotted, SLOT_PUT_GROUP, com.string(toast.group))
            if (toast.suppressPopup) com.enable(slotted, SLOT_PUT_SUPPRESS_POPUP)
        }

        com.call(notification, SLOT_ADD_ACTIVATED, clickHandler, com.registrationToken())

        val manager = com.factory("Windows.UI.Notifications.ToastNotificationManager", IID_TOAST_MANAGER_STATICS)
        val id = com.string(toast.appId)
        val notifier = com.create { com.call(manager, SLOT_CREATE_TOAST_NOTIFIER_WITH_ID, id, it) }
        isStillWanted() &&
            run {
                com.call(notifier, SLOT_SHOW, notification)
                true
            }
    }

    /**
     * The COM object every toast reports a click to: one `ITypedEventHandler`, alive for the rest of the process, whose
     * methods Windows calls on a thread of its own. Nothing may be thrown out of them, which would end the process.
     */
    private inner class ClickHandler(private val onClick: (launch: String) -> Unit) {
        val pointer: MemorySegment = run {
            val methods =
                listOf(
                    stub("queryInterface", ADDRESS, ADDRESS, ADDRESS),
                    stub("keepAlive", ADDRESS),
                    stub("keepAlive", ADDRESS),
                    stub("invoke", ADDRESS, ADDRESS, ADDRESS),
                )
            val vtable = Arena.global().allocate(ADDRESS, methods.size.toLong())
            methods.forEachIndexed { slot, method -> vtable.setAtIndex(ADDRESS, slot.toLong(), method) }
            Arena.global().allocate(ADDRESS).apply { set(ADDRESS, 0, vtable) }
        }

        fun queryInterface(self: MemorySegment, iid: MemorySegment, out: MemorySegment): Int = runCatching {
            val asked = iid.reinterpret(GUID_BYTES).toArray(JAVA_BYTE)
            val isOurs = CLICK_HANDLER_IIDS.any { it.contentEquals(asked) }
            out.reinterpret(ADDRESS.byteSize()).set(ADDRESS, 0, if (isOurs) self else MemorySegment.NULL)
            if (isOurs) S_OK else E_NOINTERFACE
        }
            .getOrDefault(E_NOINTERFACE)

        /** `AddRef` and `Release`: the object is never freed, so the count they return is never zero. */
        @Suppress("FunctionOnlyReturningConstant") // Windows calls it through the vtable.
        fun keepAlive(@Suppress("UNUSED_PARAMETER") self: MemorySegment): Int = 1

        @Suppress("UNUSED_PARAMETER") // This object and the toast: the event's arguments say all that is needed.
        fun invoke(self: MemorySegment, sender: MemorySegment, event: MemorySegment): Int {
            // A click whose destination cannot be read still opens the app.
            val launch = runCatching {
                ComScope().use { it.launchArguments(event) }
            }
                .onFailure { Logger.w(it) { "Reading a clicked Windows toast failed" } }
                .getOrDefault("")
            runCatching { onClick(launch) }.onFailure { Logger.w(it) { "Opening a clicked Windows toast failed" } }
            return S_OK
        }

        private fun stub(name: String, vararg arguments: MemoryLayout): MemorySegment {
            val descriptor = FunctionDescriptor.of(JAVA_INT, *arguments)
            val method = MethodHandles.lookup().bind(this, name, descriptor.toMethodType())
            return linker.upcallStub(method, descriptor, Arena.global())
        }
    }

    /** The COM objects and strings of one toast, all released on [close], whether or not it was shown. */
    private inner class ComScope : AutoCloseable {
        private val arena = Arena.ofConfined()
        private val releases = Releases()

        /** Where `add_Activated` writes the token that would remove the handler, which nothing here does. */
        fun registrationToken(): MemorySegment = arena.allocate(JAVA_LONG)

        /** The `launch` attribute of the toast a `ToastActivatedEventArgs` is about. */
        fun launchArguments(event: MemorySegment): String {
            val out = arena.allocate(ADDRESS)
            call(query(event, IID_TOAST_ACTIVATED_EVENT_ARGS), SLOT_GET_ARGUMENTS, out)
            val string = out.get(ADDRESS, 0)
            releases.add { windowsDeleteString.invokeWithArguments(string) }
            val length = arena.allocate(JAVA_INT)
            val characters = windowsGetStringRawBuffer.invokeWithArguments(string, length) as MemorySegment
            val bytes = characters.reinterpret(length.get(JAVA_INT, 0).toLong() * Char.SIZE_BYTES).toArray(JAVA_BYTE)
            return String(bytes, Charsets.UTF_16LE)
        }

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
            check(created.address() != 0L) { "Windows returned success and no object" }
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

        /** Calls the setter in vtable [slot] of [target] with a WinRT `boolean` true. */
        fun enable(target: MemorySegment, slot: Int) {
            val setter = method(target, slot, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_BYTE))
            check("vtable slot $slot", setter.invokeWithArguments(target, 1.toByte()) as Int)
        }

        override fun close() {
            try {
                releases.close()
            } finally {
                arena.close()
            }
        }

        private fun guid(value: String): MemorySegment {
            val bytes = guidBytes(value)
            val segment = arena.allocate(GUID_BYTES, Int.SIZE_BYTES.toLong())
            segment.asByteBuffer().put(bytes)
            return segment
        }
    }

    private fun method(target: MemorySegment, slot: Int, arguments: Int): MethodHandle {
        val pointers = Array(arguments + 1) { ADDRESS }
        return method(target, slot, FunctionDescriptor.of(JAVA_INT, *pointers))
    }

    private fun method(target: MemorySegment, slot: Int, descriptor: FunctionDescriptor): MethodHandle {
        val vtable = target.reinterpret(ADDRESS.byteSize()).get(ADDRESS, 0)
        val function = vtable.reinterpret((slot + 1) * ADDRESS.byteSize()).getAtIndex(ADDRESS, slot.toLong())
        return linker.downcallHandle(function, descriptor)
    }

    /** A function returning a 32-bit status, which all the ones used here do. */
    private fun function(library: SymbolLookup, name: String, vararg arguments: MemoryLayout) =
        linker.downcallHandle(library.findOrThrow(name), FunctionDescriptor.of(JAVA_INT, *arguments))

    private fun Arena.wide(value: String): MemorySegment = allocateFrom(value, Charsets.UTF_16LE)

    private fun check(what: String, result: Int) {
        check(result >= 0) { "$what failed: HRESULT 0x${result.toUInt().toString(HEX_RADIX)}" }
    }
}
