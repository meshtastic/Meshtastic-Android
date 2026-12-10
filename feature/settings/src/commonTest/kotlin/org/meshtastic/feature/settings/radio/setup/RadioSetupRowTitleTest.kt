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
package org.meshtastic.feature.settings.radio.setup

import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.radio_setup_edit_title
import org.meshtastic.core.resources.radio_setup_title
import org.meshtastic.proto.Config.LoRaConfig.RegionCode
import kotlin.test.Test
import kotlin.test.assertEquals

class RadioSetupRowTitleTest {

    @Test
    fun `a radio with no region is offered setup`() {
        assertEquals(Res.string.radio_setup_title, radioSetupRowTitle(RegionCode.UNSET))
    }

    @Test
    fun `a radio whose LoRa config has not arrived is offered setup`() {
        assertEquals(Res.string.radio_setup_title, radioSetupRowTitle(null))
    }

    @Test
    fun `a radio with a region is offered its settings to edit`() {
        assertEquals(Res.string.radio_setup_edit_title, radioSetupRowTitle(RegionCode.US))
    }
}
