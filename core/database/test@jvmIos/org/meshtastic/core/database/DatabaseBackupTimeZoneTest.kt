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

import kotlinx.datetime.TimeZoneContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class DatabaseBackupTimeZoneTest {

    @Test
    fun `file name date follows the supplied time zone`() {
        val now = Instant.parse("2026-12-31T23:30:00Z")
        assertEquals(
            "meshtastic_backup_device_2027-01-01.db",
            DatabaseBackup.fileName(null, now, TimeZoneContext.System.get("Pacific/Auckland")),
        )
    }
}
