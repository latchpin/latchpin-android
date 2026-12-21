package app.latchpin.android

import org.junit.Assert.*
import org.junit.Test

class SignalWatchTest {
    @Test fun oneOutageAcrossPausesIsNeverUnstable() {
        val watch = SignalWatch()
        assertNull(watch.check(6000, 0))
        watch.pause()
        assertNull(watch.check(12000, 0))
        assertEquals("unavailable", watch.check(13000, 0))
        repeat(3) {
            watch.pause()
            assertNull(watch.check(20000L + it * 5000, 0))
        }
        assertNull(watch.check(40000, 40000))
        assertEquals("restored", watch.check(50000, 50000))
    }

    @Test fun nearMissWindowExcludesTheExactFifteenMinuteBoundary() {
        val watch = SignalWatch()
        fun gap(now: Long): String? {
            val result = watch.check(now, now - 6000)
            assertNull(watch.check(now + 1000, now + 1000))
            return result
        }
        assertNull(gap(10000))
        assertNull(gap(20000))
        assertNull(gap(910000))
        assertEquals("unstable", gap(919999))
    }

    @Test fun hardErrorAndContinuingStalenessCountOnce() {
        val watch = SignalWatch()
        assertEquals("unavailable", watch.check(10000, 10000, hard = true))
        watch.pause()
        assertNull(watch.check(18000, 10000))
        watch.pause()
        assertNull(watch.check(26000, 10000))
        assertTrue(watch.lost)
    }

    @Test fun budgetExpiresAndInstabilityDoesNotHideStatusChanges() {
        val watch = SignalWatch()
        fun loss(t: Long) = watch.check(t,t,hard=true)
        fun recover(t: Long): String? {
            for (second in 0L..9L) {
                val now = t + 1000 * second
                assertNull(watch.check(now,now))
            }
            return watch.check(t+10000,t+10000)
        }
        assertEquals("unavailable",loss(0))
        assertEquals("restored",recover(1000))
        assertEquals("unavailable",loss(910000))
        assertEquals("restored",recover(911000))
        assertEquals("unavailable",loss(930000))
        assertEquals("restored",recover(931000))
        assertEquals("unstable",loss(950000))
        assertNull(recover(951000))
        assertFalse(watch.lost)
        assertNull(loss(970000))
        assertTrue(watch.lost)
        assertNull(recover(971000))
        assertEquals("restored",watch.check(1571000,1571000))
    }
}
