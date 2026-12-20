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
package org.meshtastic.feature.settings.files

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonPrimitive
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.model.util.getChannelUrl
import org.meshtastic.core.model.util.toChannelSet
import org.meshtastic.core.testing.platform.FakeFileService
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceProfile
import org.meshtastic.proto.LocalConfig
import org.meshtastic.proto.LocalModuleConfig
import org.meshtastic.proto.ModuleConfig
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ProfileFilesViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val files = FakeFileService()
    private val radio = FakeRadioConfigRepository()
    private val editor = ProfileFilesViewModel(files, radio)
    private val source = CommonUri.parse("file:///original.cfg")
    private val target = CommonUri.parse("file:///copy.cfg")
    private val profile =
        DeviceProfile.Builder()
            .apply {
                short_name = "Test"
                ringtone = "test:d=4,o=5,b=100:c"
                canned_messages = "One|Two"
                is_licensed = false
                config =
                    LocalConfig.Builder()
                        .apply {
                            lora = Config.LoRaConfig.Builder().apply { hop_limit = 2 }.build()
                        }
                        .build()
                module_config =
                    LocalModuleConfig.Builder()
                        .apply {
                            mqtt = ModuleConfig.MQTTConfig.Builder().apply { enabled = true }.build()
                        }
                        .build()
                channel_url =
                    ChannelSet.Builder()
                        .apply {
                            settings = listOf(ChannelSettings.Builder().apply { name = "Test" }.build())
                            lora_config = config?.lora
                        }
                        .build()
                        .getChannelUrl()
                        .toString()
            }
            .build()

    @BeforeTest
    fun setup() {
        Dispatchers.setMain(dispatcher)
        radio.setDeviceProfile(profile)
    }

    @AfterTest fun tearDown() = Dispatchers.resetMain()

    @Test
    fun importAndEditOnlyWriteOnSave() = runTest(dispatcher) {
        files.write(source) { it.write(profile.encode()) }
        editor.importFile(source)
        assertFalse(editor.draft().dirty)
        assertTrue(editor.edit(editor.field("config", "lora", "hopLimit"), "4"))
        assertEquals("4", editor.field("channelUrl", "loraConfig", "hopLimit").text)
        assertTrue(editor.edit(editor.field("moduleConfig", "mqtt", "enabled"), "false"))
        assertTrue(editor.edit(editor.field("channelUrl", "settings", "0", "name"), "Updated"))
        assertTrue(editor.draft().dirty)
        assertTrue(editor.prepareSave())
        assertEquals(1, files.writes)
        editor.save(target)
        editor.save(target)
        assertEquals(listOf(source, target), files.writtenUris)
        assertContentEquals(profile.encode(), files.readBytes(source))
        val saved = DeviceProfile.ADAPTER.decode(files.readBytes(target))
        assertEquals(4, saved.config?.lora?.hop_limit)
        assertEquals(false, saved.module_config?.mqtt?.enabled)
        val channels = CommonUri.parse(assertNotNull(saved.channel_url)).toChannelSet()
        assertEquals("Updated", channels.settings.single().name)
        assertEquals(saved.config?.lora, channels.lora_config)
        assertEquals(profile.ringtone, saved.ringtone)
        assertEquals(profile.canned_messages, saved.canned_messages)
        assertEquals(false, saved.is_licensed)
        assertFalse(editor.draft().dirty)
    }

    @Test
    fun canceledSaveAndInvalidEditsKeepTheDraft() = runTest(dispatcher) {
        editor.fromDevice()
        val name = editor.field("shortName")
        assertFalse(editor.edit(name, "ééé"))
        assertFalse(editor.edit(editor.field("config", "lora", "hopLimit"), "8"))
        assertFalse(editor.edit(editor.field("config", "device", "role"), "UNKNOWN_ROLE"))
        assertFalse(editor.edit(editor.field("config", "security", "privateKey"), "invalid"))
        assertFalse(editor.draft().dirty)
        assertTrue(editor.edit(name, "AB"))
        assertTrue(editor.prepareSave())
        assertTrue(editor.edit(name, "CD"))
        editor.save(target)
        assertEquals("CD", editor.field("shortName").text)
        editor.close()
        assertEquals(0, files.writes)
    }

    @Test
    fun editingTheChannelLoraViewAlsoUpdatesTheRadioSection() = runTest(dispatcher) {
        editor.fromDevice()
        assertTrue(editor.edit(editor.field("channelUrl", "loraConfig", "hopLimit"), "3"))
        assertEquals("3", editor.field("config", "lora", "hopLimit").text)
        assertTrue(editor.edit(editor.field("channelUrl", "loraConfig", "hopLimit"), "2"))
        assertFalse(editor.draft().dirty)
    }

    @Test
    fun invalidChannelUrlsAndIncompleteChannelsCannotBeExported() = runTest(dispatcher) {
        val invalid = profile.newBuilder().apply { channel_url = "invalid" }.build()
        files.write(source) { it.write(invalid.encode()) }
        editor.importFile(source)
        assertEquals(null, editor.state.value.draft)
        editor.newFile()
        assertTrue(editor.edit(editor.field("channelUrl", "loraConfig", "hopLimit"), "2"))
        assertFalse(editor.prepareSave())
        assertTrue(editor.draft().dirty)
        assertEquals(1, files.writes)
    }

    @Test
    fun failedWriteKeepsTheEditedValues() = runTest(dispatcher) {
        val failing = ProfileFilesViewModel(FakeFileService(writeSucceeds = false), radio)
        failing.fromDevice()
        assertTrue(failing.edit(failing.field("longName"), "Changed"))
        assertTrue(failing.prepareSave())
        failing.save(target)
        assertEquals(ProfileNotice.WRITE_FAILED, failing.state.value.notice)
        assertTrue(failing.draft().dirty)
        assertEquals("Changed", failing.field("longName").text)
    }

    @Test
    fun missingMalformedEmptyAndOversizedFilesAreRejected() = runTest(dispatcher) {
        editor.importFile(source)
        assertEquals(ProfileNotice.READ_FAILED, editor.state.value.notice)
        for (invalid in listOf(byteArrayOf(), byteArrayOf(10, 5, 65), ByteArray(MAX_PROFILE_BYTES + 1))) {
            files.write(source) { it.write(invalid) }
            editor.importFile(source)
            assertEquals(null, editor.state.value.draft)
            assertNotNull(editor.state.value.notice)
        }
        assertEquals(ProfileNotice.TOO_LARGE, editor.state.value.notice)
    }

    @Test
    fun unknownFieldsCannotBeSilentlyLost() = runTest(dispatcher) {
        files.write(source) { it.write(profile.encode()).write(byteArrayOf(120, 1)) }
        editor.importFile(source)
        assertEquals(ProfileNotice.UNSUPPORTED, editor.state.value.notice)
        assertFalse(editor.prepareSave())
    }

    @Test
    fun emptyDraftCannotBeExportedAndNewSectionsAreEditable() = runTest(dispatcher) {
        editor.newFile()
        assertFalse(editor.prepareSave())
        assertTrue(editor.edit(editor.field("config", "device", "role"), "ROUTER"))
        assertEquals(JsonPrimitive("ROUTER"), editor.field("config", "device", "role").value)
        assertTrue(editor.edit(editor.field("config"), null))
        assertFalse(editor.draft().dirty)
        assertEquals(0, files.writes)
    }

    private fun ProfileFilesViewModel.draft() = assertNotNull(state.value.draft)

    private fun ProfileFilesViewModel.field(vararg keys: String): ProfileField =
        keys.fold(ProfileField(value = draft().fields)) { group, key -> group.children().single { it.name == key } }
}
