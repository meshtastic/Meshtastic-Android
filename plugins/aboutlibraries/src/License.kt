// SPDX-License-Identifier: Apache-2.0
// Adapted from mikepenz/AboutLibraries 15.3.0 (Copyright Mike Penz); see THIRD_PARTY.md.
package org.meshtastic.toolchain.aboutlibraries

import java.security.MessageDigest

/** One license; [hash] is the key it has in the output's `licenses` map. */
class License(var name: String, var url: String?, var year: String? = null, var content: String? = null) {
    var internalHash: String? = null

    var spdxId: String? = null
        get() = field ?: resolveLicenseId(name, url)?.also { field = it }
        set(value) {
            if (value != "NOASSERTION") field = value
        }

    val hash: String
        get() = internalHash ?: md5("$name,$url,$year,$spdxId,$content")

    // The Gradle plugin keys a POM license by name and url only.
    override fun equals(other: Any?) = other is License && name == other.name && url == other.url

    override fun hashCode() = 31 * name.hashCode() + url.hashCode()

    /** Fields of [with] that are set replace this license's; the config directory's texts take this path. */
    fun merge(with: License) {
        with.name.takeIf { it.isNotBlank() }?.let { name = it }
        with.url?.takeIf { it.isNotBlank() }?.let { url = it }
        with.year?.takeIf { it.isNotBlank() }?.let { year = it }
        with.content?.takeIf { it.isNotBlank() }?.let { content = it }
    }
}

private fun resolveLicenseId(name: String, url: String?): String? =
    SpdxLicense.entries.firstOrNull { it.matches(name, url) }?.id

private fun SpdxLicense.matches(name: String, url: String?): Boolean {
    val names = id.equals(name, true) || this.name.equals(name, true) || fullName.equals(name, true)
    return names || customMatcher?.invoke(name, url) == true
}

private fun md5(s: String): String =
    MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
