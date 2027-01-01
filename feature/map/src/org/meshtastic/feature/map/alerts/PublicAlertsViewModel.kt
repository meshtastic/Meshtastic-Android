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
package org.meshtastic.feature.map.alerts

import androidx.lifecycle.ViewModel
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.alert.AlertGroup
import org.meshtastic.core.model.alert.AlertSender
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.repository.AlertSenderRequest
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.PublicAlertRepository
import org.meshtastic.core.ui.viewmodel.stateInWhileSubscribed

/** A sender's names as the node database has them. [shortName] is empty for a node the radio does not know. */
data class AlertSenderName(val longName: String, val shortName: String)

/** The name for [nodeNum], or its `!id` when no node in the database has it. */
fun Map<Int, AlertSenderName>.nameOf(nodeNum: Int): AlertSenderName =
    this[nodeNum] ?: AlertSenderName(NodeAddress.numToDefaultId(nodeNum), "")

/** Public alerts, the senders waiting for a decision, and the user's decisions about them. */
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
@Inject
class PublicAlertsViewModel(private val repository: PublicAlertRepository, nodeRepository: NodeRepository) :
    ViewModel() {

    val alerts: StateFlow<List<AlertGroup>> = repository.alerts

    val requests: StateFlow<List<AlertSenderRequest>> = repository.requests

    val senders: StateFlow<List<AlertSender>> = repository.senders

    /** Whether any node has sent alerts, so the map offers the alerts screen only to someone who has a use for it. */
    val hasSenders: StateFlow<Boolean> =
        combine(repository.senders, repository.requests) { decided, waiting ->
            decided.isNotEmpty() || waiting.isNotEmpty()
        }
            .stateInWhileSubscribed(initialValue = false)

    /** Names for every sender in [senders] or [requests], so a sender's copies can be named too. */
    val senderNames: StateFlow<Map<Int, AlertSenderName>> =
        combine(nodeRepository.nodeDBbyNum, repository.senders, repository.requests) { known, accepted, waiting ->
            val nodeNums = accepted.map { it.nodeNum } + waiting.map { it.sender.nodeNum }
            nodeNums.distinct().associateWith { num ->
                val node = known[num]
                AlertSenderName(
                    longName =
                    node?.effectiveLongName?.takeIf { it.isNotBlank() } ?: NodeAddress.numToDefaultId(num),
                    shortName = node?.user?.short_name.orEmpty(),
                )
            }
        }
            .stateInWhileSubscribed(initialValue = emptyMap())

    fun accept(nodeNum: Int, allowUnverifiedEmergency: Boolean) = repository.accept(nodeNum, allowUnverifiedEmergency)

    fun ignore(nodeNum: Int) = repository.ignore(nodeNum)

    fun forget(nodeNum: Int) = repository.forget(nodeNum)

    fun setAllowUnverifiedEmergency(nodeNum: Int, allowed: Boolean) =
        repository.setAllowUnverifiedEmergency(nodeNum, allowed)
}
