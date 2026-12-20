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

import org.meshtastic.proto.Config
import org.meshtastic.proto.MemberRole
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.Position
import org.meshtastic.proto.RemoteHardwarePinType
import org.meshtastic.proto.Team

/** The proto3 serializers describe enums as strings. Supply the actual choices for device profile fields. */
@Suppress("DEPRECATION")
fun profileEnumValues(serialName: String): List<Enum<*>> = when (serialName.removePrefix("meshtastic.")) {
    "Config.DeviceConfig.Role" -> Config.DeviceConfig.Role.entries

    "Config.DeviceConfig.RebroadcastMode" -> Config.DeviceConfig.RebroadcastMode.entries

    "Config.DeviceConfig.BuzzerMode" -> Config.DeviceConfig.BuzzerMode.entries

    "Config.PositionConfig.GpsMode" -> Config.PositionConfig.GpsMode.entries

    "Config.NetworkConfig.AddressMode" -> Config.NetworkConfig.AddressMode.entries

    "Config.DisplayConfig.DeprecatedGpsCoordinateFormat" ->
        Config.DisplayConfig.DeprecatedGpsCoordinateFormat.entries

    "Config.DisplayConfig.DisplayUnits" -> Config.DisplayConfig.DisplayUnits.entries

    "Config.DisplayConfig.OledType" -> Config.DisplayConfig.OledType.entries

    "Config.DisplayConfig.DisplayMode" -> Config.DisplayConfig.DisplayMode.entries

    "Config.DisplayConfig.CompassOrientation" -> Config.DisplayConfig.CompassOrientation.entries

    "Config.LoRaConfig.RegionCode" -> Config.LoRaConfig.RegionCode.entries

    "Config.LoRaConfig.ModemPreset" -> Config.LoRaConfig.ModemPreset.entries

    "Config.LoRaConfig.FEM_LNA_Mode" -> Config.LoRaConfig.FEM_LNA_Mode.entries

    "Config.BluetoothConfig.PairingMode" -> Config.BluetoothConfig.PairingMode.entries

    "Config.SecurityConfig.PacketSignaturePolicy" -> Config.SecurityConfig.PacketSignaturePolicy.entries

    "ModuleConfig.DetectionSensorConfig.TriggerType" -> ModuleConfig.DetectionSensorConfig.TriggerType.entries

    "ModuleConfig.AudioConfig.Audio_Baud" -> ModuleConfig.AudioConfig.Audio_Baud.entries

    "ModuleConfig.SerialConfig.Serial_Baud" -> ModuleConfig.SerialConfig.Serial_Baud.entries

    "ModuleConfig.SerialConfig.Serial_Mode" -> ModuleConfig.SerialConfig.Serial_Mode.entries

    "ModuleConfig.CannedMessageConfig.InputEventChar" -> ModuleConfig.CannedMessageConfig.InputEventChar.entries

    "Team" -> Team.entries

    "MemberRole" -> MemberRole.entries

    "RemoteHardwarePinType" -> RemoteHardwarePinType.entries

    "Position.LocSource" -> Position.LocSource.entries

    "Position.AltSource" -> Position.AltSource.entries

    else -> emptyList()
}
