package fr.sncf.osrd.signaling.cz_d1

import fr.sncf.osrd.path.implementations.buildTrainPathFromBlocks
import fr.sncf.osrd.railjson.builder.begin
import fr.sncf.osrd.railjson.builder.buildParseRJSInfra
import fr.sncf.osrd.railjson.builder.end
import fr.sncf.osrd.railjson.schema.common.graph.EdgeDirection
import fr.sncf.osrd.signaling.ZoneStatus
import fr.sncf.osrd.signaling.ZoneStatus.*
import fr.sncf.osrd.signaling.impl.SigSystemManagerImpl
import fr.sncf.osrd.signaling.impl.SignalingSimulatorImpl
import fr.sncf.osrd.sim_infra.api.increasing
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Runs the signaling simulator on a small station entry with Czech signals.
 *
 * ```
 *                                                    siding
 *                                               /-----------------| U
 *   A        P               S1    B           /
 *   |--------▶---------------▶-----I----------<  switch
 *                                              \     S2    C
 *                                               \----▶-----I------| D
 *                                                    straight
 * ```
 * - P: separate distant signal (samostatná předvěst) announcing S1
 * - S1: entry signal, line speed towards C, 40 km/h towards the siding (diverging route)
 * - S2: exit signal, 60 km/h towards D
 */
class TestCZ_D1toCZ_D1 {
    private val infra = buildParseRJSInfra {
        val approach = trackSection("approach", 1000.0)
        val straight = trackSection("straight", 1000.0)
        val siding = trackSection("siding", 300.0)
        val switch = pointSwitch("SW", approach.end, straight.begin, siding.begin, 0.01)
        val detA = bufferStop("A", approach.begin)
        val detB = detector("B", approach.at(900.0))
        val detC = detector("C", straight.at(500.0))
        val detD = bufferStop("D", straight.end)
        val detU = bufferStop("U", siding.end)

        route("A-B", detA, EdgeDirection.START_TO_STOP, detB)
        route("B-C", detB, EdgeDirection.START_TO_STOP, detC) {
            addSwitchDirection(switch, "A_B1")
        }
        val routeBU =
            route("B-U", detB, EdgeDirection.START_TO_STOP, detU) {
                addSwitchDirection(switch, "A_B2")
            }
        route("C-D", detC, EdgeDirection.START_TO_STOP, detD)

        defaultSightDistance = 300.0
        physicalSignal("P", approach.at(300.0), EdgeDirection.START_TO_STOP) {
            logicalSignal("CZ_D1") {
                nextSignalingSystem("CZ_D1")
                setting("Nf", "false")
                setting("distant", "true")
            }
        }
        physicalSignal("S1", approach.at(880.0), EdgeDirection.START_TO_STOP) {
            logicalSignal("CZ_D1") {
                nextSignalingSystem("CZ_D1")
                setting("Nf", "true")
                defaultParameter("speed", "LINE_SPEED")
                conditionalParameter(routeBU, mapOf("speed" to "40"))
            }
        }
        physicalSignal("S2", straight.at(480.0), EdgeDirection.START_TO_STOP) {
            logicalSignal("CZ_D1") {
                nextSignalingSystem("CZ_D1")
                setting("Nf", "true")
                defaultParameter("speed", "60")
            }
        }
    }

    private val simulator =
        SignalingSimulatorImpl(
            SigSystemManagerImpl().apply {
                addSignalingSystem(CZ_D1, 0.45)
                addSignalDriver(CZ_D1toCZ_D1)
            },
        )
    private val loadedSignalInfra = simulator.loadSignals(infra)
    private val blockInfra = simulator.buildBlocks(infra, loadedSignalInfra)
    private val detectors = infra.detectors.associateBy { infra.getDetectorName(it) }

    private fun block(from: String, to: String) =
        blockInfra
            .getBlocksStartingAtDetector(detectors[from]!!.increasing)
            .intersect(
                blockInfra.getBlocksEndingAtDetector(detectors[to]!!.increasing).toSet(),
            )
            .single()

    /** Evaluates all signals along the path, and returns the aspect of each, by signal name. */
    private fun evaluate(
        blocks: List<Pair<String, String>>,
        routes: List<String>,
        zones: List<ZoneStatus>,
    ): Map<String, String> {
        val trainPath =
            buildTrainPathFromBlocks(
                infra,
                blockInfra,
                blocks.map { block(it.first, it.second) },
                listOf(),
                routeNames = routes,
            )
        val res =
            simulator.evaluate(
                infra,
                loadedSignalInfra,
                blockInfra,
                trainPath,
                zones.withIndex().associate { it.index to it.value },
                INCOMPATIBLE,
            )
        // Only signals along the path are evaluated
        return infra.physicalSignals
            .mapNotNull { physicalSignal ->
                val logicalSignal = loadedSignalInfra.getLogicalSignals(physicalSignal).single()
                val state = res[logicalSignal] ?: return@mapNotNull null
                infra.getPhysicalSignalName(physicalSignal)!! to state.getEnum("aspect")
            }
            .toMap()
    }

    private val straightBlocks = listOf("A" to "B", "B" to "C", "C" to "D")
    private val straightRoutes = listOf("A-B", "B-C", "C-D")

    @Test
    fun straightRouteAllClear() {
        val aspects = evaluate(straightBlocks, straightRoutes, listOf(CLEAR, CLEAR, CLEAR))
        // S2: 60 km/h, then end of track
        assertEquals("SPEED_60_CAUTION", aspects["S2"])
        // S1: line speed, announces 60 km/h at S2
        assertEquals("EXPECT_60", aspects["S1"])
        // P: S1 does not restrict speed
        assertEquals("CLEAR", aspects["P"])
    }

    @Test
    fun straightRouteExitBlocked() {
        val aspects = evaluate(straightBlocks, straightRoutes, listOf(CLEAR, CLEAR, OCCUPIED))
        assertEquals("STOP", aspects["S2"])
        assertEquals("CAUTION", aspects["S1"])
        assertEquals("CLEAR", aspects["P"])
    }

    @Test
    fun entrySignalAtStop() {
        val aspects = evaluate(straightBlocks, straightRoutes, listOf(CLEAR, OCCUPIED, CLEAR))
        assertEquals("STOP", aspects["S1"])
        assertEquals("CAUTION", aspects["P"])
    }

    @Test
    fun divergingRouteToSiding() {
        val aspects =
            evaluate(listOf("A" to "B", "B" to "U"), listOf("A-B", "B-U"), listOf(CLEAR, CLEAR))
        // S1: 40 km/h through the switch (route parameter), then end of track
        assertEquals("SPEED_40_CAUTION", aspects["S1"])
        // P announces 40 km/h at S1
        assertEquals("EXPECT_40", aspects["P"])
        assertEquals(setOf("P", "S1"), aspects.keys)
    }
}
