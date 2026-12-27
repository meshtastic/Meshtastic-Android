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
package org.meshtastic.core.repository

/**
 * Whether the radio service has prepared the selected radio's link for admission.
 *
 * Admission stays closed while startup is preparing the selected radio and after that preparation fails. The startup or
 * explicit switch owner opens it only after database activation, cached-node loading, and any pending disconnect drain
 * have completed, so a direct Connect retry cannot open a link early or queue itself for later.
 */
sealed interface LinkAdmissionState {
    /** The service has stopped. A retained selection can request a new startup, not a direct link open. */
    data object Stopped : LinkAdmissionState

    /**
     * Preparing [address]; no link may open until preparation completes. [startupGeneration] identifies the startup
     * that claimed preparation, so a completion or failure CAS matches only that startup's own claim and cannot win
     * against the identical-address claim a stop/start replacement wrote; generic pending markers keep the default.
     */
    data class Pending(val address: String?, val startupGeneration: Long = 0L) : LinkAdmissionState

    /** Preparation completed for [address]; the service may admit its link. */
    data class Ready(val address: String) : LinkAdmissionState

    /** Preparation failed for [address]; admission stays closed until a new activation succeeds. */
    data class Failed(val address: String?) : LinkAdmissionState
}

/** True only when link admission has completed for [address]. */
fun LinkAdmissionState.isReadyFor(address: String?): Boolean =
    address != null && this is LinkAdmissionState.Ready && this.address == address
