package fr.sncf.osrd.signaling.cz_d1

import fr.sncf.osrd.reporting.exceptions.OSRDError

/**
 * Aspects of Czech light main signals and distant signals, as defined by the SŽ D1 regulation
 * (articles 112, 113 and 120), without shunting aspects and without the call-on aspect (přivolávací
 * návěst).
 *
 * A Czech aspect has up to two parts:
 * - the **lower light** gives the speed allowed from the signal, using the indicator below it
 *   (article 113, paragraphs 1 and 5, figure 98): nothing = 40 km/h, one yellow bar = 60 km/h, one
 *   green bar = 80 km/h, two green bars = 100 km/h, or a white number giving the speed in tens: "3"
 *   = 30, "5" = 50, "7" = 70, "9" = 90, "11" = 110, "12" = 120 km/h. Without a lower light the
 *   train may run at line speed (up to 160 km/h for this signaling system).
 * - the **upper light** (or the only light) announces the next main signal: caution (stop ahead),
 *   clear (no restriction ahead) or expect X km/h, with X one of 40, 60, 80, 100 or 120 km/h
 *   (figure 99).
 *
 * A signal with an indicator board "5" (article 116) still displays 40 km/h, and needs no separate
 * aspect.
 *
 * Aspect identifiers, with the SŽ D1 aspect names:
 * - `STOP` (Stůj)
 * - one-light aspects, at line speed: `CAUTION` (Výstraha), `CLEAR` (Volno), `EXPECT_40` …
 *   `EXPECT_120` (Očekávejte rychlost 40 … 120 km/h)
 * - two-light aspects: `SPEED_<X>_<upper part>`, such as `SPEED_80_CLEAR` (Rychlost 80 km/h a
 *   volno) or `SPEED_60_EXPECT_40` (Rychlost 60 km/h a očekávejte rychlost 40 km/h)
 */
object CzD1Aspects {
    const val STOP = "STOP"
    const val CAUTION = "CAUTION"
    const val CLEAR = "CLEAR"

    /** Speeds (km/h) a main signal can show with its lower light (article 113, figure 98). */
    val SPEEDS = listOf(30, 40, 50, 60, 70, 80, 90, 100, 110, 120)

    /** Speeds (km/h) the upper light can announce (article 112, paragraphs 4–8, figure 99). */
    val ANNOUNCED_SPEEDS = listOf(40, 60, 80, 100, 120)

    /**
     * The speed announced for a given speed at the next main signal (article 112, paragraphs 4–8):
     * expect 40 km/h announces 30, 40 or 50 km/h, 60 announces 60 or 70, 80 announces 80 or 90, 100
     * announces 100 or 110, and 120 announces 120 km/h.
     */
    fun announcedSpeedFor(speed: Int): Int {
        require(speed in SPEEDS) { "speed $speed cannot be signaled" }
        return ANNOUNCED_SPEEDS.lastOrNull { it <= speed } ?: ANNOUNCED_SPEEDS.first()
    }

    /** Value of the `speed` parameter meaning "no lower light: line speed" (traťová rychlost). */
    const val LINE_SPEED = "LINE_SPEED"

    /** All values of the `speed` parameter. */
    val SPEED_PARAMETER_VALUES = listOf(LINE_SPEED) + SPEEDS.map { it.toString() }

    private const val EXPECT_PREFIX = "EXPECT_"

    fun expect(speed: Int): String {
        require(speed in ANNOUNCED_SPEEDS) { "speed $speed cannot be announced" }
        return "$EXPECT_PREFIX$speed"
    }

    /** All possible upper-light parts. */
    val UPPER_PARTS = listOf(CAUTION, CLEAR) + ANNOUNCED_SPEEDS.map(::expect)

    fun twoLight(speed: Int, upper: String): String {
        require(speed in SPEEDS) { "speed $speed cannot be signaled" }
        require(upper in UPPER_PARTS) { "unknown upper part $upper" }
        return "SPEED_${speed}_$upper"
    }

    /** Every aspect this signaling system can display. */
    val ALL: List<String> =
        listOf(STOP) +
            UPPER_PARTS +
            SPEEDS.flatMap { speed -> UPPER_PARTS.map { twoLight(speed, it) } }

    private val TWO_LIGHT_REGEX = Regex("SPEED_(\\d+)_(.+)")

    /** The speed shown by the lower light, or null if the aspect has no lower light. */
    fun signaledSpeed(aspect: String): Int? {
        checkKnown(aspect)
        return TWO_LIGHT_REGEX.matchEntire(aspect)?.groupValues?.get(1)?.toInt()
    }

    /** The announcement part of the aspect, or null for `STOP`. */
    fun upperPart(aspect: String): String? {
        checkKnown(aspect)
        if (aspect == STOP) return null
        return TWO_LIGHT_REGEX.matchEntire(aspect)?.groupValues?.get(2) ?: aspect
    }

    /** The speed announced by an upper part, or null if it is not an "expect" announcement. */
    fun announcedSpeed(upper: String): Int? =
        if (upper.startsWith(EXPECT_PREFIX)) upper.removePrefix(EXPECT_PREFIX).toInt() else null

    private fun checkKnown(aspect: String) {
        if (aspect !in ALL_SET) throw OSRDError.newAspectError(aspect)
    }

    private val ALL_SET = ALL.toSet()
}
