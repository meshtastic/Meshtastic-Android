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
package org.meshtastic.core.database

import androidx.room3.AutoMigration
import androidx.room3.ColumnTypeConverters
import androidx.room3.Database
import androidx.room3.DeleteColumn
import androidx.room3.DeleteTable
import androidx.room3.RoomDatabase
import androidx.room3.migration.AutoMigrationSpec
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.async.executeSQL
import okio.ByteString.Companion.encodeUtf8
import org.meshtastic.core.common.util.ioDispatcher
import org.meshtastic.core.database.dao.BootloaderOtaQuirksDao
import org.meshtastic.core.database.dao.ChannelSetDao
import org.meshtastic.core.database.dao.DeviceHardwareDao
import org.meshtastic.core.database.dao.DeviceLinkDao
import org.meshtastic.core.database.dao.DiscoveryDao
import org.meshtastic.core.database.dao.EventFirmwareEditionDao
import org.meshtastic.core.database.dao.FirmwareReleaseDao
import org.meshtastic.core.database.dao.MaintenanceUf2Dao
import org.meshtastic.core.database.dao.MergeMarkerDao
import org.meshtastic.core.database.dao.MeshLogDao
import org.meshtastic.core.database.dao.MqttRootsDao
import org.meshtastic.core.database.dao.NodeInfoDao
import org.meshtastic.core.database.dao.PacketDao
import org.meshtastic.core.database.dao.QuickChatActionDao
import org.meshtastic.core.database.dao.SignalSampleDao
import org.meshtastic.core.database.dao.TracerouteNodePositionDao
import org.meshtastic.core.database.entity.BootloaderOtaQuirksCacheEntity
import org.meshtastic.core.database.entity.ChannelSetEntity
import org.meshtastic.core.database.entity.ContactSettings
import org.meshtastic.core.database.entity.DeviceHardwareEntity
import org.meshtastic.core.database.entity.DeviceLinkEntity
import org.meshtastic.core.database.entity.DiscoveredNodeEntity
import org.meshtastic.core.database.entity.DiscoveryPresetResultEntity
import org.meshtastic.core.database.entity.DiscoverySessionEntity
import org.meshtastic.core.database.entity.EventFirmwareEditionEntity
import org.meshtastic.core.database.entity.FirmwareReleaseEntity
import org.meshtastic.core.database.entity.MaintenanceUf2CacheEntity
import org.meshtastic.core.database.entity.MergeMarkerEntity
import org.meshtastic.core.database.entity.MeshLog
import org.meshtastic.core.database.entity.MetadataEntity
import org.meshtastic.core.database.entity.MqttRootsCacheEntity
import org.meshtastic.core.database.entity.MyNodeEntity
import org.meshtastic.core.database.entity.NodeEntity
import org.meshtastic.core.database.entity.Packet
import org.meshtastic.core.database.entity.PacketFts
import org.meshtastic.core.database.entity.QuickChatAction
import org.meshtastic.core.database.entity.ReactionEntity
import org.meshtastic.core.database.entity.RxSessionEntity
import org.meshtastic.core.database.entity.SignalSampleEntity
import org.meshtastic.core.database.entity.SignalSurveySessionEntity
import org.meshtastic.core.database.entity.TracerouteNodePositionEntity
import org.meshtastic.core.model.DatabaseSource
import kotlin.uuid.Uuid

