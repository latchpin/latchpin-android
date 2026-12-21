package app.latchpin.android

import android.app.NotificationManager
import androidx.room.Room
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class AlertTest {
    private val app = RuntimeEnvironment.getApplication() as Latchpin
    private val db = Room.inMemoryDatabaseBuilder(app, EventDatabase::class.java).allowMainThreadQueries().build()
    private val log = db.timeline()
    private val entry = Entry("s", Kind.MOTION)
    @After fun close() = db.close()

    @Test fun onlySensorEventsAreRouted() {
        assertEquals(listOf("Device motion","Power","Power","Sound","Camera","Camera","Camera"),
            Kind.entries.mapNotNull { it.source()?.label })
        assertTrue(app.alerts.plan(entry.kind).isEmpty())
        val local = Route(enabled = true, sources = setOf(Source.MOTION))
        app.alerts.save(mapOf(Target.LOCAL to local))
        assertTrue(app.alerts.plan(Kind.START).isEmpty())
        assertTrue(app.alerts.plan(Kind.AUDIO).isEmpty())
        assertEquals(setOf(Target.LOCAL), app.alerts.plan(Kind.MOTION).keys)
        assertEquals(local.sources, AlertHub(app).routes.value.getValue(Target.LOCAL).sources)
    }

    @Test fun noPermissionsAndBlockedChannelAreReported() {
        val manager = app.getSystemService(NotificationManager::class.java)!!
        shadowOf(manager).setNotificationsEnabled(false)
        assertEquals("Blocked", postLocal(app, entry, null))
        shadowOf(manager).setNotificationsEnabled(true)
        shadowOf(app).grantPermissions("android.permission.POST_NOTIFICATIONS")
        manager.createNotificationChannel(android.app.NotificationChannel("events", "Events", 0))
        assertEquals("Blocked", postLocal(app, entry, null))
    }

    @Test fun durableOutboxLinksToEventAndNeverReroutes() {
        val hub = app.alerts
        val enabled = Route(enabled = true)
        hub.save(mapOf(Target.LOCAL to enabled))
        val queued = log.enqueue(entry, hub.plan(entry.kind))
        val job = queued.single()
        assertEquals(log.latest()!!.id, job.entryId)
        assertEquals(queued, log.pending())
        hub.save(emptyMap())
        hub.deliver(log, job)
        assertTrue(log.pending().isEmpty())
        assertEquals("Cancelled", log.delivery(job.ticket).state)
        assertTrue(hub.plan(entry.kind).isEmpty())
    }

    @Test fun heartbeatUsesElapsedTimeAndDoesNotReplayMissedIntervals() {
        val hub = app.alerts
        val schedule = Heartbeats()
        assertEquals(60, Route().minutes)
        assertTrue(schedule.due(0, hub.routes.value).isEmpty())
        val local = Route(true, heartbeat = true, minutes = 2)
        assertNotNull(local.copy(minutes=0).problem(Target.LOCAL))
        assertNotNull(local.copy(minutes=1441).problem(Target.LOCAL))
        hub.save(mapOf(Target.LOCAL to local))
        assertTrue(schedule.due(119999, hub.routes.value).isEmpty())
        assertEquals(setOf(Target.LOCAL),schedule.due(120000, hub.routes.value).keys)
        assertTrue(schedule.due(120001, hub.routes.value).isEmpty())
        assertEquals(1, schedule.due(600000, hub.routes.value).size)
        assertTrue(schedule.due(600001, hub.routes.value).isEmpty())
        assertTrue(schedule.due(900000, mapOf(Target.LOCAL to local.copy(heartbeat=false))).isEmpty())
        val job = log.enqueue(Entry("old",Kind.HEARTBEAT), schedule.due(900000, hub.routes.value)).single()
        hub.deliver(log, job)
        assertEquals("Expired", log.delivery(job.ticket).state)
    }

    @Test fun messageTypesAndChangingSettingsCancelQueuedJobs() {
        assertTrue(entry.copy(kind=Kind.CAMERA).message().contains("Camera"))
        assertTrue(entry.copy(kind=Kind.UNAVAILABLE).message().contains("stopped"))
        assertTrue(entry.copy(kind=Kind.UNAVAILABLE,details="Android screen lock removed").message().endsWith("Monitoring stopped · Android screen lock removed"))
        assertTrue(entry.copy(kind=Kind.ARMED).message().contains("started"))
        assertTrue(entry.copy(kind=Kind.STOP).message().contains("stopped"))
        val hub = app.alerts
        assertThrows(IllegalArgumentException::class.java) { hub.save(mapOf(Target.LOCAL to Route(true, emptySet()))) }
        hub.save(mapOf(Target.LOCAL to Route(true)))
        val saved = hub.routes.value
        hub.save(saved)
        assertEquals(saved,hub.routes.value)
        val job = log.enqueue(entry,hub.plan(entry.kind)).single()
        hub.save(mapOf(Target.LOCAL to Route(true, sources = setOf(Source.CAMERA),media = true)))
        assertTrue(hub.wantsMedia(Source.CAMERA))
        assertFalse(hub.wantsMedia(Source.SOUND))
        hub.deliver(log,job)
        hub.deliver(log,job)
        assertEquals("Cancelled",log.delivery(job.ticket).state)
    }

    @Test fun localAttachmentFallbackAndCacheBounds() {
        val manager = app.getSystemService(NotificationManager::class.java)!!
        val hub = app.alerts
        hub.save(mapOf(Target.LOCAL to Route(true, media = true)))
        fun send(kind: Kind, bytes: ByteArray?): String {
            val job = log.enqueue(entry.copy(kind=kind),hub.plan(kind)).single()
            if (bytes != null) hub.remember(job.entryId,bytes)
            hub.deliver(log,job)
            return log.delivery(job.ticket).state
        }
        shadowOf(manager).setNotificationsEnabled(false)
        assertEquals("Blocked",send(Kind.AUDIO,null))
        shadowOf(manager).setNotificationsEnabled(true)
        shadowOf(app).grantPermissions("android.permission.POST_NOTIFICATIONS")
        assertEquals("Posted · media unavailable",send(Kind.AUDIO,null))
        assertEquals("Posted",send(Kind.AUDIO,ByteArray(960044)))
        assertTrue(manager.activeNotifications.any { it.notification.actions?.firstOrNull()?.title == "Play clip" })
        assertEquals("Posted",send(Kind.MOTION,null))
        repeat(11) { hub.remember(100L+it, byteArrayOf(1)) }
        assertNull(hub.attachment(100L))
    }

    @Test fun pendingLocalDeliveryCanBeRetried() {
        val hub = app.alerts
        hub.save(mapOf(Target.LOCAL to Route(true)))
        kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            val job = app.timeline.enqueue(entry,hub.plan(entry.kind)).single()
            hub.retry()
            kotlinx.coroutines.withTimeout(5000) {
                while (app.timeline.delivery(job.ticket).state == "Queued") kotlinx.coroutines.delay(10)
            }
        }
    }

    @Test fun failedSettingsCommitDoesNotEnableDestination() {
        val hub = app.alerts
        val prefs = org.mockito.Mockito.mock(android.content.SharedPreferences::class.java)
        val editor = org.mockito.Mockito.mock(android.content.SharedPreferences.Editor::class.java)
        org.mockito.Mockito.`when`(prefs.edit()).thenReturn(editor)
        org.mockito.Mockito.`when`(editor.clear()).thenReturn(editor)
        org.robolectric.util.ReflectionHelpers.setField(hub,"prefs",prefs)
        assertThrows(IllegalStateException::class.java) { hub.save(mapOf(Target.LOCAL to Route(true))) }
        assertTrue(hub.routes.value.isEmpty())
    }

    @Test fun distinctLocalNotificationsKeepClipAccessibleAfterStop() {
        val manager = app.getSystemService(NotificationManager::class.java)!!
        shadowOf(app).grantPermissions("android.permission.POST_NOTIFICATIONS")
        shadowOf(manager).setNotificationsEnabled(true)
        postLocal(app,entry.copy(kind=Kind.AUDIO,id=10),ByteArray(960044))
        postLocal(app,entry.copy(kind=Kind.STOP,id=11),null)
        assertEquals(2,manager.activeNotifications.size)
        assertTrue(manager.activeNotifications.any { it.notification.actions?.firstOrNull()?.title == "Play clip" })
    }

    @Test fun networkTransitionsAndPermissionLoss() {
        val watch = InternetWatch()
        fun read(time:Long,online:Boolean?) = watch.poll(time,1234, "s") { online }
        assertNull(read(0,false))
        assertNull(read(5000,true))
        assertNull(read(6000,false))
        assertNull(read(10000,null))
        assertEquals(Kind.INTERNET_LOST, read(15000,false)!!.kind)
        assertNull(read(20000,false))
        val recovery = read(25000,true)!!
        assertTrue(recovery.message().contains("lost at 1970-01-01T00:00:01.234Z"))
        assertNull(read(30000,true))
        assertEquals(Kind.INTERNET_LOST, read(35000,false)!!.kind)
        assertNotNull(interruption(recovery))
        val cm = org.mockito.Mockito.mock(android.net.ConnectivityManager::class.java)
        val caps = org.mockito.Mockito.mock(android.net.NetworkCapabilities::class.java)
        org.mockito.Mockito.`when`(caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)).thenReturn(true)
        org.mockito.Mockito.`when`(cm.getNetworkCapabilities(null)).thenReturn(caps).thenThrow(SecurityException())
        assertEquals(true,validatedInternet(cm))
        val offline = org.mockito.Mockito.mock(android.net.ConnectivityManager::class.java)
        org.mockito.Mockito.`when`(offline.getNetworkCapabilities(null))
            .thenReturn(org.mockito.Mockito.mock(android.net.NetworkCapabilities::class.java)).thenReturn(null)
        assertEquals(false,validatedInternet(offline))
        assertEquals(false,validatedInternet(offline))
        assertNull(validatedInternet(cm))
    }

    @Test fun perDestinationStatusAndMediaOptIn() {
        val base = Route(true,media=true)
        val start = Entry("s",Kind.ARMED,details="Accelerometer and power")
        assertTrue(base.describe(start).message().contains("Heartbeat off"))
        val opted = base.copy(heartbeat=true,minutes=17,beatPhotos=true,beatAudio=true)
        assertTrue(opted.describe(start).message().contains("Heartbeat every 17 min"))
        assertEquals(opted,decodeRoute(Target.LOCAL,opted.encode(Target.LOCAL,::deviceKey),::deviceKey))
        for (kind in listOf(Kind.PULSE_AUDIO,Kind.PULSE_FRONT,Kind.PULSE_REAR)) {
            assertFalse(base.allows(kind))
            assertTrue(opted.allows(kind))
            assertFalse(opted.copy(heartbeat=false).allows(kind))
            assertFalse(opted.copy(sources=setOf(Source.MOTION)).allows(kind))
        }
        val window = AudioWindow()
        assertNull(window.recent())
        window.add(ShortArray(480000){1},480000)
        window.add(shortArrayOf(2),1)
        val wav = window.recent()!!
        assertEquals(1,wav[44].toInt())
        assertEquals(2,wav[wav.size-2].toInt())
        window.clear()
        assertNull(window.recent())
    }


    @Test fun staleSignalsExpireIndependentlyByInputAndSession() {
        val hub = app.alerts
        hub.save(mapOf(Target.LOCAL to Route(true)))
        hub.activeSession = "s"
        val plan = hub.plan(Kind.MOTION)
        fun enqueue(detail:String) = log.enqueue(entry.copy(kind=Kind.SIGNAL,details=detail),plan).single()
        val front = enqueue("Front camera unavailable")
        val rear = enqueue("Rear camera unavailable")
        log.update(front.copy(state="Failed"))
        val restored = enqueue("Front camera restored")
        assertEquals("Expired",log.delivery(front.ticket).state)
        assertEquals(0,log.complete(front.ticket,"Retry"))
        assertEquals("Queued",log.delivery(rear.ticket).state)
        hub.deliver(log,front)
        hub.activeSession = null
        hub.deliver(log,rear)
        assertEquals("Expired",log.delivery(rear.ticket).state)
        log.enqueue(entry.copy(kind=Kind.STOP), emptyMap())
        assertEquals("Expired",log.delivery(restored.ticket).state)
        enqueue("Microphone unavailable")
        log.recover()
        assertTrue(log.pending().isEmpty())
    }

    @Test fun unknownHistorySurvivesReadRecoveryAndExpiry() {
        db.openHelper.writableDatabase.execSQL("INSERT INTO Entry(session,kind,time) VALUES ('future','FUTURE_KIND',1)")
        assertEquals("UNKNOWN",log.latest()!!.kind.name)
        log.recover()
        assertEquals(Kind.INTERRUPTED,log.latest()!!.kind)
        log.expire(2)
    }


    @Test fun delayedRetryIsHarmlessAfterExpiredSignalWasPruned() {
        val signal = entry.copy(kind=Kind.SIGNAL,time=1,details="Microphone unavailable")
        val job = log.enqueue(signal,mapOf(Target.LOCAL to "test")).single()
        log.enqueue(Entry("s",Kind.STOP,2),emptyMap())
        log.expire(3)
        assertNull(log.latest())
        app.alerts.deliver(log,job,1)
        assertTrue(log.pending().isEmpty())
    }
}
