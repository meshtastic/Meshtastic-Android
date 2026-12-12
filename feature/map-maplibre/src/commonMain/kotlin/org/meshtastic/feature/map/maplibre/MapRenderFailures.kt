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
package org.meshtastic.feature.map.maplibre

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.maplibre.compose.logging.MapLogLevel

/**
 * The error that stopped the desktop map surface, if one did.
 *
 * maplibre-compose catches a surface failure, logs it and draws nothing, leaving a blank map under the chrome. Its log
 * is the only place the error surfaces, so [KermitMapLogger] feeds it here and the map shows it instead of the blank.
 */
internal object MapRenderFailures {
    private val failure = MutableStateFlow<Throwable?>(null)

    val latest: StateFlow<Throwable?> = failure.asStateFlow()

    fun report(error: Throwable) {
        failure.value = error
    }

    fun clear() {
        failure.value = null
    }
}

/** Matches the record `MlnFfiSurfaceController.fail()` logs; "Map surface failed to close" is a teardown, not this. */
internal fun isMapSurfaceFailure(level: MapLogLevel, message: String): Boolean =
    level == MapLogLevel.Error && message == MAP_SURFACE_FAILED

internal const val MAP_SURFACE_FAILED = "Map surface failed"

/** The desktop host's three measured ways to fail, told apart by maplibre-compose's own error text. */
internal enum class MapRenderFailureCause {
    /** Compose is not drawing with Direct3D 12, which the Windows map host requires. */
    NotDirect3D,

    /** No Vulkan device matches the adapter Compose draws with, or none can import its texture. */
    NoMatchingVulkanDevice,

    /** A matching Vulkan device exists but has no memory type for the imported texture. */
    VulkanImportUnsupported,

    Other,
}

internal fun mapRenderFailureCause(error: Throwable): MapRenderFailureCause {
    val messages = generateSequence(error) { it.cause }.take(MAX_CAUSE_DEPTH).mapNotNull { it.message }
    return messages.firstNotNullOfOrNull { message ->
        when {
            DIFFERENT_BACKEND in message -> MapRenderFailureCause.NotDirect3D
            NO_VULKAN_DEVICE in message -> MapRenderFailureCause.NoMatchingVulkanDevice
            NO_VULKAN_MEMORY_TYPE in message -> MapRenderFailureCause.VulkanImportUnsupported
            else -> null
        }
    } ?: MapRenderFailureCause.Other
}

// Fragments of maplibre-compose's messages (SkikoReflection, VulkanDevice, VulkanImage); a reworded one falls to Other.
private const val DIFFERENT_BACKEND = "different backend than the map host assumed"
private const val NO_VULKAN_DEVICE = "No Vulkan device supports"
private const val NO_VULKAN_MEMORY_TYPE = "No compatible Vulkan memory type"
private const val MAX_CAUSE_DEPTH = 8