@Database(
    entities =
    [
        MyNodeEntity::class,
        NodeEntity::class,
        Packet::class,
        PacketFts::class,
        ContactSettings::class,
        MeshLog::class,
        QuickChatAction::class,
        ReactionEntity::class,
        MetadataEntity::class,
        DeviceHardwareEntity::class,
        DeviceLinkEntity::class,
        FirmwareReleaseEntity::class,
        TracerouteNodePositionEntity::class,
        DiscoverySessionEntity::class,
        DiscoveryPresetResultEntity::class,
        DiscoveredNodeEntity::class,
        EventFirmwareEditionEntity::class,
        MergeMarkerEntity::class,
        ChannelSetEntity::class,
        BootloaderOtaQuirksCacheEntity::class,
        MaintenanceUf2CacheEntity::class,
        MqttRootsCacheEntity::class,
        SignalSurveySessionEntity::class,
        SignalSampleEntity::class,
        RxSessionEntity::class,
    ],
    autoMigrations =
    [
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7),
        AutoMigration(from = 7, to = 8),
        AutoMigration(from = 8, to = 9),
        AutoMigration(from = 9, to = 10),
        AutoMigration(from = 10, to = 11),
        AutoMigration(from = 11, to = 12),
        AutoMigration(from = 12, to = 13, spec = AutoMigration12to13::class),
        AutoMigration(from = 13, to = 14),
        AutoMigration(from = 14, to = 15),
        AutoMigration(from = 15, to = 16),
        AutoMigration(from = 16, to = 17),
        AutoMigration(from = 17, to = 18),
        AutoMigration(from = 18, to = 19),
        AutoMigration(from = 19, to = 20),
        AutoMigration(from = 20, to = 21),
        AutoMigration(from = 21, to = 22),
        AutoMigration(from = 22, to = 23),
        AutoMigration(from = 23, to = 24),
        AutoMigration(from = 24, to = 25),
        AutoMigration(from = 25, to = 26),
        AutoMigration(from = 26, to = 27),
        AutoMigration(from = 27, to = 28),
        AutoMigration(from = 28, to = 29),
        AutoMigration(from = 29, to = 30, spec = AutoMigration29to30::class),
        AutoMigration(from = 30, to = 31),
        AutoMigration(from = 31, to = 32),
        AutoMigration(from = 32, to = 33),
        AutoMigration(from = 33, to = 34, spec = AutoMigration33to34::class),
        AutoMigration(from = 34, to = 35, spec = AutoMigration34to35::class),
        AutoMigration(from = 35, to = 36),
        AutoMigration(from = 36, to = 37),
        AutoMigration(from = 37, to = 38),
        AutoMigration(from = 38, to = 39),
        AutoMigration(from = 39, to = 40),
        AutoMigration(from = 40, to = 41),
        AutoMigration(from = 41, to = 42),
        AutoMigration(from = 42, to = 43, spec = AutoMigration42to43::class),
        AutoMigration(from = 43, to = 44),
        AutoMigration(from = 44, to = 45),
        AutoMigration(from = 45, to = 46),
        AutoMigration(from = 46, to = 47),
        AutoMigration(from = 47, to = 48),
        AutoMigration(from = 48, to = 49),
        AutoMigration(from = 49, to = 50),
        AutoMigration(from = 50, to = 51),
        AutoMigration(from = 51, to = 52),
        // 52 -> 53 is the manual MIGRATION_52_53 (FTS rebuild), applied via configureCommon().
        AutoMigration(from = 53, to = 54),
        AutoMigration(from = 54, to = 55),
        AutoMigration(from = 55, to = 56),
        AutoMigration(from = 56, to = 57),
        AutoMigration(from = 57, to = 58),
        AutoMigration(from = 58, to = 59),
        AutoMigration(from = 59, to = 60),
        AutoMigration(from = 60, to = 61),
        AutoMigration(from = 61, to = 62),
        AutoMigration(from = 62, to = 63),
        // 63 -> 64 is the manual MIGRATION_63_64 (log index added in place), applied via configureCommon().
        AutoMigration(from = 64, to = 65),
        AutoMigration(from = 65, to = 66),
        AutoMigration(from = 66, to = 67),
        // 67 -> 68 is the manual MIGRATION_67_68 (log indexes added in place), applied via configureCommon().
        AutoMigration(from = 68, to = 69),
        AutoMigration(from = 69, to = 70, spec = AutoMigration69to70::class),
        AutoMigration(from = 70, to = 71, spec = AutoMigration70to71::class),
    ],
    // There is no 72: 2.8.7 pre-releases used it for tables that were removed, see MIGRATION_72_73.
    version = 73,
    exportSchema = true,
)
@androidx.room3.ConstructedBy(MeshtasticDatabaseConstructor::class)
@ColumnTypeConverters(Converters::class)
@androidx.room3.DaoReturnTypeConverters(androidx.room3.paging.PagingSourceDaoReturnTypeConverter::class)
@Suppress("TooManyFunctions") // One accessor per DAO; the count grows with the schema, not with class complexity.
abstract class MeshtasticDatabase : RoomDatabase() {
    /**
     * Identity of the backing storage incarnation this pool reads and writes. Pools opened over the same stored
     * database share one identity across legitimate reopens while their manager holds it; a recreated storage after
     * deletion, retirement, corrupt move-aside, or restore gets a fresh identity, and an in-memory database with no
     * backing storage gets a fresh identity. This is storage identity, never a per-handle [source] token or a row
     * value.
     */
    var storageIdentity: String = Uuid.random().toString()

