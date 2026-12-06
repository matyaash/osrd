package fr.sncf.osrd.signaling.cz_d1

import fr.sncf.osrd.reporting.exceptions.OSRDError
import fr.sncf.osrd.signaling.MovementAuthorityView
import fr.sncf.osrd.signaling.ProtectionStatus
import fr.sncf.osrd.signaling.ProtectionStatus.*
import fr.sncf.osrd.signaling.SignalingTrainState
import fr.sncf.osrd.sim_infra.api.SigSettings
import fr.sncf.osrd.sim_infra.api.SigState
import fr.sncf.osrd.utils.units.Speed
import fr.sncf.osrd.utils.units.kilometersPerHour
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Checks the Czech signaling rules (SŽ D1) on single signals, without building an infra. */
class TestCZ_D1Aspects {
    private class FakeMAView(
        override val protectionStatus: ProtectionStatus,
        private val nextAspect: String?,
        private val nextIsDistant: Boolean = false,
    ) : MovementAuthorityView {
        override val hasNextSignal
            get() = nextAspect != null

        override val nextSignalState: SigState
            get() = CZ_D1.stateSchema { value("aspect", nextAspect!!) }

        override val nextSignalSettings: SigSettings
            get() = settings(isDistant = nextIsDistant)
    }

    private class TrainAt(override val speed: Speed) : SignalingTrainState

    companion object {
        fun settings(isDistant: Boolean = false): SigSettings = CZ_D1.settingsSchema {
            value("Nf", "true")
            value("distant", isDistant.toString())
        }
    }

    /** Aspect shown by a main signal whose route has the given lower-light speed. */
    private fun mainSignal(
        status: ProtectionStatus,
        nextAspect: String?,
        speed: String = CzD1Aspects.LINE_SPEED,
        nextIsDistant: Boolean = false,
    ): String {
        val parameters = CZ_D1.parametersSchema { value("speed", speed) }
        val state =
            CZ_D1toCZ_D1.evalSignal(
                settings(),
                parameters,
                CZ_D1.stateSchema,
                FakeMAView(status, nextAspect, nextIsDistant),
                null,
            )
        return state.getEnum("aspect")
    }

    private fun distantSignal(nextAspect: String?): String {
        val state =
            CZ_D1toCZ_D1.evalSignal(
                settings(isDistant = true),
                CZ_D1.parametersSchema {},
                CZ_D1.stateSchema,
                FakeMAView(NO_PROTECTED_ZONES, nextAspect),
                null,
            )
        return state.getEnum("aspect")
    }

    private fun constraining(aspect: String, speedKmh: Int): Boolean =
        CZ_D1.isConstrainingOnSight(
            CZ_D1.stateSchema { value("aspect", aspect) },
            TrainAt(speedKmh.kilometersPerHour),
        )

    @Test
    fun aspectCatalogue() {
        // Stop + 7 one-light aspects + 10 signaled speeds (article 113) × 7 announcements (article
        // 112)
        assertEquals(1 + 7 + 10 * 7, CzD1Aspects.ALL.size)
        assertTrue("SPEED_100_EXPECT_60" in CzD1Aspects.ALL)
        assertTrue("SPEED_120_EXPECT_120" in CzD1Aspects.ALL)
        // SŽ D1 figure 101
        assertTrue("SPEED_50_EXPECT_120" in CzD1Aspects.ALL)
        assertTrue("SPEED_90_EXPECT_120" in CzD1Aspects.ALL)
        // Only 40, 60, 80, 100 and 120 km/h can be announced (figure 99)
        assertFalse("EXPECT_70" in CzD1Aspects.ALL)
        assertFalse("SPEED_80_EXPECT_50" in CzD1Aspects.ALL)
        assertTrue("SPEED_30_CLEAR" in CzD1Aspects.ALL)
        assertTrue("SPEED_30_EXPECT_120" in CzD1Aspects.ALL)
    }

    @Test
    fun stopWhenZoneNotAvailable() {
        assertEquals("STOP", mainSignal(OCCUPIED, "CLEAR"))
        assertEquals("STOP", mainSignal(INCOMPATIBLE, "CLEAR", speed = "60"))
    }

    @Test
    fun oneLightAspects() {
        assertEquals("CAUTION", mainSignal(CLEAR, "STOP"))
        assertEquals("CLEAR", mainSignal(CLEAR, "CLEAR"))
        assertEquals("CLEAR", mainSignal(CLEAR, "CAUTION"))
        assertEquals("CLEAR", mainSignal(CLEAR, "EXPECT_80"))
        assertEquals("EXPECT_40", mainSignal(CLEAR, "SPEED_40_CLEAR"))
        assertEquals("EXPECT_60", mainSignal(CLEAR, "SPEED_60_CAUTION"))
        assertEquals("EXPECT_80", mainSignal(CLEAR, "SPEED_80_EXPECT_40"))
        assertEquals("EXPECT_100", mainSignal(CLEAR, "SPEED_100_CLEAR"))
        assertEquals("EXPECT_120", mainSignal(CLEAR, "SPEED_120_EXPECT_120"))
    }

