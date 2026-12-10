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
package org.meshtastic.core.model.util

import org.meshtastic.proto.AdminMessage
import org.meshtastic.proto.LocalModuleConfig
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.sender

/*
 * Range Test is deprecated in the protobufs since firmware 2.8.0, which compiles the module out. Supported firmware
 * below 2.8 still runs it and its packets are relayed to newer radios, so the app keeps it through the declarations
 * here, the only main-source references to the deprecated symbols. Delete this file and its callers once the minimum
 * supported firmware (MIN_FW_VERSION) reaches 2.8.
 */

/** The portnum Range Test packets arrive on. */
@Suppress("DEPRECATION") // RANGE_TEST_APP: deprecated_since 2.8.0, goes when MIN_FW_VERSION reaches 2.8.
val RANGE_TEST_PORT: PortNum = PortNum.RANGE_TEST_APP

/** The admin config type that requests the Range Test module config. */
@Suppress("DEPRECATION") // RANGETEST_CONFIG: deprecated_since 2.8.0, goes when MIN_FW_VERSION reaches 2.8.
val RANGE_TEST_CONFIG_TYPE: AdminMessage.ModuleConfigType = AdminMessage.ModuleConfigType.RANGETEST_CONFIG

/** Schema metadata of the Range Test `sender` interval. */
@Suppress("DEPRECATION") // RangeTestConfig: deprecated_since 2.8.0, goes when MIN_FW_VERSION reaches 2.8.
val rangeTestSenderMetadata = ModuleConfig.RangeTestConfig.sender

/** The Range Test section this [ModuleConfig] carries, or null when it carries another section. */
@Suppress("DEPRECATION") // ModuleConfig.range_test: deprecated_since 2.8.0, goes when MIN_FW_VERSION reaches 2.8.
val ModuleConfig.rangeTestOrNull
    get() = range_test

/** The stored Range Test config, or the default one when the radio has reported none. */
@Suppress("DEPRECATION") // range_test, RangeTestConfig: deprecated_since 2.8.0, goes when MIN_FW_VERSION reaches 2.8.
fun LocalModuleConfig.rangeTestOrDefault() = range_test ?: ModuleConfig.RangeTestConfig.Builder().build()

/** A [ModuleConfig] carrying [rangeTest] as its section, ready to send to the radio. */
@Suppress("DEPRECATION") // range_test, RangeTestConfig: deprecated_since 2.8.0, goes when MIN_FW_VERSION reaches 2.8.
fun rangeTestModuleConfig(rangeTest: ModuleConfig.RangeTestConfig): ModuleConfig =
    ModuleConfig.Builder().also { wb -> wb.range_test = rangeTest }.build()

/** Takes the Range Test section from [config], or keeps the one in [current] when [config] carries another. */
@Suppress("DEPRECATION") // range_test: deprecated_since 2.8.0, goes when MIN_FW_VERSION reaches 2.8.
fun LocalModuleConfig.Builder.mergeRangeTest(config: ModuleConfig, current: LocalModuleConfig) {
    range_test = config.range_test ?: current.range_test
}