    /**
     * Opaque, ephemeral token identifying this loaded database instance, derived from [storageIdentity] on first access
     * after the database manager stamps it before publication. A database switch or re-open mints a fresh token and
     * nothing survives the process that minted it; two pools over the same backing storage share
     * [DatabaseSource.sameStorageKey] while remaining distinct tokens, and a recreated, restored, or in-memory pool
     * derives a fresh key. Rows the message pager maps from this database carry the token, and admitted writes compare
     * against it instead of trusting uuids, which are only unique within one database.
     */
    val source: DatabaseSource by lazy {
        DatabaseSource("storage:${storageIdentity.encodeUtf8().sha256().hex()}")
    }

    abstract fun nodeInfoDao(): NodeInfoDao

    abstract fun packetDao(): PacketDao

    abstract fun meshLogDao(): MeshLogDao

    abstract fun quickChatActionDao(): QuickChatActionDao

    abstract fun deviceHardwareDao(): DeviceHardwareDao

    abstract fun deviceLinkDao(): DeviceLinkDao

    abstract fun firmwareReleaseDao(): FirmwareReleaseDao

    abstract fun tracerouteNodePositionDao(): TracerouteNodePositionDao

    abstract fun discoveryDao(): DiscoveryDao

    abstract fun eventFirmwareEditionDao(): EventFirmwareEditionDao

    abstract fun mergeMarkerDao(): MergeMarkerDao

    abstract fun channelSetDao(): ChannelSetDao

    abstract fun bootloaderOtaQuirksDao(): BootloaderOtaQuirksDao

    abstract fun maintenanceUf2Dao(): MaintenanceUf2Dao

    abstract fun mqttRootsDao(): MqttRootsDao

    abstract fun signalSampleDao(): SignalSampleDao

