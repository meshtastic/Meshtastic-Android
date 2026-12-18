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
package org.meshtastic.core.database

import java.io.File
import org.meshtastic.core.common.util.createOwnerOnlyDirectories as commonCreateOwnerOnlyDirectories
import org.meshtastic.core.common.util.desktopDataDir as commonDesktopDataDir
import org.meshtastic.core.common.util.ensureOwnerOnlyFile as commonEnsureOwnerOnlyFile
import org.meshtastic.core.common.util.restrictToOwner as commonRestrictToOwner

/*
 * These live in `core:common` (`org.meshtastic.core.common.util`). The forwarders keep the `core.database` import path
 * working for callers that have not moved yet; new code imports the `core:common` functions.
 */

fun desktopDataDir(): String = commonDesktopDataDir()

fun createOwnerOnlyDirectories(dir: File) = commonCreateOwnerOnlyDirectories(dir)

fun ensureOwnerOnlyFile(file: File) = commonEnsureOwnerOnlyFile(file)

fun restrictToOwner(file: File) = commonRestrictToOwner(file)
