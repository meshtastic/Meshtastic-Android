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
package org.meshtastic.core.prefs.alert

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.first
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.meshtastic.core.model.alert.AlertSender
import org.meshtastic.core.model.alert.HeldAlert
import org.meshtastic.core.prefs.di.UiDataStore
import org.meshtastic.core.prefs.store.stringPrefsKey
import org.meshtastic.core.repository.PublicAlertStore

/**
 * Keeps public alert decisions and held alerts as JSON in the UI store. Senders that can't be read are kept under a
 * second key before the next save replaces them, so a format change never silently drops the user's decisions.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class PublicAlertStoreImpl(private val dataStore: UiDataStore) : PublicAlertStore {

    override suspend fun loadSenders(): List<AlertSender> {
        val text = dataStore.data.first()[KEY_SENDERS] ?: return emptyList()
        return decodeOrNull(text, SENDERS_SERIALIZER) ?: keepUnreadable(text)
    }

    override suspend fun saveSenders(senders: List<AlertSender>) {
        val text = JSON.encodeToString(SENDERS_SERIALIZER, senders)
        dataStore.edit { it[KEY_SENDERS] = text }
    }

    override suspend fun loadAlerts(): List<HeldAlert> {
        val text = dataStore.data.first()[KEY_ALERTS] ?: return emptyList()
        return decodeOrNull(text, ALERTS_SERIALIZER) ?: emptyList()
    }

    override suspend fun saveAlerts(alerts: List<HeldAlert>) {
        val text = JSON.encodeToString(ALERTS_SERIALIZER, alerts)
        dataStore.edit { it[KEY_ALERTS] = text }
    }

    /** Keeps the first unreadable copy, so a later failed read can't push out the one that was lost first. */
    private suspend fun keepUnreadable(text: String): List<AlertSender> {
        if (dataStore.data.first()[KEY_UNREADABLE_SENDERS] == null) {
            dataStore.edit { it[KEY_UNREADABLE_SENDERS] = text }
        }
        return emptyList()
    }

    private companion object {
        val JSON = Json { ignoreUnknownKeys = true }
        val SENDERS_SERIALIZER: KSerializer<List<AlertSender>> = ListSerializer(AlertSender.serializer())
        val ALERTS_SERIALIZER: KSerializer<List<HeldAlert>> = ListSerializer(HeldAlert.serializer())

        val KEY_SENDERS = stringPrefsKey("public_alert_senders")
        val KEY_UNREADABLE_SENDERS = stringPrefsKey("public_alert_senders_unreadable")
        val KEY_ALERTS = stringPrefsKey("public_alert_held")

        fun <T> decodeOrNull(text: String, serializer: KSerializer<List<T>>): List<T>? = runCatching {
            JSON.decodeFromString(serializer, text)
        }
            .getOrNull()
    }
}
