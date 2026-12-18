package app.latchpin.android

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ClipTest {
    @Test fun exactWindowsIncludingOverlapAndRingWrap() {
        val ring = AudioWindow()
        fun second(n: Int) = ring.add(ShortArray(16000) { n.toShort() }, 16000)
        second(1)
        assertNull(ring.trigger().get())
        for (i in 2..16) second(i)
        val a = ring.trigger()
        for (i in 17..19) second(i)
        val b = ring.trigger()
        for (i in 20..30) second(i)
        assertFalse(a.isDone)
        second(31)
        assertFalse(b.isDone)
        val bytes = a.get()!!
        assertEquals(960044,bytes.size)
        assertEquals("RIFF", String(bytes,0,4))
        val pcm = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(16000,pcm.getInt(24))
        for (i in 0..29) assertEquals(i+2,pcm.getShort(44+i*32000).toInt())
        for (i in 32..34) second(i)
        assertEquals(5,b.get()!![44].toInt())
        val pending = ring.trigger()
        ring.clear()
        assertNull(pending.get())
        assertNull(ring.trigger().get())
    }

    @Test fun timestampSensorAndMeasuredDelta() {
        assertEquals("1970-01-01T00:00:00Z · Device motion · Δ 1.20 m/s²",
            Entry("a", Kind.MOTION, 0, 1.2f).message())
        assertTrue(Entry("s", Kind.HEARTBEAT).message().contains("Monitoring is running"))
        assertTrue(Entry("s", Kind.POWER_CONNECTED).message().contains("Power connected"))
        assertTrue(Entry("s", Kind.POWER_DISCONNECTED).message().contains("Power disconnected"))
    }
}
