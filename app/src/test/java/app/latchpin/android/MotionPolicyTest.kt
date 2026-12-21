package app.latchpin.android

import org.junit.Assert.*
import org.junit.Test

class MotionPolicyTest {
    private val policy = MotionPolicy(0)
    private fun read(ms: Long, value: Float) = policy.accept(Reading(ms, 0f, 0f, value))
    private fun calibrate() {
        repeat(10) { assertNull(read(3000L + it * 20, 10f)) }
        assertTrue(policy.calibrated)
    }

    @Test fun placementAndCountdownNeverTrigger() {
        read(100, 50f)
        read(120, 50f)
        calibrate()
        assertNull(read(4900, 20f))
        assertNull(read(4920, 20f))
    }

    @Test fun measuredBaselineAndInclusiveThreshold() {
        calibrate()
        assertNull(read(5000, 10.4f))
        assertNull(read(5020, 9.5f))
        assertEquals(Motion(.5f, .5f), policy.accept(Reading(5040, 10.5f, 0f, 0f)))
    }

    @Test fun debounceRejectsIsolatedStaleAndWidelySpacedHits() {
        calibrate()
        assertNull(read(5000, 15f))
        assertNull(read(4999, 15f))
        assertNull(read(5020, 10f))
        assertNull(read(5040, 15f))
        assertNull(read(5300, 15f))
    }

    @Test fun cooldownRequiresFreshPair() {
        calibrate()
        assertNull(read(5000, 13f))
        assertNotNull(read(5020, 13f))
        assertNull(read(8019, 13f))
        assertNull(read(8020, 13f))
        assertNotNull(read(8040, 13f))
    }

    @Test fun zeroedAndInvalidSamplesCannotCalibrateOrTrigger() {
        repeat(20) { read(3000L + it, if (it % 2 == 0) 0f else Float.NaN) }
        assertFalse(policy.calibrated)
        assertNull(read(5000, 20f))
        assertNull(read(5020, 20f))
    }

    @Test fun recoverOnlyAnOpenSessionOnce() {
        assertNull(interruption(null))
        for (kind in Kind.entries) {
            val result = interruption(Entry("session", kind))
            if (kind in setOf(Kind.UNKNOWN, Kind.SIGNAL, Kind.INTERNET_LOST, Kind.INTERNET_RESTORED, Kind.PULSE_AUDIO,
                Kind.PULSE_FRONT, Kind.PULSE_REAR, Kind.START, Kind.ARMED, Kind.HEARTBEAT, Kind.MOTION, Kind.POWER_CONNECTED, Kind.POWER_DISCONNECTED, Kind.CAMERA, Kind.FRONT_CAMERA, Kind.REAR_CAMERA, Kind.AUDIO)) {
                assertEquals("session", result?.session)
                assertEquals(Kind.INTERRUPTED, result?.kind)
                assertNull(interruption(result))
            } else assertNull(result)
        }
    }
    @Test fun measuredNoiseAddsTwoStandardDeviationsToRestingMargin() {
        repeat(10) { read(3000L + it * 20, if (it % 2 == 0) 9f else 11f) }
        assertNull(read(5000, 12f))
        assertNull(read(5020, 12f))
        assertNull(read(5040, 13f))
        assertEquals(2.5f, read(5060, 13f)!!.threshold, .001f)
    }
}
