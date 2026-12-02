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
package org.meshtastic.desktop.di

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
import okio.Path.Companion.toPath
import org.meshtastic.core.database.createOwnerOnlyDirectories
import org.meshtastic.core.database.desktopDataDir
import org.meshtastic.core.datastore.di.CoreLocalConfigDataStore
import org.meshtastic.core.datastore.di.CoreLocalStatsDataStore
import org.meshtastic.core.datastore.di.CoreModuleConfigDataStore
import org.meshtastic.core.datastore.di.DataStoreScope
import org.meshtastic.core.datastore.di.asCoreLocalConfigDataStore
import org.meshtastic.core.datastore.di.asCoreLocalStatsDataStore
import org.meshtastic.core.datastore.di.asCoreModuleConfigDataStore
import org.meshtastic.core.datastore.serializer.LocalConfigSerializer
import org.meshtastic.core.datastore.serializer.LocalStatsSerializer
import org.meshtastic.core.datastore.serializer.ModuleConfigSerializer
import org.meshtastic.core.datastore.store.asStore
import org.meshtastic.proto.LocalConfig
import org.meshtastic.proto.LocalModuleConfig
import org.meshtastic.proto.LocalStats
import java.io.File

/** Proto [DataStore] instances (OkioStorage-backed). */
@ContributesTo(AppScope::class)
@BindingContainer
object DesktopProtoDataStoreBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun provideLocalConfigDataStore(scope: DataStoreScope): CoreLocalConfigDataStore =
        protoStore(LocalConfigSerializer, "local_config.pb", { LocalConfig.Builder().build() }, scope)
            .asStore()
            .asCoreLocalConfigDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideModuleConfigDataStore(scope: DataStoreScope): CoreModuleConfigDataStore =
        protoStore(ModuleConfigSerializer, "module_config.pb", { LocalModuleConfig.Builder().build() }, scope)
            .asStore()
            .asCoreModuleConfigDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideLocalStatsDataStore(scope: DataStoreScope): CoreLocalStatsDataStore =
        protoStore(LocalStatsSerializer, "local_stats.pb", { LocalStats.Builder().build() }, scope)
            .asStore()
            .asCoreLocalStatsDataStore()
}

/** [fileName] is an on-disk identity — changing it orphans existing user data. */
private fun <T> protoStore(
    serializer: OkioSerializer<T>,
    fileName: String,
    produceNewData: () -> T,
    scope: DataStoreScope,
): DataStore<T> {
    val dir = desktopDataDir() + "/datastore"
    createOwnerOnlyDirectories(File(dir))
    return DataStoreFactory.create(
        storage =
        OkioStorage(
            fileSystem = FileSystem.SYSTEM,
            serializer = serializer,
            producePath = { "$dir/$fileName".toPath() },
        ),
        corruptionHandler = ReplaceFileCorruptionHandler(produceNewData = { produceNewData() }),
        scope = scope,
    )
}
