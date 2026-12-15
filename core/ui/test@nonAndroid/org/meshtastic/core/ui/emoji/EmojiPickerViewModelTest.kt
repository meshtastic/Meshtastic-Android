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
package org.meshtastic.core.ui.emoji

import org.meshtastic.core.testing.prefs.FakeCustomEmojiPrefs
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class EmojiPickerViewModelTest {

    private lateinit var viewModel: EmojiPickerViewModel
    private val customEmojiPrefs = FakeCustomEmojiPrefs()
    private val emojiRepository = EmojiRepository()

    @BeforeTest
    fun setUp() {
        viewModel = EmojiPickerViewModel(customEmojiPrefs, emojiRepository)
    }

    @Test
    fun testInitialization() {
        assertNotNull(viewModel)
    }

    @Test
    fun `customEmojiFrequency property delegates to prefs`() {
        customEmojiPrefs.customEmojiFrequency.value = "👍=10"
        assertEquals("👍=10", viewModel.customEmojiFrequency)

        viewModel.customEmojiFrequency = "❤️=5"
        assertEquals("❤️=5", customEmojiPrefs.customEmojiFrequency.value)
    }
}
