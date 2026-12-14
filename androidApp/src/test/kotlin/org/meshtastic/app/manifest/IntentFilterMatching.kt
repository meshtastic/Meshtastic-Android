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
package org.meshtastic.app.manifest

/**
 * The part of Android's intent resolution that `PackageManager.queryIntentServices` applies without data: the action
 * and category tests, and the rule that a data-less intent fails a filter that declares `<data>`. The data test itself
 * is not implemented, so a query cannot carry a URI or MIME type.
 *
 * https://developer.android.com/guide/components/intents-filters#Resolution
 */
fun MergedManifest.queryServices(action: String?, categories: Set<String> = emptySet()): List<ManifestComponent> =
    components.filter { component ->
        component.kind == ComponentKind.SERVICE &&
            component.enabled &&
            component.intentFilters.any { it.matches(action, categories) }
    }

fun ManifestIntentFilter.matches(action: String?, categories: Set<String>): Boolean {
    val actionPasses = if (action == null) actions.isNotEmpty() else action in actions
    val categoriesPass = this.categories.containsAll(categories)
    return actionPasses && categoriesPass && !hasData
}
