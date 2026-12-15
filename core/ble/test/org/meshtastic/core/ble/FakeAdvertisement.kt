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
package org.meshtastic.core.ble

import com.juul.kable.Advertisement
import com.juul.kable.Identifier
import com.juul.kable.ManufacturerData
import kotlin.uuid.Uuid

internal class FakeAdvertisement(override val rssi: Int = 0, override val name: String? = null) : Advertisement {
    override val peripheralName: String? = name
    override val identifier: Identifier
        get() = error("identifier is platform-specific and unused by the code under test")

    override val isConnectable: Boolean? = true
    override val txPower: Int? = null
    override val uuids: List<Uuid> = emptyList()
    override val manufacturerData: ManufacturerData? = null

    override fun serviceData(uuid: Uuid): ByteArray? = null

    override fun manufacturerData(companyIdentifierCode: Int): ByteArray? = null
}
