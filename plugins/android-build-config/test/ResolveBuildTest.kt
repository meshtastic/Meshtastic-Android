package org.meshtastic.toolchain.android

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ResolveBuildTest {
    private val stamped = "2.8.6 (29323525) fdroid"
    private val debugId = "com.geeksville.mesh.fdroid.debug"

    private fun env(channel: String, label: String = "2.8.6", code: String = "29323525") =
        mapOf("MESHTASTIC_BUILD_LABEL" to label, "MESHTASTIC_BUILD_CODE" to code, "MESHTASTIC_BUILD_CHANNEL" to channel)

    @Test
    fun `a build with no variables is a local debug build`() {
        assertEquals(true, resolveBuild(emptyMap(), "fdroid", 29323525, stamped, debugId))
    }

    @Test
    fun `only the dev channel is debug`() {
        assertEquals(true, resolveBuild(env("dev", "dev", "1"), "fdroid", 29323525, stamped, debugId))
        assertEquals(false, resolveBuild(env("release"), "fdroid", 29323525, stamped, debugId))
        assertEquals(false, resolveBuild(env("snapshot"), "fdroid", 29323525, stamped, debugId))
    }

    @Test
    fun `a build with only some variables set fails instead of shipping as debug`() {
        assertFailsWith<IllegalStateException> {
            resolveBuild(mapOf("MESHTASTIC_BUILD_CHANNEL" to "dev"), "fdroid", 29323525, stamped, debugId)
        }
    }

    @Test
    fun `a release whose module was not stamped for it fails`() {
        assertFailsWith<IllegalStateException> {
            resolveBuild(env("release", code = "29323600"), "fdroid", 29323525, stamped, debugId)
        }
        assertFailsWith<IllegalStateException> { resolveBuild(env("release"), "google", 29323525, stamped, debugId) }
    }

    @Test
    fun `a module stamped with the release id fails without the variables instead of shipping debug`() {
        assertFailsWith<IllegalStateException> { resolveBuild(emptyMap(), "fdroid", 29323525, stamped, "com.geeksville.mesh") }
    }
}