    companion object {
        /**
         * Rebuilds the `packet_fts` FTS5 index from its external-content table.
         *
         * `packet_fts` is an FTS5 external-content table over `packet`, so its shadow tables only stay valid while they
         * agree with the content table's rowids and text. The 51→52 auto-migration recreates `packet`
         * (copy/DROP/RENAME), and 2.8.1 (29321949) upgraders stormed SQLITE_CORRUPT_VTAB (267, "database disk image is
         * malformed") on every subsequent packet write — `clearUnreadCount`, `markAllAsRead`, delete paths — with no
         * self-heal, because [org.meshtastic.core.database.entity.PacketFts]'s sync triggers surface the desync on each
         * write instead of repairing it. FTS5's `rebuild` command regenerates the index wholesale from the content
         * table, so this migration both repairs databases the earlier chain already desynced and re-asserts the
         * invariant for everyone else. Any future migration that recreates `packet` (Room rebuilds the table for any
         * nullability or constraint change) must be followed by the same rebuild.
         */
        internal val MIGRATION_52_53: Migration =
            object : Migration(52, 53) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.executeSQL("INSERT INTO `packet_fts`(`packet_fts`) VALUES('rebuild')")
                }
            }

        /**
         * Makes `discovered_node.snr` nullable and indexes `log.received_date`.
         *
         * Room's auto-migration for this step rebuilds `log` too: it copies every log row, `from_radio` blobs included,
         * and drops the parent table of `traceroute_node_position`, all inside the exclusive migration transaction.
         * Only `discovered_node` needs a rebuild, because SQLite cannot drop NOT NULL in place, so its statements below
         * are Room's generated copy-swap verbatim, and the log index is created in place.
         */
        internal val MIGRATION_63_64: Migration =
            object : Migration(63, 64) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.executeSQL(
                        "CREATE TABLE IF NOT EXISTS `_new_discovered_node` (" +
                            "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `preset_result_id` INTEGER NOT NULL, " +
                            "`node_num` INTEGER NOT NULL, `short_name` TEXT, `long_name` TEXT, " +
                            "`neighbor_type` TEXT NOT NULL DEFAULT 'direct', `latitude` REAL, `longitude` REAL, " +
                            "`distance_from_user` REAL, `hop_count` INTEGER NOT NULL DEFAULT 0, `snr` REAL, " +
                            "`rssi` INTEGER, `message_count` INTEGER NOT NULL DEFAULT 0, " +
                            "`sensor_packet_count` INTEGER NOT NULL DEFAULT 0, " +
                            "`is_infrastructure` INTEGER NOT NULL DEFAULT 0, " +
                            "FOREIGN KEY(`preset_result_id`) REFERENCES `discovery_preset_result`(`id`) " +
                            "ON UPDATE NO ACTION ON DELETE CASCADE )",
                    )
                    connection.executeSQL(
                        "INSERT INTO `_new_discovered_node` (`id`,`preset_result_id`,`node_num`,`short_name`," +
                            "`long_name`,`neighbor_type`,`latitude`,`longitude`,`distance_from_user`,`hop_count`," +
                            "`snr`,`rssi`,`message_count`,`sensor_packet_count`,`is_infrastructure`) " +
                            "SELECT `id`,`preset_result_id`,`node_num`,`short_name`,`long_name`,`neighbor_type`," +
                            "`latitude`,`longitude`,`distance_from_user`,`hop_count`,`snr`,`rssi`,`message_count`," +
                            "`sensor_packet_count`,`is_infrastructure` FROM `discovered_node`",
                    )
                    connection.executeSQL("DROP TABLE `discovered_node`")
                    connection.executeSQL("ALTER TABLE `_new_discovered_node` RENAME TO `discovered_node`")
                    connection.executeSQL(
                        "CREATE INDEX IF NOT EXISTS `index_discovered_node_preset_result_id` " +
                            "ON `discovered_node` (`preset_result_id`)",
                    )
                    connection.executeSQL(
                        "CREATE INDEX IF NOT EXISTS `index_discovered_node_node_num` ON `discovered_node` (`node_num`)",
                    )
                    check(!connection.returnsRows("PRAGMA foreign_key_check(`discovered_node`)")) {
                        "discovered_node has rows whose preset result does not exist"
                    }
                    connection.executeSQL(
                        "CREATE INDEX IF NOT EXISTS `index_log_received_date` ON `log` (`received_date`)",
                    )
                }
            }

        /**
         * Indexes `log` for its two observed query shapes: one node's logs on one port newest first, and the newest log
         * of a type. Created in place for the reason [MIGRATION_63_64] gives: the auto-migration would copy every row.
         */
        internal val MIGRATION_67_68: Migration =
            object : Migration(67, 68) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.executeSQL(
                        "CREATE INDEX IF NOT EXISTS `index_log_from_num_port_num_received_date` " +
                            "ON `log` (`from_num`, `port_num`, `received_date`)",
                    )
                    connection.executeSQL(
                        "CREATE INDEX IF NOT EXISTS `index_log_type_received_date` ON `log` (`type`, `received_date`)",
                    )
                }
            }

        /**
         * Adds which connection wrote a log row. Written by hand because an automatic migration from 71 could not skip
         * 72, and because `log` must only gain columns: it is the largest table, and a copy of it would take minutes.
         */
        internal val MIGRATION_71_73: Migration =
            object : Migration(71, 73) {
                override suspend fun migrate(connection: SQLiteConnection) = connection.addLogSessions()
            }

        /**
         * Opens a database a 2.8.7 pre-release took to 72, which was 71 plus three tables nothing read. Their sessions
         * belonged to packets in those tables, so `rx_session` starts empty.
         */
        internal val MIGRATION_72_73: Migration =
            object : Migration(72, 73) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    // The first refers to the other two.
                    connection.executeSQL("DROP TABLE IF EXISTS `packet_reception`")
                    connection.executeSQL("DROP TABLE IF EXISTS `mesh_packet`")
                    connection.executeSQL("DROP TABLE IF EXISTS `rx_session`")
                    connection.addLogSessions()
                }
            }

        private suspend fun SQLiteConnection.addLogSessions() {
            executeSQL(
                "CREATE TABLE IF NOT EXISTS `rx_session` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`started_at` INTEGER NOT NULL, `link` TEXT, `my_node_num` INTEGER NOT NULL, " +
                    "`firmware_version` TEXT, `app_version` TEXT NOT NULL)",
            )
            executeSQL("CREATE INDEX IF NOT EXISTS `index_rx_session_started_at` ON `rx_session` (`started_at`)")
            executeSQL("ALTER TABLE `log` ADD COLUMN `session_id` INTEGER")
            executeSQL("ALTER TABLE `log` ADD COLUMN `sequence` INTEGER")
            executeSQL("ALTER TABLE `log` ADD COLUMN `rx_time` INTEGER")
        }

        /**
         * Configures a [RoomDatabase.Builder] with standard settings for this project.
         *
         * A file database keeps Room's default pool: one writer and several readers in WAL, so the query every observed
         * Flow re-runs after a write reads beside the next write instead of ahead of it on one connection. A reader
         * pool that stops serving surfaces as a `DbFlowStalledException`, which [DatabaseManager] recovers by replacing
         * the pool. Room serves an in-memory database (tests) from a single connection whatever is set here.
         */
        fun <T : RoomDatabase> RoomDatabase.Builder<T>.configureCommon(): RoomDatabase.Builder<T> =
            this.fallbackToDestructiveMigration(dropAllTables = false)
                .addMigrations(MIGRATION_52_53, MIGRATION_63_64, MIGRATION_67_68, MIGRATION_71_73, MIGRATION_72_73)
                .setConnectionPoolTimeout(ROOM_POOL_ACQUIRE_TIMEOUT)
                .setQueryCoroutineContext(ioDispatcher)
    }
}

