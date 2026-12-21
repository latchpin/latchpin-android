package app.latchpin.android

import org.junit.Assert.*
import org.junit.Test

class SignalWatchTest {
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
