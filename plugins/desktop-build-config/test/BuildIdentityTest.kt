package org.meshtastic.toolchain.desktop

import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BuildIdentityTest {
    private fun env(label: String? = "2.8.6", code: String? = "29323487", channel: String? = "release") =
        listOfNotNull(
            label?.let { "MESHTASTIC_BUILD_LABEL" to it },
            code?.let { "MESHTASTIC_BUILD_CODE" to it },
            channel?.let { "MESHTASTIC_BUILD_CHANNEL" to it },
        ).toMap()

    @Test
    fun noVariablesIsALocalBuild() = assertNull(buildIdentity(emptyMap()))

    @Test
    fun releaseAndSnapshotChannelsAreNotDebug() {
        assertFalse(buildIdentity(env(channel = "release"))!!.isDebug)
        assertFalse(buildIdentity(env(channel = "SNAPSHOT"))!!.isDebug)
    }

    @Test
    fun devChannelIsDebug() = assertTrue(buildIdentity(env(channel = "dev"))!!.isDebug)

    @Test
    fun aPartialSetFailsInsteadOfBuildingADebugRelease() {
        assertFailsWith<IllegalStateException> { buildIdentity(env(channel = null)) }
        assertFailsWith<IllegalStateException> { buildIdentity(env(label = null, code = null)) }
    }

    @Test
    fun anUnknownChannelOrBadCodeFails() {
        assertFailsWith<IllegalArgumentException> { buildIdentity(env(channel = "prod")) }
        assertFailsWith<IllegalArgumentException> { buildIdentity(env(code = "0")) }
    }
}
