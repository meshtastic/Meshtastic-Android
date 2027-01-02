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
package org.meshtastic.core.service

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import androidx.core.app.Person
import androidx.core.content.LocusIdCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.net.toUri
import org.meshtastic.core.navigation.NotificationDeepLinks

/** A long-lived conversation shortcut; a null [rank] leaves ranking to the platform. */
internal data class ShortcutSpec(val id: String, val label: String, val rank: Int?, val person: PersonSpec)

/** The platform's dynamic shortcut list, which [ConversationShortcutPublisher] reads and writes. */
internal interface ShortcutSink {
    fun maxShortcuts(): Int

    fun dynamicIds(): List<String>

    fun remove(ids: List<String>)

    /** Throws [IllegalArgumentException] or [IllegalStateException] for a shortcut the platform rejects. */
    fun push(spec: ShortcutSpec)
}

internal class AndroidShortcutSink(private val context: Context) : ShortcutSink {
    override fun maxShortcuts(): Int = ShortcutManagerCompat.getMaxShortcutCountPerActivity(context)

    override fun dynamicIds(): List<String> = ShortcutManagerCompat.getDynamicShortcuts(context).map { it.id }

    override fun remove(ids: List<String>) = ShortcutManagerCompat.removeDynamicShortcuts(context, ids)

    override fun push(spec: ShortcutSpec) {
        val icon = spec.person.avatar?.createIcon()
        val person =
            Person.Builder()
                .setName(spec.person.name)
                .setKey(spec.person.key)
                .setImportant(spec.person.important)
                .apply { icon?.let { setIcon(it) } }
                .build()
        val intent =
            Intent(Intent.ACTION_VIEW, NotificationDeepLinks.uri(NotificationDeepLinks.conversation(spec.id)).toUri())
                .apply {
                    setPackage(context.packageName)
                }
        val shortcut =
            ShortcutInfoCompat.Builder(context, spec.id)
                .setShortLabel(spec.label)
                .setLongLabel(spec.label)
                .apply { spec.rank?.let { setRank(it) } }
                .setLocusId(LocusIdCompat(spec.id))
                .setPerson(person)
                .setLongLived(true)
                .setCategories(setOf(ShortcutInfo.SHORTCUT_CATEGORY_CONVERSATION))
                .setIntent(intent)
                .apply { icon?.let { setIcon(it) } }
                .build()
        ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
    }
}
