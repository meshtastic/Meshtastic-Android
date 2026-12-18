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
package org.meshtastic.core.datastore.di

import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.core.okio.OkioSerializer
import androidx.datastore.core.okio.OkioStorage
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import okio.FileSystem
import okio.Path
import org.meshtastic.core.datastore.serializer.LocalConfigSerializer
import org.meshtastic.core.datastore.serializer.LocalStatsSerializer
import org.meshtastic.core.datastore.serializer.ModuleConfigSerializer
import org.meshtastic.core.datastore.store.Store
import org.meshtastic.core.datastore.store.asStore
import org.meshtastic.proto.LocalConfig
import org.meshtastic.proto.LocalModuleConfig
import org.meshtastic.proto.LocalStats

/**
 * One persisted proto store. [fileName] is an on-disk identity, the same on Android and desktop: changing it orphans
 * the user's saved data.
 */
class ProtoDomain<T>(val fileName: String, val serializer: OkioSerializer<T>, val newDefault: () -> T)

/** Every proto store Android and desktop persist; the browser keeps its own, deliberately in memory. */
object ProtoDomains {
    val Config = ProtoDomain("local_config.pb", LocalConfigSerializer) { LocalConfig.Builder().build() }
    val Modules = ProtoDomain("module_config.pb", ModuleConfigSerializer) { LocalModuleConfig.Builder().build() }
    val Stats = ProtoDomain("local_stats.pb", LocalStatsSerializer) { LocalStats.Builder().build() }
}

/** Where a platform keeps a proto store's file. */
interface ProtoStorePaths {
    fun pathFor(fileName: String): Path
}

private fun <T> ProtoDomain<T>.open(paths: ProtoStorePaths, scope: DataStoreScope): Store<T> {
    val store: DataStore<T> =
        DataStoreFactory.create(
            storage = OkioStorage(FileSystem.SYSTEM, serializer, producePath = { paths.pathFor(fileName) }),
            corruptionHandler = ReplaceFileCorruptionHandler(produceNewData = { newDefault() }),
            scope = scope,
        )
    return store.asStore()
}

/** The proto stores shared by Android and desktop, each in the file its [ProtoDomain] names under [ProtoStorePaths]. */
@ContributesTo(AppScope::class)
@BindingContainer
object CoreProtoStoreBindings {
    @Provides
    @SingleIn(AppScope::class)
    fun provideLocalConfigDataStore(paths: ProtoStorePaths, scope: DataStoreScope): CoreLocalConfigDataStore =
        ProtoDomains.Config.open(paths, scope).asCoreLocalConfigDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideModuleConfigDataStore(paths: ProtoStorePaths, scope: DataStoreScope): CoreModuleConfigDataStore =
        ProtoDomains.Modules.open(paths, scope).asCoreModuleConfigDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideLocalStatsDataStore(paths: ProtoStorePaths, scope: DataStoreScope): CoreLocalStatsDataStore =
        ProtoDomains.Stats.open(paths, scope).asCoreLocalStatsDataStore()
}
