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
package org.meshtastic.feature.xr

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.xr.compose.platform.LocalSession
import androidx.xr.compose.platform.LocalSpatialCapabilities
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.CustomMesh
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.MeshEntity
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.ioDispatcher
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_table_traffic
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialPacketEvent
import org.meshtastic.feature.map.terrain.spatial.SpatialPulse
import org.meshtastic.feature.map.terrain.spatial.SpatialTraffic
import org.meshtastic.feature.map.terrain.spatial.SpatialTrafficScene
import org.meshtastic.feature.map.terrain.spatial.SpatialUnits.NANOS_PER_SECOND
import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.xr.di.rememberXrAccessors

/** A packet the radio heard live, with where its sender and the connected radio stand when they have positions. */
class TableTrafficPacket(
    val event: SpatialPacketEvent,
    val from: LatLon?,
    val connectedNodeNum: Int?,
    val connected: LatLon?,
)

/** Where the table's traffic overlay hears packets; the app hands one to [TableTrafficSource]. */
fun interface TableTrafficFeed {
    /** Each packet as it is heard, from when this is collected. */
    fun packets(): Flow<TableTrafficPacket>
}

/** The feed the traffic overlay reads, set by the app; with none it offers no chip and draws nothing. */
@SingleIn(AppScope::class)
@Inject
class TableTrafficSource {
    val feed = MutableStateFlow<TableTrafficFeed?>(null)
}

/**
 * Pins for the traffic layer: the last place each node was reported, put on the table by [place], null off it, and the
 * [light] of each node that stands as a tower.
 */
internal class TrafficPins(private val light: (Int) -> Vec3? = { null }, private val place: (LatLon) -> Vec3?) :
    SpatialTrafficScene {
    private val coordinates = mutableMapOf<Int, LatLon>()

    /** Keeps the positions [packet] carries. */
    fun take(packet: TableTrafficPacket) {
        packet.from?.let { coordinates[packet.event.from] = it }
        val radio = packet.connectedNodeNum
        val at = packet.connected
        if (radio != null && at != null) coordinates[radio] = at
    }

    override fun pinPosition(nodeNum: Int): Vec3? = coordinates[nodeNum]?.let(place)

    override fun antennaPosition(nodeNum: Int): Vec3? = light(nodeNum)

    override fun baseGlow(nodeNum: Int): Float = 0f
}

/** Picks a frame's cue: where the newest pulse launched since the last frame is, at most once per [gapSeconds]. */
internal class PulseCues(private val gapSeconds: Double = TRAFFIC_CUE_GAP_SECONDS) {
    private var seen = emptySet<Long>()
    private var last: Double? = null

    fun cue(pulses: List<SpatialPulse>, nowSeconds: Double): Vec3? {
        val fresh = pulses.lastOrNull { it.id !in seen }
        seen = pulses.mapTo(HashSet()) { it.id }
        val before = last
        if (fresh == null || (before != null && nowSeconds - before < gapSeconds)) return null
        last = nowSeconds
        return fresh.position
    }
}

/**
 * Packet pulses flying from each sender to the connected radio, with a cue where each sets off, and rings rippling from
 * the light of a tower that was heard.
 */
internal object TableTraffic : TableOverlay {
    @Composable override fun parts(): TableOverlayParts = parts(null)

    @Composable
    override fun parts(input: TableInput?): TableOverlayParts {
        val feed = rememberXrAccessors().tableTrafficSource.feed.collectAsStateWithLifecycle().value
        var shown by rememberSaveable { mutableStateOf(true) }
        return TableOverlayParts(
            chip = {
                if (feed != null) {
                    ToggleChip(stringResource(Res.string.xr_table_traffic), shown) { shown = !shown }
                }
            },
            entities = { stage, ground ->
                if (feed != null && shown) TrafficEntities(feed, stage, ground, input?.nodes.orEmpty())
            },
        )
    }
}

