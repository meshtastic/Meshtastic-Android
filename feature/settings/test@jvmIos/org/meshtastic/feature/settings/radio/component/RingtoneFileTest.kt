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
package org.meshtastic.feature.settings.radio.component

import kotlinx.coroutines.test.runTest
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.testing.platform.FakeFileService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RingtoneFileTest {
    private val uri = CommonUri.parse("file:///tmp/tune.rtttl")

    @Test
    fun `a long file is cut to the ringtone field the radio stores`() = runTest {
        val files = FakeFileService()
        files.write(uri) { it.writeUtf8("a".repeat(500)) }

        // RTTTLConfig.ringtone is max_size:231 in protobufs' rtttl.options: 230 characters plus the terminator.
        assertEquals("a".repeat(230), readRingtoneFile(files, uri, maxBytes = 230))
    }

    @Test
    fun `an unreadable file is null and an empty one is empty`() = runTest {
        val files = FakeFileService(readMissingAsEmpty = false)
        assertNull(readRingtoneFile(files, uri, maxBytes = 230))

        files.write(uri) {}
        assertEquals("", readRingtoneFile(files, uri, maxBytes = 230))
    }
}
