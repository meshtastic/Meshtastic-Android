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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.repository.FileService
import org.meshtastic.core.repository.RadioConfigRepository

private const val PROFILE_TIMEOUT_MS = 10_000L

internal enum class ProfileNotice {
    READ_FAILED,
    TOO_LARGE,
    INVALID,
    UNSUPPORTED,
    UNAVAILABLE,
    PICKER_FAILED,
    WRITE_FAILED,
    SAVED,
}

internal class ProfileDraft(
    val document: ProfileDocument,
    val fields: JsonObject = document.initial,
    val saved: JsonObject = document.initial,
) {
    val dirty
        get() = fields != saved

    fun edit(field: ProfileField, value: JsonElement?): ProfileDraft {
        val updated = fields.changed(field.path, value)
        // Reject values the generated model cannot represent before dismissing the field dialog.
        document.profile(updated)
        return ProfileDraft(document, updated, saved)
    }
}

internal data class ProfileState(
    val draft: ProfileDraft? = null,
    val busy: Boolean = false,
    val notice: ProfileNotice? = null,
)

/**
 * Holds one draft in memory, outside saved instance state. [prepareSave] validates and encodes JSON. Only [save] writes
 * it, after the picker returns a destination. Editing invalidates any pending export.
 */
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
class ProfileFilesViewModel(private val files: FileService, private val radio: RadioConfigRepository) : ViewModel() {
    private val mutableState = MutableStateFlow(ProfileState())
    internal val state = mutableState.asStateFlow()
    private var pendingExport: ByteArray? = null

    internal fun newFile() {
        if (!state.value.busy && state.value.draft == null) {
            mutableState.value = ProfileState(ProfileDraft(ProfileDocument.empty()))
        }
    }

    internal fun importFile(uri: CommonUri) = load {
        var bytes: ByteArray? = null
        val limit = MAX_JSON_BYTES + 1L
        val read =
            files.readAtMost(uri, limit) { source ->
                if (!source.request(limit)) bytes = source.readByteArray()
            }
        val data = bytes
        when {
            !read -> ProfileState(notice = ProfileNotice.READ_FAILED)
            data == null -> ProfileState(notice = ProfileNotice.TOO_LARGE)
            else -> open { ProfileDocument.read(data) }
        }
    }

    internal fun fromDevice() = load {
        val profile =
            withTimeoutOrNull(PROFILE_TIMEOUT_MS) {
                radio.deviceProfileFlow.first {
                    it.long_name != null ||
                        it.short_name != null ||
                        it.config?.device != null ||
                        it.config?.lora != null
                }
            }
        if (profile == null) {
            ProfileState(notice = ProfileNotice.UNAVAILABLE)
        } else {
            open { ProfileDocument.open(profile) }
        }
    }

    private fun open(document: () -> ProfileDocument): ProfileState = try {
        ProfileState(draft = ProfileDraft(document()))
    } catch (_: ProfileTooLargeException) {
        ProfileState(notice = ProfileNotice.TOO_LARGE)
    } catch (_: IllegalStateException) {
        ProfileState(notice = ProfileNotice.UNSUPPORTED)
    }

    private fun load(block: suspend () -> ProfileState) {
        if (state.value.busy || state.value.draft != null) return
        mutableState.value = ProfileState(busy = true)
        viewModelScope.launch {
            mutableState.value = safeCatching { block() }.getOrElse { ProfileState(notice = ProfileNotice.INVALID) }
        }
    }

    internal fun close() {
        if (state.value.busy) return
        pendingExport = null
        mutableState.value = ProfileState()
    }

    internal fun edit(field: ProfileField, input: String?): Boolean {
        val current = state.value.draft ?: return false
        return !state.value.busy &&
            safeCatching {
                val value = input?.let { field.validatedValue(it) }
                val updated = current.edit(field, value)
                pendingExport = null
                mutableState.value = ProfileState(draft = updated)
            }
                .isSuccess
    }

    internal fun prepareSave(): Boolean {
        val current = state.value.takeUnless { it.busy }?.draft ?: return false
        val result = safeCatching { current.document.encode(current.fields) }
        pendingExport = result.getOrNull()
        val notice =
            when (result.exceptionOrNull()) {
                null -> null
                is ProfileTooLargeException -> ProfileNotice.TOO_LARGE
                else -> ProfileNotice.INVALID
            }
        mutableState.value = ProfileState(current, notice = notice)
        return pendingExport != null
    }

    internal fun pickerFailed() {
        pendingExport = null
        mutableState.value = state.value.copy(notice = ProfileNotice.PICKER_FAILED)
    }

    internal fun save(uri: CommonUri) {
        val bytes = pendingExport ?: return
        pendingExport = null
        val current = state.value.draft ?: return
        mutableState.value = ProfileState(current, busy = true)
        viewModelScope.launch {
            val success = safeCatching { files.write(uri) { it.write(bytes) } }.getOrDefault(false)
            mutableState.value =
                if (success) {
                    ProfileState(
                        ProfileDraft(current.document, current.fields, current.fields),
                        notice = ProfileNotice.SAVED,
                    )
                } else {
                    ProfileState(current, notice = ProfileNotice.WRITE_FAILED)
                }
        }
    }
}
