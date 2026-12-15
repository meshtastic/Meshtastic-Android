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
package org.meshtastic.app

import org.meshtastic.app.manifest.MergedManifest
import org.meshtastic.app.manifest.queryServices
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Pins that the merged google-flavor manifest declares no Android Auto support. Play puts every track through the car
 * quality review on the `com.google.android.gms.car.application` entry alone, and it does not accept Meshtastic in an
 * Auto category, so any declaration gets the update rejected.
 */
class AndroidAutoManifestTest {

    private val manifest = MergedManifest.load()

    @Test
    fun `the app declares no Android Auto support`() {
        assertFalse(
            manifest.applicationMetaData.containsKey(CAR_APPLICATION),
            "$CAR_APPLICATION puts the app in Auto review",
        )
    }

    @Test
    fun `no Android for Cars App Library service is declared`() {
        val carAppServices = manifest.queryServices(CAR_APP_SERVICE)
        assertTrue(carAppServices.isEmpty(), "a car app service puts the app in Auto review")
    }

    @Test
    fun `the conversation action service is declared and not exported`() {
        val service = assertNotNull(manifest.service("org.meshtastic.core.service.ConversationActionService"))
        assertFalse(service.exported, "only our own notification actions may start it")
    }

    private companion object {
        const val CAR_APPLICATION = "com.google.android.gms.car.application"
        const val CAR_APP_SERVICE = "androidx.car.app.CarAppService"
    }
}
