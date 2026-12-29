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
package org.meshtastic.core.model.alert

import okio.ByteString.Companion.decodeHex

/** Packets captured from a TEST relay (samples.hex, frames 002, 004, 007, 010, 003 and 012). */
internal const val TORNADO_TEST =
    "0a6d0dbcbf791810f081acd90618032a03544f52320453414d45380145f0002b6b488c15500158026205f8352403236a068b9a01142c13720453414d457a063034303033318201115445535420436f6d616e6368652c204f4b980101a00101aa010454455354b50101000000b80101"

internal const val TORNADO_UPDATE =
    "0a670dbcbf791810c886acd90618032a03544f52320453414d45380145f0002b6b488c15500158026205fe352403236a06f39901142c13720453414d457a063034303033318201115445535420436f6d616e6368652c204f4b980101a00101aa010454455354b80101"

internal const val THUNDERSTORM_TEST =
    "0a7d0d1cf6ae9510c087acd90618032a03535652320453414d45380245c0032b6b48900d500158026205cc35180b1b6a06fd9901142813720453414d457a063034303033317a063034303033338201195445535420436f6d616e6368653b20436f74746f6e2c204f4b980101a00101aa010454455354b50106000000b80101"

internal const val TORNADO_CANCEL =
    "0a3a0dbcbf791810a08bacd906180320012a03544f52320453414d45380145f0002b6b488c15980101a00101aa010454455354b50109000000b80101"

internal const val RADAR_MAP_LAYER =
    "128f0115b4002b6b18880e2a04bcbf7918355fc7bb143d30dd2dc545508772c54a6507cede8b02a7c4290a00004004200000f80374432bc7a15245d4655199b441cd480d8ba450d1347b29caa8cbaab0293d1242ee0a0048db48729b0420895210880ab514a229a333b3e16a0e4da5680a1549c14611eba04dca28eb9a61d98455d64565b19703520953594e544845544943"

internal const val RADAR_AREA_ONLY = "1214158c0a2b6b352e2691143df00437c54510af7bc5"

internal fun decoded(hex: String): PublicAlert = decodePublicAlert(hex.decodeHex())!!
