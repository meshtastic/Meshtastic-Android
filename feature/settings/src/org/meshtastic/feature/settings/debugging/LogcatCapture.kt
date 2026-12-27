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
package org.meshtastic.feature.settings.debugging

/**
 * One finished app-log capture as the viewer holds it: what happened ([status]), the entries it collected ([entries]),
 * and the exact text an export of this capture carries ([exportText]). Both views come from a single classification of
 * the capture result, so the entries listed on screen are always the entries behind the text the export file carries,
 * and the export never diverges from what the viewer shows.
 */
internal data class LogcatCapture(val status: LogcatCaptureStatus, val entries: String, val exportText: String) {

    /**
     * The entries as the viewer renders them: sanitised exactly like the export — sensitive keys redacted, raw payload
     * bytes suppressed, a cut rendering to its line's end — so the lines on screen, and anything a selection copies
     * from them, stay inside what the exported file carries. The English export markers stay out: they live in
     * [exportText] alone, and the viewer names the status in the user's language instead.
     */
    val displayText: String
        get() = sanitizeForExport(entries)

    companion object {
        /**
         * A capture with nothing to explain: its entries list as they are and export verbatim. The platforms without a
         * system logcat surface their in-memory log buffer this way.
         */
        internal fun plain(entries: String): LogcatCapture = LogcatCapture(LogcatCaptureStatus.Plain, entries, entries)
    }
}
