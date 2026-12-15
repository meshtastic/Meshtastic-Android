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
package org.meshtastic.core.common.state

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * Switches a debug build's entry point sets for automation such as the store-screenshot pipeline: Android from a launch
 * through its shell-only automation alias, desktop from its command line. A deep link can never set one, because the
 * checks they relax exist to stop links.
 */
@SingleIn(AppScope::class)
@Inject
class LaunchOptions {
    /** Show the main screen without onboarding, before the persisted "intro completed" flag has loaded. */
    var skipOnboarding: Boolean = false

    /** Apply a `connections` deep link's address without asking the user to confirm it. */
    var skipDeepLinkConfirmation: Boolean = false
}
