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
package org.meshtastic.feature.map.layers

import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

/** A browser has no synchronous file system, so imported layers live in memory for the tab's lifetime. */
private val webLayerFileSystem: FileSystem by lazy { FakeFileSystem() }

actual fun mapLayersDirectory(): Path = "/$LAYERS_DIR".toPath()

actual fun mapLayerFileSystem(): FileSystem = webLayerFileSystem

actual fun mapLayersCacheDirectory(): Path = "/cache/kml-geojson".toPath()
