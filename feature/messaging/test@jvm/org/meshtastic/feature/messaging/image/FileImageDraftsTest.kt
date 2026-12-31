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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toPath
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days

@OptIn(ExperimentalStdlibApi::class)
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

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun anObserverSeesADraftComeAndGo() = runTest {
        val directory = createTempDirectory().toString().toPath() / "drafts"
        val drafts = FileImageDrafts(directory, FileSystem.SYSTEM, Dispatchers.Unconfined)
        val seen = mutableListOf<Boolean>()
        backgroundScope.launch { drafts.observe("key").collect { seen += it } }
        runCurrent()

        drafts.write("key", byteArrayOf(1))
        runCurrent()
        drafts.delete("key")
        runCurrent()

        assertEquals(listOf(false, true, false), seen)
        FileSystem.SYSTEM.deleteRecursively(directory.parent!!)
    }

    @Test
    fun aSweepTakesLeftoversAndOldDraftsButNeverTheOneBeingOpened() = runTest {
        val directory = createTempDirectory().toString().toPath() / "drafts"
        val drafts = FileImageDrafts(directory, FileSystem.SYSTEM, Dispatchers.Unconfined)
        listOf("opened", "old", "recent").forEach { drafts.write(it, byteArrayOf(1)) }
        val longAgo = System.currentTimeMillis() - 31.days.inWholeMilliseconds
        val recently = System.currentTimeMillis() - 29.days.inWholeMilliseconds

        // The files are named for their keys in hex.
        fun age(key: String, to: Long) =
            File(directory.toString(), key.encodeToByteArray().toHexString() + ".draft").setLastModified(to)
        assertTrue(age("opened", longAgo) && age("old", longAgo) && age("recent", recently))
        val leftover = directory / "cut-short.tmp"
        FileSystem.SYSTEM.write(leftover) { writeByte(1) }

        drafts.sweep(keeping = "opened")

        assertNotNull(drafts.read("opened"))
        assertNull(drafts.read("old"))
        assertNotNull(drafts.read("recent"))
        assertFalse(FileSystem.SYSTEM.exists(leftover))
        FileSystem.SYSTEM.deleteRecursively(directory.parent!!)
    }
}
