package app.latchpin.android

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TimelineTest {
    @Test fun motionSurvivesReopenAndRecoveryIsIdempotent() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "timeline-test.db"
        fun withDatabase(block: (EventDatabase) -> Unit) {
            val db = Room.databaseBuilder(context, EventDatabase::class.java, name).build()
            try { block(db) } finally { db.close() }
        }
        try {
            withDatabase { db ->
                val log = db.timeline()
                log.append(Entry("first", Kind.START))
                log.append(Entry("first", Kind.STOP))
                log.recover()
                assertEquals(Kind.STOP, log.latest()?.kind)
                log.append(Entry("second", Kind.START))
                val policy = MotionPolicy(0)
                repeat(10) { policy.accept(Reading(3000L + it * 20, 0f, 0f, 10f)) }
                policy.accept(Reading(5000, 0f, 0f, 13f))
                val motion = checkNotNull(policy.accept(Reading(5020, 0f, 0f, 14f)))
                log.append(Entry("second", Kind.MOTION, 1234L, motion.delta, motion.threshold))
                log.append(Entry("second", Kind.POWER_DISCONNECTED, 2345L, batteryPercent = 72))
                log.append(Entry("second", Kind.POWER_CONNECTED, 3456L, batteryPercent = 71))
            }
            withDatabase { db ->
                val log = db.timeline()
                log.recover()
                log.recover()
                val entries = runBlocking { log.recent().first() }
                assertEquals(listOf(Kind.INTERRUPTED, Kind.POWER_CONNECTED, Kind.POWER_DISCONNECTED,
                    Kind.MOTION, Kind.START, Kind.STOP, Kind.START),
                    entries.map { it.kind })
                assertEquals("second", entries.first().session)
                assertEquals(71, entries[1].batteryPercent)
                assertEquals(72, entries[2].batteryPercent)
                assertEquals(Entry("second", Kind.MOTION, 1234L, 4f, .5f), entries[3].copy(id = 0))
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test fun mediaMeasurementsSurviveReopenAndRecoverOnce() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "media-measurement-test.db"
        fun open() = Room.databaseBuilder(context, EventDatabase::class.java, name).build()
        val camera = Entry("local", Kind.CAMERA, 3000L, 37f, 15f)
        val front = camera.copy(kind = Kind.FRONT_CAMERA)
        val rear = camera.copy(kind = Kind.REAR_CAMERA)
        val sound = Entry("local", Kind.AUDIO, 4000L, -12f, -25f)
        try {
            val first = open()
            try {
                first.timeline().append(camera)
                first.timeline().append(sound)
                first.timeline().append(front)
                first.timeline().append(rear)
            } finally {
                first.close()
            }
            val next = open()
            try {
                val log = next.timeline()
                log.recover()
                log.recover()
                val rows = runBlocking { log.recent().first() }
                assertEquals(Kind.INTERRUPTED, rows.first().kind)
                assertEquals(listOf(rear, front, sound, camera), rows.drop(1).map { it.copy(id = 0) })
            } finally {
                next.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
