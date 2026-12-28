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

package org.meshtastic.feature.messaging.image

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toPath
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNull

class FileImageDraftsTest {
    @Test
    fun aChannelKeyNamesAFileThatIsReplacedAndDeleted() = runTest {
        val directory = createTempDirectory().toString().toPath() / "drafts"
        val drafts = FileImageDrafts(directory, FileSystem.SYSTEM, Dispatchers.Unconfined)
        // A radio's address and a channel's key, with characters a file name cannot hold.
        val key = "xAA:BB:CC/0^all"

        drafts.write(key, byteArrayOf(1))
        drafts.write(key, byteArrayOf(2, 3))
        assertContentEquals(byteArrayOf(2, 3), drafts.read(key))

        drafts.delete(key)
        assertNull(drafts.read(key))
        FileSystem.SYSTEM.deleteRecursively(directory.parent!!)
    }
}