@Composable
private fun TrafficEntities(
    feed: TableTrafficFeed,
    stage: TableStage?,
    ground: Ground?,
    nodes: List<SpatialNodeSnapshot>,
) {
    val session = LocalSession.current ?: return
    // The newest nodes are read as each packet arrives: a node that came or went must not restart the pulses.
    val onTable by rememberUpdatedState(nodes)
    val cacheDir = LocalContext.current.cacheDir
    val audioEnabled by rememberUpdatedState(LocalSpatialCapabilities.current.isSpatialAudioEnabled)
    val ripples = rememberSignalRingPool(session, stage)
    LaunchedEffect(session, stage, ground, feed) {
        val table = stage ?: return@LaunchedEffect
        val land = ground ?: return@LaunchedEffect
        val dots = TrafficDots.create(session, table)
        var shared: SpatialAudioEngine? = null
        try {
            val engine = SessionAudio.acquire(session, cacheDir, ioDispatcher).also { shared = it }
            val light = { nodeNum: Int -> towerLight(onTable, nodeNum, land.geometry, land.circle) }
            val tint = { nodeNum: Int -> light(nodeNum)?.tint }
            val pins =
                TrafficPins(light = { light(it)?.at }) {
                    if (land.circle.contains(it)) land.geometry.surfacePosition(it, PULSE_LIFT) else null
                }
            val traffic = SpatialTraffic(pins)
            val cues = PulseCues()
            var clock = 0.0
            var last = 0L
            coroutineScope {
                launch {
                    feed.packets().collect {
                        pins.take(it)
                        traffic.connectedNodeNum = it.connectedNodeNum
                        traffic.handle(it.event, clock)
                    }
                }
                while (!table.isGone) {
                    withFrameNanos { now ->
                        clock += if (last == 0L) 0.0 else (now - last) / NANOS_PER_SECOND
                        last = now
                        val frame = traffic.step(clock)
                        if (!table.isGone) {
                            dots.show(frame.pulses)
                            ripples.rings?.show(frame.ringBursts, tint)
                            cues.cue(frame.pulses, clock)?.let {
                                engine.play(SpatialCue.NodeHeard, dots.cueAt(it), audioEnabled)
                            }
                        }
                    }
                }
            }
        } finally {
            shared?.let(SessionAudio::release)
            dots.close()
            // The rings outlive this ground: left on, they would hang over the bare table until the next one.
            if (!table.isGone) ripples.rings?.show(emptyList()) { null }
        }
    }
}

/** A pool of [SpatialTraffic.MAX_PULSES] pulse entities on the wheel, and one more that cues sound from. */
private class TrafficDots(
    private val table: TableStage,
    private val mesh: CustomMesh,
    private val dots: List<Entity>,
    private val ear: Entity,
) {
    private val lit = BooleanArray(dots.size)

    /** Moves a dot to each of [pulses]. A dot is switched only when it changes, so a quiet table writes nothing. */
    fun show(pulses: List<SpatialPulse>) {
        dots.forEachIndexed { index, dot ->
            val pulse = pulses.getOrNull(index)
            if (pulse != null) {
                dot.setPose(Pose(pulse.position.toVector()))
                dot.setScale(pulse.size)
            }
            if (lit[index] != (pulse != null)) {
                lit[index] = pulse != null
                dot.setEnabled(pulse != null)
            }
        }
    }

    fun cueAt(at: Vec3): Entity = ear.also { it.setPose(Pose(at.toVector())) }

    /** The entities go before the mesh they draw. */
    fun close() {
        (dots + ear).forEach(table::letGo)
        destroy(emptyList(), listOf(mesh))
    }

    companion object {
        fun create(session: Session, table: TableStage): TrafficDots {
            val mesh =
                createMesh(session, MeshAccumulator().apply { sphere(0f, 0f, 0f, PULSE_RADIUS, PULSE_COLOR) }.build())
            val dots =
                List(SpatialTraffic.MAX_PULSES) {
                    MeshEntity.create(session, mesh, listOf(table.material), 0, Pose.Identity, table.wheel).also {
                        it.setEnabled(false)
                        table.hang(it)
                    }
                }
            val ear = Entity.create(session, "traffic cue", Pose.Identity, table.wheel).also(table::hang)
            return TrafficDots(table, mesh, dots, ear)
        }
    }
}

private fun Vec3.toVector() = Vector3(x, y, z)

/** The least time between two traffic cues, so a busy mesh is a pulse now and then rather than a din. */
internal const val TRAFFIC_CUE_GAP_SECONDS = 2.0

private const val PULSE_RADIUS = 0.006f
private const val PULSE_LIFT = 0.01f
private val PULSE_COLOR = Rgb(r = 0.55f, g = 0.95f, b = 1f)