@DeleteTable(tableName = "NodeInfo")
@DeleteTable(tableName = "MyNodeInfo")
object AutoMigration12to13 : AutoMigrationSpec

@DeleteColumn(tableName = "packet", columnName = "reply_id")
object AutoMigration29to30 : AutoMigrationSpec

@DeleteColumn(tableName = "packet", columnName = "retry_count")
@DeleteColumn(tableName = "reactions", columnName = "retry_count")
object AutoMigration33to34 : AutoMigrationSpec

@DeleteColumn(tableName = "packet", columnName = "retry_count")
@DeleteColumn(tableName = "reactions", columnName = "retry_count")
object AutoMigration34to35 : AutoMigrationSpec

/** Device links moved from the bundled `urls.json` to the resolved API; `original_url` is no longer stored. */
@DeleteColumn(tableName = "device_link", columnName = "original_url")
object AutoMigration42to43 : AutoMigrationSpec

/**
 * `my_node` keeps only what the app reads; the update flags, packet counter, message timeout and channel count had
 * none.
 */
@DeleteColumn(tableName = "my_node", columnName = "couldUpdate")
@DeleteColumn(tableName = "my_node", columnName = "shouldUpdate")
@DeleteColumn(tableName = "my_node", columnName = "currentPacketId")
@DeleteColumn(tableName = "my_node", columnName = "messageTimeoutMsec")
@DeleteColumn(tableName = "my_node", columnName = "maxChannels")
object AutoMigration69to70 : AutoMigrationSpec

/**
 * Each nRF52840 board's SoftDevice moved from the quirks document onto its `device_hardware` row. Rows cached before
 * this have no `soft_device`; they stay for lookups but are marked stale so the next one refreshes them, and Android
 * reseeds them from its bundled catalog first (`DeviceHardwareRepositoryImpl.ensureSeeded`).
 */
@DeleteColumn(tableName = "bootloader_ota_quirks_cache", columnName = "soft_device_variants_json")
object AutoMigration70to71 : AutoMigrationSpec {
    override suspend fun onPostMigrate(connection: SQLiteConnection) {
        connection.executeSQL("UPDATE `device_hardware` SET `last_updated` = 0")
    }
}
