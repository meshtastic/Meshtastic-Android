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
package org.meshtastic.feature.messaging

import org.meshtastic.core.model.DatabaseSource

/**
 * Provenance of a pre-owner composer edit the snapshot collector drained and the view model refused. A null
 * [publishedSource] is still a reported refusal — the field had not published a database when it drained — and never
 * proves the edit belongs to the source a later restore publishes.
 */
internal data class RefusedComposerEdit(val publishedSource: DatabaseSource?)

/**
 * Field-side state arbitrated against an incoming stored-draft publication. [fieldSource] is the database source of the
 * field's current owner only when that owner belongs to the same conversation being restored; null otherwise, so text
 * typed for another conversation never forwards into this one.
 */
internal data class ComposerDraftState(
    val text: String,
    val syncedText: String,
    val appliedGeneration: Long?,
    val hasOwnership: Boolean,
    val refusedEdit: RefusedComposerEdit?,
    val viewModelText: String?,
    val fieldSource: DatabaseSource? = null,
)

/** The stored-draft publication the screen reconciles with its field. */
internal data class DraftPublication(
    val source: DatabaseSource,
    val storedText: String,
    val generation: Long,
    val reset: Boolean,
    val prefill: String?,
)

/** How the composer applies one publication to its field and the view model's draft. */
internal sealed interface DraftRestoreDecision {
    /** Install [text] as the owned field content without reporting a user edit. */
    data class Install(val text: String) : DraftRestoreDecision

    /** Keep or reinstall the still-unconsumed navigation [text], adopting it as the owned draft. */
    data class KeepPrefill(val text: String) : DraftRestoreDecision

    /** Keep [text] and report it as a user edit, advancing the draft revision and consuming pending prefill intent. */
    data class ForwardEdit(val text: String) : DraftRestoreDecision

    /** Keep [text] and adopt pre-owner typing refused under the restored source without advancing the revision. */
    data class AdoptRefusedEdit(val text: String) : DraftRestoreDecision

    /** Keep the field text and align ownership to the publication without reporting an edit. */
    data object SyncField : DraftRestoreDecision

    /** Ignore a publication superseded by a later-applied generation. */
    data object Ignore : DraftRestoreDecision
}

/**
 * Decides how the composer field reconciles one published stored draft with its own text, ownership, prefill intent,
 * and pre-owner edit provenance. Kept pure so the adverse orderings — an edit the snapshot collector has not drained, a
 * refused pre-owner edit, a reset frame conflated with a later generation — are decided by the rules production uses
 * rather than by Compose's frame timing.
 */
internal fun decideDraftRestore(field: ComposerDraftState, publication: DraftPublication): DraftRestoreDecision {
    val current = field.text
    val unsyncedEdit = current != field.syncedText
    val generation = publication.generation
    val applied = field.appliedGeneration
    val initialGeneration = applied == null && generation == 0L
    val preOwnerEdit = initialGeneration && unsyncedEdit && !field.hasOwnership
    val prefill = publication.prefill
    val keepPrefill =
        initialGeneration && prefill != null && current == field.syncedText && (current == prefill || current.isEmpty())
    val refusedEdit = field.refusedEdit
    // A refusal is reported provenance: unlike an undrained edit, it may not fall back to the restore's source when
    // its own published source is missing or when another database published the restore.
    val unreportedEdit = preOwnerEdit && refusedEdit == null
    val refusedInitial = preOwnerEdit && refusedEdit?.publishedSource == publication.source
    val modelOwnsInitial =
        initialGeneration && !field.hasOwnership && current != publication.storedText && field.viewModelText == current
    val modelOwnsCurrent = applied == generation && current != publication.storedText && field.viewModelText == current
    // A same-storage reopen advances the view model's generation before the field applies it. An actual pending user
    // edit owned by this conversation for the same backing storage belongs to the reopened database too and must not
    // be replaced by the cleared or delayed publication, while stale synced content and a different storage's or
    // conversation's edit still obey the reset/later-generation install.
    val sameStoragePendingEdit =
        unsyncedEdit && field.hasOwnership && field.fieldSource?.sameStorageKey == publication.source.sameStorageKey
    return when {
        publication.reset ->
            if (sameStoragePendingEdit) {
                DraftRestoreDecision.ForwardEdit(current)
            } else {
                DraftRestoreDecision.Install(publication.storedText)
            }

        keepPrefill -> DraftRestoreDecision.KeepPrefill(current.ifEmpty { prefill.orEmpty() })

        unreportedEdit -> DraftRestoreDecision.ForwardEdit(current)

        refusedInitial -> DraftRestoreDecision.AdoptRefusedEdit(current)

        modelOwnsInitial -> DraftRestoreDecision.SyncField

        applied == null -> DraftRestoreDecision.Install(publication.storedText)

        generation > applied ->
            if (sameStoragePendingEdit) {
                DraftRestoreDecision.ForwardEdit(current)
            } else {
                DraftRestoreDecision.Install(publication.storedText)
            }

        generation < applied -> DraftRestoreDecision.Ignore

        current == publication.storedText -> DraftRestoreDecision.SyncField

        unsyncedEdit -> DraftRestoreDecision.ForwardEdit(current)

        modelOwnsCurrent -> DraftRestoreDecision.SyncField

        else -> DraftRestoreDecision.Install(publication.storedText)
    }
}
