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
@file:Suppress("TooManyFunctions")

package org.meshtastic.core.model.util

import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.model.Node
import org.meshtastic.proto.SharedContact
import org.meshtastic.proto.User
import org.meshtastic.sdk.MeshtasticUrl

/**
 * The [SharedContact] to encode for [node].
 *
 * [isOwnContact] marks it manually verified (design#149 point 2): you hold your own radio's key, and a QR shown in
 * person is the in-person exchange. Relaying someone else's contact only passes on what was already recorded, it never
 * asserts verification on their behalf.
 *
 * The key comes from [Node.publicKey] when the user record carries none, and the all-zero [Node.ERROR_BYTE_STRING]
 * mismatch sentinel is never exported as a key.
 */
fun Node.toSharedContact(isOwnContact: Boolean = false): SharedContact {
    val validKey =
        publicKey?.takeIf { it.size == Node.PUBLIC_KEY_SIZE && it != Node.ERROR_BYTE_STRING }
            ?: user.public_key.takeIf { it.size == Node.PUBLIC_KEY_SIZE && it != Node.ERROR_BYTE_STRING }
    val contactUser =
        when {
            validKey != null && user.public_key != validKey ->
                user.newBuilder().also { wb -> wb.public_key = validKey }.build()

            user.public_key == Node.ERROR_BYTE_STRING ->
                user.newBuilder().also { wb -> wb.public_key = ByteString.EMPTY }.build()

            else -> user
        }
    return SharedContact.Builder()
        .also { wb ->
            wb.node_num = num
            wb.user = contactUser
            wb.manually_verified = isOwnContact || manuallyVerified
        }
        .build()
}

/**
 * Return a [SharedContact] that represents the contact encoded by the URL.
 *
 * @throws MalformedMeshtasticUrlException when not recognized as a valid Meshtastic URL
 */
@Throws(MalformedMeshtasticUrlException::class)
fun CommonUri.toSharedContact(): SharedContact = MeshtasticUrl.parseSharedContact(toString()).orThrow()

/** Converts a [SharedContact] to its corresponding URI representation. */
fun SharedContact.getSharedContactUrl(): CommonUri {
    val bytes = SharedContact.ADAPTER.encode(this)
    val enc = bytes.toByteString().base64Url()
    return CommonUri.parse("$CONTACT_URL_PREFIX$enc")
}

/** Compares two [User] objects and returns a string detailing the differences. */
fun compareUsers(oldUser: User, newUser: User): String {
    val changes = mutableListOf<String>()

    if (oldUser.id != newUser.id) changes.add("id: ${oldUser.id} -> ${newUser.id}")
    if (oldUser.long_name != newUser.long_name) changes.add("long_name: ${oldUser.long_name} -> ${newUser.long_name}")
    if (oldUser.short_name != newUser.short_name) {
        changes.add("short_name: ${oldUser.short_name} -> ${newUser.short_name}")
    }
    @Suppress("DEPRECATION")
    if (oldUser.macaddr != newUser.macaddr) {
        changes.add("macaddr: ${oldUser.macaddr.base64String()} -> ${newUser.macaddr.base64String()}")
    }
    if (oldUser.hw_model != newUser.hw_model) changes.add("hw_model: ${oldUser.hw_model} -> ${newUser.hw_model}")
    if (oldUser.is_licensed != newUser.is_licensed) {
        changes.add("is_licensed: ${oldUser.is_licensed} -> ${newUser.is_licensed}")
    }
    if (oldUser.role != newUser.role) changes.add("role: ${oldUser.role} -> ${newUser.role}")
    if (oldUser.public_key != newUser.public_key) {
        changes.add("public_key: ${oldUser.public_key.base64String()} -> ${newUser.public_key.base64String()}")
    }

    return if (changes.isEmpty()) {
        "No changes detected."
    } else {
        "Changes:\n${changes.joinToString("\n")}"
    }
}

/** Converts a [User] object to a string representation of its fields and values. */
fun userFieldsToString(user: User): String {
    val fieldLines = mutableListOf<String>()

    fieldLines.add("id: ${user.id}")
    fieldLines.add("long_name: ${user.long_name}")
    fieldLines.add("short_name: ${user.short_name}")
    @Suppress("DEPRECATION")
    fieldLines.add("macaddr: ${user.macaddr.base64String()}")
    fieldLines.add("hw_model: ${user.hw_model}")
    fieldLines.add("is_licensed: ${user.is_licensed}")
    fieldLines.add("role: ${user.role}")
    fieldLines.add("public_key: ${user.public_key.base64String()}")

    return fieldLines.joinToString("\n")
}

private fun ByteString.base64String(): String = base64()
