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
package org.meshtastic.app

import android.content.ContentResolver
import org.meshtastic.feature.map.layers.MAX_KMZ_INFLATED_BYTES
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SharedMapFileTest {

    private fun shared(
        displayName: String,
        mimeType: String? = null,
        size: Long? = null,
        scheme: String? = ContentResolver.SCHEME_CONTENT,
    ) = SharedMapFile(scheme = scheme, displayName = displayName, mimeType = mimeType, size = size)

    @Test
    fun `kml kmz geojson and json files are accepted by their extension`() {
        listOf("route.kml", "route.kmz", "coverage.geojson", "area.json", "ROUTE.KML").forEach { name ->
            assertNull(shared(name, mimeType = "application/octet-stream").rejection(), name)
        }
    }

    @Test
    fun `a file with no extension is accepted by a map MIME type`() {
        listOf(
            "application/vnd.google-earth.kml+xml",
            "application/vnd.google-earth.kmz",
            "application/geo+json",
            "application/vnd.geo+json",
            "application/json",
        )
            .forEach { mime -> assertNull(shared("export", mimeType = mime).rejection(), mime) }
    }

    @Test
    fun `a file whose extension is not a map format is refused`() {
        listOf("photo.jpg", "track.gpx", "notes.txt", "route.kml.zip").forEach { name ->
            assertEquals(
                SharedMapFileRejection.UNSUPPORTED_TYPE,
                shared(name, mimeType = "application/json").rejection(),
                name,
            )
        }
    }

    @Test
    fun `a file with no extension and a non-map MIME type is refused`() {
        listOf("image/png", "text/plain", "application/octet-stream").forEach { mime ->
            assertEquals(SharedMapFileRejection.UNSUPPORTED_TYPE, shared("export", mimeType = mime).rejection(), mime)
        }
        assertEquals(SharedMapFileRejection.UNSUPPORTED_TYPE, shared("export", mimeType = null).rejection())
    }

    @Test
    fun `a coverage file from another app is refused`() {
        assertEquals(SharedMapFileRejection.UNSUPPORTED_TYPE, shared("estimate.coverage").rejection())
    }

    @Test
    fun `a file uri is refused whatever it names`() {
        listOf("route.kml", "coverage.geojson").forEach { name ->
            assertEquals(
                SharedMapFileRejection.NOT_CONTENT_URI,
                shared(name, scheme = ContentResolver.SCHEME_FILE, size = 10).rejection(),
                name,
            )
        }
        assertEquals(SharedMapFileRejection.NOT_CONTENT_URI, shared("route.kml", scheme = null).rejection())
    }

    @Test
    fun `a file reported over the cap is refused before it is read`() {
        assertEquals(SharedMapFileRejection.TOO_LARGE, shared("route.kml", size = 101).rejection(maxBytes = 100))
        assertNull(shared("route.kml", size = 100).rejection(maxBytes = 100))
        assertNull(shared("route.kml", size = 0).rejection(maxBytes = 100))
    }

    @Test
    fun `the default cap is the named limit in decimal megabytes`() {
        assertNull(shared("route.kml", size = MAX_SHARED_MAP_FILE_MB * 1_000_000L).rejection())
        assertEquals(
            SharedMapFileRejection.TOO_LARGE,
            shared("route.kml", size = MAX_SHARED_MAP_FILE_MB * 1_000_000L + 1).rejection(),
        )
    }

    @Test
    fun `the default cap never exceeds what the KMZ reader will inflate`() {
        assertTrue(MAX_SHARED_MAP_FILE_BYTES <= MAX_KMZ_INFLATED_BYTES)
    }

    @Test
    fun `a file of unknown size is left to the capped read`() {
        assertNull(shared("route.kml", size = null).rejection(maxBytes = 100))
    }

    @Test
    fun `a read that runs past the cap returns nothing`() {
        assertNull(ByteArrayInputStream(ByteArray(DEFAULT_BUFFER_SIZE * 3 + 1)).readAtMost(DEFAULT_BUFFER_SIZE * 3L))
        assertNull(ByteArrayInputStream(ByteArray(101)).readAtMost(100))
    }

    @Test
    fun `a read at the cap returns every byte`() {
        val bytes = ByteArray(DEFAULT_BUFFER_SIZE * 2 + 7) { it.toByte() }
        assertContentEquals(bytes, ByteArrayInputStream(bytes).readAtMost(bytes.size.toLong()))
        assertContentEquals(ByteArray(0), ByteArrayInputStream(ByteArray(0)).readAtMost(100))
    }

    @Test
    fun `the provider's name size and type are what the check sees`() {
        val provider =
            FakeSource(displayName = "Ridge Trail.kml", size = 42L, mimeType = "application/vnd.google-earth.kml+xml")

        assertEquals(
            SharedMapFile(
                scheme = ContentResolver.SCHEME_CONTENT,
                displayName = "Ridge Trail.kml",
                mimeType = "application/vnd.google-earth.kml+xml",
                size = 42L,
            ),
            provider.sharedMapFile(),
        )
    }

    @Test
    fun `a provider with no name or size falls back to the last path segment`() {
        val provider = FakeSource(mimeType = "application/geo+json")

        val shared = assertNotNull(provider.sharedMapFile())

        assertEquals("shared-layer", shared.displayName)
        assertNull(shared.size)
        assertEquals("geo+json", shared.extensionOrMime)
    }

    @Test
    fun `a provider that throws on the metadata query is refused unopened`() {
        val provider = FakeSource(mimeType = "application/geo+json", refuse = true)

        assertEquals(SharedMapFileLoad.Refused(SharedMapFileRejection.UNREADABLE), provider.loadSharedMapFile())
        assertEquals(0, provider.opens)
    }

    @Test
    fun `a file uri is not queried`() {
        val provider = FakeSource(scheme = ContentResolver.SCHEME_FILE, fallbackName = "meshtastic.db", refuse = true)

        assertEquals(SharedMapFile(ContentResolver.SCHEME_FILE, "meshtastic.db", null, null), provider.sharedMapFile())
    }

    @Test
    fun `a map file of unknown size is read whole up to the cap and refused past it`() {
        val bytes = """{"type":"FeatureCollection","features":[]}""".encodeToByteArray()
        val provider = FakeSource(displayName = "layer.geojson", content = bytes)

        val loaded = assertIs<SharedMapFileLoad.Loaded>(provider.loadSharedMapFile(maxBytes = bytes.size.toLong()))
        assertContentEquals(bytes, loaded.bytes)
        assertEquals("layer.geojson", loaded.file.displayName)
        assertEquals(
            SharedMapFileLoad.Refused(SharedMapFileRejection.TOO_LARGE),
            provider.loadSharedMapFile(maxBytes = bytes.size - 1L),
        )
    }

    @Test
    fun `a file the metadata refuses is never opened`() {
        val photo = FakeSource(displayName = "photo.jpg", content = ByteArray(1))
        assertEquals(SharedMapFileLoad.Refused(SharedMapFileRejection.UNSUPPORTED_TYPE), photo.loadSharedMapFile())

        val oversized = FakeSource(displayName = "route.kml", size = 101L, content = ByteArray(1))
        assertEquals(
            SharedMapFileLoad.Refused(SharedMapFileRejection.TOO_LARGE),
            oversized.loadSharedMapFile(maxBytes = 100),
        )

        assertEquals(0, photo.opens + oversized.opens)
    }

    @Test
    fun `a provider that throws on open is refused instead of crashing`() {
        listOf(SecurityException("no grant"), IllegalStateException("provider bug")).forEach { error ->
            val provider = FakeSource(displayName = "route.kml", openError = error)

            assertEquals(
                SharedMapFileLoad.Refused(SharedMapFileRejection.UNREADABLE),
                provider.loadSharedMapFile(),
                error.toString(),
            )
        }
    }

    @Test
    fun `a file uri is refused without being opened`() {
        val provider =
            FakeSource(scheme = ContentResolver.SCHEME_FILE, fallbackName = "route.kml", content = ByteArray(1))

        assertEquals(SharedMapFileLoad.Refused(SharedMapFileRejection.NOT_CONTENT_URI), provider.loadSharedMapFile())
        assertEquals(0, provider.opens)
    }

    private class FakeSource(
        override val scheme: String? = ContentResolver.SCHEME_CONTENT,
        override val fallbackName: String = "shared-layer",
        private val displayName: String? = null,
        private val size: Long? = null,
        private val mimeType: String? = null,
        private val content: ByteArray? = null,
        private val refuse: Boolean = false,
        private val openError: RuntimeException? = null,
    ) : SharedMapFileSource {
        var opens = 0

        override fun mimeType(): String? = mimeType

        override fun nameAndSize(): Pair<String?, Long?>? {
            if (refuse) throw SecurityException("no grant")
            return displayName to size
        }

        override fun open(): InputStream? {
            opens++
            openError?.let { throw it }
            return content?.inputStream()
        }
    }
}
