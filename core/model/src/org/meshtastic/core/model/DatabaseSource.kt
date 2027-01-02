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
package org.meshtastic.core.model

import kotlin.uuid.Uuid

/**
 * Opaque, ephemeral token identifying exactly one loaded database instance.
 *
 * Every loaded database carries its own token, so tokens compare by identity: two databases never share one, a re-open
 * of the same file mints a fresh one, and nothing about it survives the process that minted it. Row uuids are only
 * unique within one database, so paged message rows carry the token of the database that supplied them and selection
 * and delete actions are admitted only against that token. The token is deliberately not persistable or saveable,
 * carries no reference to the database it stands for, and is never a value to display or store.
 *
 * [sameStorageKey] is a separate opaque grouping key that may follow a legitimate pool reopen of the same backing
 * storage incarnation: pending composer state and timeout writes armed on one pool stay bound to that storage. Reopened
 * pools mint a fresh [DatabaseSource] so row and row-target admission stays reference-bound to the current handle,
 * while deriving the same [sameStorageKey] from the storage identity. Standalone sources (the zero-argument
 * constructor) get a fresh key unrelated to every other standalone source. The key is not a row identity and is never
 * persisted, displayed, or logged.
 */
class DatabaseSource(
    /** Opaque key shared only by loaded instances over the same backing storage incarnation; never a file name. */
    val sameStorageKey: String = "source:${Uuid.random()}",
)