    @Test
    fun speedsSignaledWithWhiteNumbers() {
        // SŽ D1 article 113, paragraph 5: a white number under the lower light gives the speed in
        // tens
        assertEquals("SPEED_50_CLEAR", mainSignal(CLEAR, "CLEAR", speed = "50"))
        assertEquals("SPEED_90_EXPECT_120", mainSignal(CLEAR, "SPEED_120_CLEAR", speed = "90"))
        assertEquals("SPEED_110_CAUTION", mainSignal(CLEAR, "STOP", speed = "110"))
        // SŽ D1 article 112, paragraphs 4–7: they are announced with the lower even speed
        assertEquals("EXPECT_40", mainSignal(CLEAR, "SPEED_50_CLEAR"))
        assertEquals("EXPECT_60", mainSignal(CLEAR, "SPEED_70_CAUTION"))
        assertEquals("SPEED_100_EXPECT_80", mainSignal(CLEAR, "SPEED_90_EXPECT_40", speed = "100"))
        assertEquals("EXPECT_100", distantSignal("SPEED_110_CLEAR"))
    }

    @Test
    fun thirtyIsAnnouncedAsForty() {
        // SŽ D1 article 112, paragraph 4: expect 40 km/h announces 30, 40 or 50 km/h
        assertEquals("EXPECT_40", mainSignal(CLEAR, "SPEED_30_CAUTION"))
        assertEquals("SPEED_30_CLEAR", mainSignal(CLEAR, "CLEAR", speed = "30"))
    }

    @Test
    fun thirtyCombinesWithEveryAnnouncement() {
        // Speed from article 113, announcement from article 112, paragraph 8
        assertEquals("SPEED_30_EXPECT_120", mainSignal(CLEAR, "SPEED_120_CLEAR", speed = "30"))
    }

    @Test
    fun twoLightAspects() {
        assertEquals("SPEED_40_CAUTION", mainSignal(CLEAR, "STOP", speed = "40"))
        assertEquals("SPEED_60_CLEAR", mainSignal(CLEAR, "CLEAR", speed = "60"))
        assertEquals("SPEED_80_EXPECT_40", mainSignal(CLEAR, "SPEED_40_CLEAR", speed = "80"))
        assertEquals("SPEED_100_EXPECT_60", mainSignal(CLEAR, "SPEED_60_CLEAR", speed = "100"))
        assertEquals("SPEED_120_EXPECT_120", mainSignal(CLEAR, "SPEED_120_CLEAR", speed = "120"))
        assertEquals("SPEED_40_EXPECT_120", mainSignal(CLEAR, "SPEED_120_CLEAR", speed = "40"))
    }

    @Test
    fun endOfSignaledTrack() {
        assertEquals("CAUTION", mainSignal(CLEAR, null))
        assertEquals("SPEED_40_CAUTION", mainSignal(CLEAR, null, speed = "40"))
    }

    @Test
    fun mainSignalBeforeDistantSignal() {
        // The separate distant signal announces the next main signal instead.
        assertEquals("CLEAR", mainSignal(CLEAR, "EXPECT_60", nextIsDistant = true))
        assertEquals("SPEED_80_CLEAR", mainSignal(CLEAR, "CAUTION", "80", nextIsDistant = true))
    }

    @Test
    fun distantSignal() {
        assertEquals("CAUTION", distantSignal("STOP"))
        assertEquals("CLEAR", distantSignal("CLEAR"))
        assertEquals("EXPECT_40", distantSignal("SPEED_40_CLEAR"))
        assertEquals("EXPECT_80", distantSignal("SPEED_80_CAUTION"))
        assertEquals("EXPECT_120", distantSignal("SPEED_120_EXPECT_40"))
        assertEquals("CAUTION", distantSignal(null))
    }

    @Test
    fun mainSignalMustProtectZones() {
        assertFailsWith<OSRDError> { mainSignal(NO_PROTECTED_ZONES, "CLEAR") }
    }

    @Test
    fun constrainingOnSight() {
        assertTrue(constraining("STOP", 0))
        assertTrue(constraining("CAUTION", 40))
        assertFalse(constraining("CLEAR", 160))

        assertFalse(constraining("EXPECT_80", 80))
        assertTrue(constraining("EXPECT_80", 90))
        // Expect 40 km/h is taken as its standard meaning, 40 km/h
        assertFalse(constraining("EXPECT_40", 40))
        assertTrue(constraining("EXPECT_40", 45))

        assertFalse(constraining("SPEED_50_CLEAR", 50))
        assertTrue(constraining("SPEED_50_CLEAR", 55))
        assertFalse(constraining("SPEED_60_CLEAR", 60))
        assertTrue(constraining("SPEED_60_CLEAR", 70))
        assertTrue(constraining("SPEED_100_CAUTION", 50))
        assertTrue(constraining("SPEED_100_EXPECT_60", 80))
        assertFalse(constraining("SPEED_100_EXPECT_60", 60))
    }
}
