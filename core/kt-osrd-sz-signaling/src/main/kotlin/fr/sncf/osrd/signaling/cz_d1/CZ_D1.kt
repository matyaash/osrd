package fr.sncf.osrd.signaling.cz_d1

import fr.sncf.osrd.signaling.BlockDiagReporter
import fr.sncf.osrd.signaling.SigBlock
import fr.sncf.osrd.signaling.SignalingSystemDriver
import fr.sncf.osrd.signaling.SignalingTrainState
import fr.sncf.osrd.sim_infra.api.*
import fr.sncf.osrd.utils.units.kilometersPerHour

/**
 * Czech light signaling with speed aspects (rychlostní návěstní soustava), following SŽ D1.
 *
 * The system is named after the SŽ D1 regulation, which defines these aspects. It is distinct from
 * the operating methods of other regulations, such as simplified traffic control (SŽ D3), which
 * would be separate signaling systems. Light signals on D3 lines still display D1 aspects.
 *
 * Settings:
 * - `Nf`: the signal has an absolute stop and delimits routes: entry, exit and route signals, and
 *   automatic block signals with a red and white marking band (article 108). Automatic block
 *   signals with a white marking band have a permissive stop (article 107) and `Nf = false`.
 * - `distant`: the signal is a separate distant signal (samostatná předvěst, article 120). It only
 *   announces the next main signal and does not delimit blocks.
 *
 * Parameters (can differ per route, using conditional parameters):
 * - `speed`: speed shown by the lower light for the route set from this signal: `LINE_SPEED` (no
 *   lower light), or 30 to 120 km/h in steps of 10 km/h. Switch branches often allow different
 *   speeds. It is ignored on distant signals.
 *
 * Known limitation: as for the other signaling systems, passing a permissive stop after stopping,
 * then running on sight (jízda podle rozhledových poměrů, at most 40 km/h), is not simulated.
 */
object CZ_D1 : SignalingSystemDriver {
    override val id = "CZ_D1"
    override val stateSchema = SigStateSchema { enum("aspect", CzD1Aspects.ALL) }
    override val settingsSchema = SigSettingsSchema {
        flag("Nf")
        flag("distant", false)
    }
    override val parametersSchema = SigParametersSchema {
        enum("speed", CzD1Aspects.SPEED_PARAMETER_VALUES, CzD1Aspects.LINE_SPEED)
    }
    override val isBlockDelimiterExpr = "!distant"
    override val isRouteDelimiterExpr = "Nf"
    override val isCurveBased = false

    override fun checkBlock(reporter: BlockDiagReporter, block: SigBlock) {
        // A block goes from one main signal to the next, and may contain one separate distant
        // signal announcing the main signal at the end of the block.
        var mainSignals = 0
        var distantSignals = 0
        for (i in block.signalTypes.indices) {
            val isDistant = block.signalTypes[i] == id && block.signalSettings[i].getFlag("distant")
            if (isDistant) distantSignals++ else mainSignals++
        }

        val expectedMainSignals = if (block.startsAtBufferStop || block.stopsAtBufferStop) 1 else 2
        if (mainSignals != expectedMainSignals) {
            val qualifier = if (mainSignals > expectedMainSignals) "many" else "few"
            reporter.reportBlock("too_${qualifier}_signals")
        }
        if (distantSignals > 1) reporter.reportBlock("too_many_distant_signals")
        if (
            !block.startsAtBufferStop &&
                block.signalTypes.isNotEmpty() &&
                block.signalTypes[0] == id &&
                block.signalSettings[0].getFlag("distant")
        )
            reporter.reportBlock("distant_entry_signal")
    }

    /**
     * Whether a driver seeing this aspect has to start slowing down. Expect 40 km/h is taken as
     * announcing 40 km/h, its standard use, even though it also announces 30 km/h in rare cases
     * (article 112, paragraph 4).
     */
    override fun isConstrainingOnSight(
        signalState: SigState,
        trainState: SignalingTrainState,
    ): Boolean {
        val aspect = signalState.getEnum("aspect")
        if (aspect == CzD1Aspects.STOP) return true

        val signaledSpeed = CzD1Aspects.signaledSpeed(aspect)
        if (signaledSpeed != null && trainState.speed > signaledSpeed.kilometersPerHour) return true

        val upper = CzD1Aspects.upperPart(aspect)!!
        if (upper == CzD1Aspects.CAUTION) return true
        val announcedSpeed = CzD1Aspects.announcedSpeed(upper) ?: return false // clear
        return trainState.speed > announcedSpeed.kilometersPerHour
    }
}
