package fr.sncf.osrd.signaling.cz_d1

import fr.sncf.osrd.reporting.exceptions.ErrorType
import fr.sncf.osrd.reporting.exceptions.OSRDError
import fr.sncf.osrd.signaling.*
import fr.sncf.osrd.signaling.ProtectionStatus.*
import fr.sncf.osrd.sim_infra.api.SigParameters
import fr.sncf.osrd.sim_infra.api.SigSettings
import fr.sncf.osrd.sim_infra.api.SigState
import fr.sncf.osrd.sim_infra.api.SigStateSchema

/** Czech signal followed by a Czech signal (SŽ D1). */
object CZ_D1toCZ_D1 : SignalDriver {
    override val name = "CZ_D1-CZ_D1"
    override val inputSignalingSystem = "CZ_D1"
    override val outputSignalingSystem = "CZ_D1"

    /**
     * What a signal announces about the next main signal, given that signal's aspect:
     * - stop → caution
     * - no lower light (line speed) → clear
     * - speed X km/h → expect X km/h, where 30 and 50 km/h are announced as 40 km/h, and 70, 90 and
     *   110 km/h as 60, 80 and 100 km/h (article 112, paragraphs 4–7)
     */
    fun announce(nextMainSignalAspect: String): String {
        if (nextMainSignalAspect == CzD1Aspects.STOP) return CzD1Aspects.CAUTION
        val nextSpeed = CzD1Aspects.signaledSpeed(nextMainSignalAspect) ?: return CzD1Aspects.CLEAR
        return CzD1Aspects.expect(CzD1Aspects.announcedSpeedFor(nextSpeed))
    }

    /**
     * Combines the speed of the route set from the signal (lower light) with the announcement
     * (upper light).
     */
    fun compose(signaledSpeed: Int?, upper: String): String {
        if (signaledSpeed == null) return upper
        return CzD1Aspects.twoLight(signaledSpeed, upper)
    }

    override fun evalSignal(
        signal: SigSettings,
        parameters: SigParameters,
        stateSchema: SigStateSchema,
        maView: MovementAuthorityView?,
        limitView: SpeedLimitView?,
    ): SigState {
        val aspect =
            if (signal.getFlag("distant")) evalDistantSignal(maView!!)
            else evalMainSignal(parameters, maView!!)
        return stateSchema { value("aspect", aspect) }
    }

    /** Separate distant signal (samostatná předvěst): only announces the next main signal. */
    private fun evalDistantSignal(maView: MovementAuthorityView): String {
        if (!maView.hasNextSignal) return CzD1Aspects.CAUTION
        return announce(maView.nextSignalState.getEnum("aspect"))
    }

    private fun evalMainSignal(parameters: SigParameters, maView: MovementAuthorityView): String {
        return when (maView.protectionStatus) {
            NO_PROTECTED_ZONES -> throw OSRDError(ErrorType.CZD1UnprotectedZones)
            INCOMPATIBLE,
            OCCUPIED -> CzD1Aspects.STOP
            CLEAR -> {
                val speedParameter = parameters.getEnum("speed")
                val signaledSpeed =
                    if (speedParameter == CzD1Aspects.LINE_SPEED) null else speedParameter.toInt()
                val upper =
                    when {
                        // End of the signaled track (e.g. a buffer stop): the driver must expect
                        // to stop.
                        !maView.hasNextSignal -> CzD1Aspects.CAUTION
                        // The next main signal is announced by a separate distant signal, so this
                        // signal does not announce it.
                        maView.nextSignalSettings.getFlag("distant") -> CzD1Aspects.CLEAR
                        else -> announce(maView.nextSignalState.getEnum("aspect"))
                    }
                compose(signaledSpeed, upper)
            }
        }
    }

    override fun checkSignal(reporter: SignalDiagReporter, signal: SigSettings, block: SigBlock) {}
}
