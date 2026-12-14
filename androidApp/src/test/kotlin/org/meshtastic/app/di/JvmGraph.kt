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
package org.meshtastic.app.di

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import dev.zacsweers.metro.createGraphFactory
import org.meshtastic.core.common.ContextServices
import java.io.File

/**
 * A bare [Application] with a private temp directory and in-memory preferences. Bindings that hold a system service
 * resolve it lazily, so none is provided.
 */
internal class JvmApplication(val root: File) : Application() {
    private val preferences = mutableMapOf<String, MemoryPreferences>()

    override fun getApplicationContext(): Context = this

    override fun getPackageName(): String = "org.meshtastic.app.test"

    override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }

    override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }

    override fun getNoBackupFilesDir(): File = File(root, "no_backup").apply { mkdirs() }

    override fun getDatabasePath(name: String): File = File(File(root, "databases").apply { mkdirs() }, name)

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        synchronized(preferences) { preferences.getOrPut(name) { MemoryPreferences() } }

    // A host with no system services and no granted permissions, as a device without that hardware reports.
    override fun getSystemService(name: String): Any? = null

    override fun checkPermission(permission: String, pid: Int, uid: Int): Int = PackageManager.PERMISSION_DENIED

    override fun checkSelfPermission(permission: String): Int = PackageManager.PERMISSION_DENIED
}

internal fun createGraphOnJvm(
    app: JvmApplication =
        JvmApplication(
            java.nio.file.Files.createTempDirectory("graph").toFile().also { dir ->
                Runtime.getRuntime().addShutdownHook(Thread { dir.deleteRecursively() })
            },
        ),
): AndroidAppGraph {
    ContextServices.app = app
    return createGraphFactory<AndroidAppGraph.Factory>().create(app)
}

private class MemoryPreferences : SharedPreferences {
    private val values = mutableMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = synchronized(values) { values.toMutableMap() }

    override fun getString(key: String, defValue: String?) = synchronized(values) { values[key] as? String ?: defValue }

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: MutableSet<String>?) =
        synchronized(values) { values[key] as? MutableSet<String> ?: defValues }

    override fun getInt(key: String, defValue: Int) = synchronized(values) { values[key] as? Int ?: defValue }

    override fun getLong(key: String, defValue: Long) = synchronized(values) { values[key] as? Long ?: defValue }

    override fun getFloat(key: String, defValue: Float) = synchronized(values) { values[key] as? Float ?: defValue }

    override fun getBoolean(key: String, defValue: Boolean) =
        synchronized(values) { values[key] as? Boolean ?: defValue }

    override fun contains(key: String) = synchronized(values) { key in values }

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, Any?>()
        private var clear = false

        override fun putString(key: String, value: String?) = apply { pending[key] = value }

        override fun putStringSet(key: String, value: MutableSet<String>?) = apply { pending[key] = value }

        override fun putInt(key: String, value: Int) = apply { pending[key] = value }

        override fun putLong(key: String, value: Long) = apply { pending[key] = value }

        override fun putFloat(key: String, value: Float) = apply { pending[key] = value }

        override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }

        override fun remove(key: String) = apply { pending[key] = null }

        override fun clear() = apply { clear = true }

        override fun commit(): Boolean {
            synchronized(values) {
                if (clear) values.clear()
                pending.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
            }
            return true
        }

        override fun apply() {
            commit()
        }
    }

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener,
    ) = Unit
}
