package app.latchpin.android

import android.app.*
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.concurrent.futures.CallbackToFutureAdapter
import org.mockito.Mockito.*
import org.robolectric.util.ReflectionHelpers
import java.nio.ByteBuffer
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.*
import android.os.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.*
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class MonitorServiceTest {
    private val controller = Robolectric.buildService(MonitorService::class.java).create()
    private val service = controller.get()
    private val app = service.application as Latchpin
    private val notifications = service.getSystemService(NotificationManager::class.java)!!
    private val sensors = shadowOf(service.getSystemService(SensorManager::class.java)!!)
    private val sensor = ShadowSensor.newInstance(Sensor.TYPE_ACCELEROMETER)
    private val looper = shadowOf(Looper.getMainLooper())

    @Before fun setup() {
        sensors.addSensor(sensor)
        shadowOf(app.getSystemService(KeyguardManager::class.java)!!).setIsDeviceSecure(true)
        shadowOf(notifications).setNotificationsEnabled(true)
    }

    private fun command(action: String? = MonitorService.START) {
        val intent = action?.let { Intent(service, MonitorService::class.java).setAction(it).putExtra("session",app.sessionId) }
        assertEquals(Service.START_NOT_STICKY, service.onStartCommand(intent, 0, 1))
    }

    private fun tick(ms: Long = 1000) = looper.idleFor(ms, TimeUnit.MILLISECONDS)
    private fun event(x: Float, y: Float, z: Float, nanos: Long = SystemClock.elapsedRealtime() * 1_000_000) =
        SensorEventBuilder.newBuilder()
            .setSensor(sensor)
            .setTimestamp(nanos)
            .setValues(floatArrayOf(x, y, z))
            .build()

    private fun sample(value: Float) {
        sensors.sendSensorEventToListeners(event(0f, value, 0f))
    }

    private fun arm() {
        command()
        assertEquals(Status("Arming in 5 s", true), app.status.value)
        tick(3000)
        assertEquals("Arming in 2 s", app.status.value.text)
        repeat(10) { sample(10f); tick(20) }
        tick(1800)
        assertEquals("Monitoring", app.status.value.text)
        assertTrue(app.status.value.running)
        assertTrue(app.status.value.calibration.contains("Motion · rest 10.00 · noise 0.00 · trigger Δ 0.50 m/s²"))
    }

    @Test
    @org.robolectric.annotation.Config(sdk = [33])
    fun pixel7LaunchVersionKeepsMonitoringVisibleWithoutAndroid14ServiceType() {
        assertEquals(33, app.applicationInfo.minSdkVersion)
        arm()
        assertEquals(0, service.foregroundServiceType)
        val notice = notifications.activeNotifications.single().notification
        assertTrue(notice.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertTrue(notice.extras.getString(Notification.EXTRA_TEXT)!!.contains("Accelerometer and power"))
        command(MonitorService.STOP)
        assertOff()
    }

    @Test fun userSessionPersistsMotionAndStopsFromNotice() {
        assertNull(service.onBind(Intent()))
        arm()
        command() // Duplicate requests must not rearm.
        assertEquals(1, sensors.listeners.size)
        sensors.listeners.single().onAccuracyChanged(sensor, 3)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE, service.foregroundServiceType)
        val notice = notifications.activeNotifications.single().notification
        assertTrue(notice.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals("Latchpin is monitoring", notice.extras.getString(Notification.EXTRA_TITLE))
        assertTrue(notice.extras.getString(Notification.EXTRA_TEXT)!!.contains("Started "))
        assertEquals("Monitoring status", notifications.getNotificationChannel("monitor").name)
        assertEquals("ic_stat_latchpin", service.resources.getResourceEntryName(notice.smallIcon.resId))
        assertEquals(0xFF5CC8E6.toInt(), notice.color)
        assertEquals("Stop", notice.actions.single().title)
        assertTrue(notice.extras.getString(Notification.EXTRA_TEXT)!!.contains("Accelerometer and power"))
        notice.contentIntent.send()
        assertEquals(MainActivity::class.java.name, shadowOf(app).nextStartedActivity.component!!.className)
        sample(13f)
        tick(20)
        sample(14f)
        tick()
        notice.actions.single().actionIntent.send()
        assertEquals("app.latchpin.android.StopActivity",shadowOf(app).nextStartedActivity.component!!.className)
        assertNull(shadowOf(app).nextStartedService)
        assertTrue(app.status.value.running)
        command(MonitorService.STOP)
        assertOff()
        controller.destroy()
        val rows = rows(3)
        assertEquals(listOf(Kind.STOP, Kind.MOTION, Kind.START), rows.map { it.kind })
        assertEquals(1, rows.map { it.session }.distinct().size)
        assertEquals(4f, rows[1].delta)
        assertEquals(.5f, rows[1].threshold)
    }

    private fun rows(count: Int) = runBlocking {
        withTimeout(5000) { app.entries.first { it.size >= count } }
    }

    private fun assertOff() {
        assertFalse(app.status.value.running)
        assertTrue(shadowOf(service).isStoppedBySelf)
        assertEquals(emptyList<Int>(), notifications.activeNotifications.map { it.id })
        assertTrue(sensors.listeners.isEmpty())
    }

    @Test fun pendingHistorySwitchRejectsQueuedStart() {
        app.getSharedPreferences("history-location", 0).edit().putString("next", "old.db").commit()
        command()
        assertOff()
        assertTrue(app.status.value.text.contains("Restart Latchpin"))
        assertNull(app.sessionId)
    }

    @Test fun delayedHistoryApprovalCannotSwitchAnArmedSession() {
        arm()
        app.selectEarlier = { error("Should never select a history while armed") }
        app.requestReturn("old.db")
        val done = java.util.concurrent.CountDownLatch(1)
        app.write { done.countDown() }
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertTrue(app.status.value.running)
        command(MonitorService.STOP)
    }

    @Test fun noSensor() {
        sensors.removeSensor(sensor)
        command()
        assertOff()
        assertEquals("Accelerometer unavailable", app.status.value.text)
        assertEquals(Kind.UNAVAILABLE, rows(2).first().kind)
    }

    @Test fun invalidStartAndBlockedNotificationsStayOff() {
        command(null)
        command("unknown")
        shadowOf(notifications).setNotificationsEnabled(false)
        command()
        assertOff()
        assertTrue(app.status.value.text.contains("Enable monitoring"))
    }

    @Test fun promotionFailure() {
        shadowOf(service).setThrowInStartForeground(SecurityException())
        command()
        assertOff()
        assertTrue(app.status.value.text.startsWith("Unable to start"))
    }

    @Test fun notificationRevoked() {
        command()
        shadowOf(notifications).setNotificationsEnabled(false)
        tick()
        assertOff()
    }

    @Test fun dismissedWithOtherNotificationsRemaining() {
        command()
        notifications.cancel(1)
        notifications.notify(2, Notification.Builder(service, "monitor").build())
        tick()
        assertTrue(app.status.value.running)
        assertEquals(setOf(1,2), notifications.activeNotifications.map { it.id }.toSet())
    }

    @Test fun unusableSamples() {
        command()
        sample(Float.NaN)
        sample(0f)
        tick(5000)
        assertOff()
        assertTrue(app.status.value.text.contains("Sensors"))
    }

    @Test fun delayedCountdownCannotArmWithStaleCalibration() {
        command()
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(6))
        looper.idle()
        assertTrue(app.status.value.text.contains("No usable readings"))
        assertFalse(app.status.value.running)
        assertTrue(notifications.activeNotifications.none { it.id == 1 })
    }

    @Test fun staleMotionRecoversInTheSameSession() {
        arm()
        tick(5000)
        assertTrue(app.status.value.running)
        assertTrue(rows(2).first().details!!.contains("Accelerometer"))
        repeat(12) { sample(10f); tick() }
        assertTrue(rows(3).first().details!!.contains("restored"))
        command(MonitorService.STOP)
    }

    @Test fun unexpectedDestruction() {
        command()
        controller.destroy()
        assertFalse(app.status.value.running)
        assertEquals(Kind.INTERRUPTED, rows(2).first().kind)
        assertTrue(sensors.listeners.isEmpty())
    }

    @Test fun channelBelowVisibleImportancePreventsStart() {
        notifications.createNotificationChannel(NotificationChannel(
            "monitor", "Monitoring", NotificationManager.IMPORTANCE_MIN))
        command()
        assertOff()
    }

    @Test fun adapterPreservesAxesAndConvertsNanoseconds() {
        val readings = mutableListOf<Reading>()
        val adapter = Accelerometer(service.getSystemService(SensorManager::class.java)!!) { readings.add(it) }
        assertTrue(adapter.start())
        adapter.onSensorChanged(event(1f, -2f, 3f, 123456789L))
        adapter.stop()
        val reading = readings.single()
        assertEquals(123L, reading.ms)
        assertEquals(listOf(1f, -2f, 3f), listOf(reading.x, reading.y, reading.z))
        assertEquals(kotlin.math.sqrt(14f), reading.magnitude)
    }

    @Test fun nameOnArmingAndMonitoringPreservesStopAndInputDisclosure() {
        app.alerts.save(emptyMap(), "Garage")
        command()
        fun notice() = notifications.activeNotifications.single().notification
        assertTrue(notice().extras.getString(Notification.EXTRA_TITLE)!!.startsWith("Garage · Latchpin · Accelerometer"))
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        tick(1800)
        assertEquals("Garage · Latchpin is monitoring",notice().extras.getString(Notification.EXTRA_TITLE))
        assertTrue(notice().extras.getString(Notification.EXTRA_TEXT)!!.contains("Accelerometer and power"))
        assertEquals("Stop",notice().actions.single().title)
        command(MonitorService.STOP)
        assertTrue(notifications.activeNotifications.isEmpty())
    }

    @Test fun stopDuringCountdownIgnoresQueuedReadings() {
        command()
        val listener = sensors.listeners.single()
        command(MonitorService.STOP)
        listener.onSensorChanged(event(0f, 15f, 0f))
        tick(6000)
        assertOff()
        assertEquals(listOf(Kind.STOP, Kind.START), rows(2).map { it.kind })
    }

    private fun failWriter() {
        app.write { throw android.database.sqlite.SQLiteFullException() }
        runBlocking {
            withTimeout(5000) {
                while (!app.status.value.text.startsWith("Local log unavailable")) {
                    looper.idle()
                    delay(5)
                }
            }
        }
        assertTrue(app.failed)
        assertFalse(app.status.value.running)
        assertEquals(MonitorService::class.java.name, shadowOf(app).nextStoppedService.component!!.className)
    }

    @Test fun storageFailurePreventsStartAndPreservesErrorAcrossStop() {
        failWriter()
        val error = app.status.value
        command()
        assertOff()
        command(MonitorService.STOP)
        assertEquals(error, app.status.value)
    }

    @Test fun storageFailureDuringSessionPreservesErrorOnDestroy() {
        command()
        failWriter()
        val error = app.status.value
        controller.destroy()
        assertEquals(error, app.status.value)
        assertTrue(sensors.listeners.isEmpty())
    }

    @Test fun recoverInterruptedSessionOnceAndLimitResultsToNewest200() {
        app.write {
            repeat(201) { append(Entry("session", Kind.MOTION, it.toLong(), 4f, 2.5f)) }
            recover()
            recover()
        }
        val result = runBlocking {
            withTimeout(5000) { app.entries.first { it.firstOrNull()?.kind == Kind.INTERRUPTED } }
        }
        assertEquals(200, result.size)
        assertEquals(1, result.count { it.kind == Kind.INTERRUPTED })
        assertEquals(200L, result[1].time)
        assertEquals(2L, result.last().time)
    }

    private fun power(action: String, percent: Int) {
        shadowOf(service.getSystemService(BatteryManager::class.java)!!)
            .setIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY, percent)
        app.sendBroadcast(Intent(action))
        looper.idle()
    }

    @Test fun powerChangesOnlyWhileArmed() {
        command()
        power(Intent.ACTION_POWER_CONNECTED, 10)
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        tick(1800)
        val before = System.currentTimeMillis()
        power(Intent.ACTION_POWER_DISCONNECTED, 72)
        power(Intent.ACTION_POWER_CONNECTED, 71)
        val after = System.currentTimeMillis()
        command(MonitorService.STOP)
        power(Intent.ACTION_POWER_DISCONNECTED, 70)
        app.write { append(Entry("barrier", Kind.STOP)) }
        val events = runBlocking {
            withTimeout(5000) { app.entries.first { it.firstOrNull()?.session == "barrier" } }
        }.drop(1)
        assertEquals(listOf("STOP", "POWER_CONNECTED", "POWER_DISCONNECTED", "START"),
            events.map { it.kind.name })
        assertEquals(listOf(null, 71, 72, null), events.map { it.batteryPercent })
        assertEquals(1, events.map { it.session }.distinct().size)
        assertTrue(events.slice(1..2).all { it.time in before..after })
    }

    @Test fun powerEventLeavesSessionOpenForRecovery() {
        arm()
        power(Intent.ACTION_POWER_CONNECTED, Int.MIN_VALUE)
        app.write { recover() }
        val result = rows(2)
        assertNull(result.first { it.kind == Kind.POWER_CONNECTED }.batteryPercent)
        assertEquals("POWER_CONNECTED", result.first { it.kind != Kind.INTERRUPTED }.kind.name)
        assertEquals(Kind.INTERRUPTED, rows(3).first().kind)
    }

    @Test fun ignoreUnrelatedAndLatePowerCallbacksAndRejectImpossiblePercentages() {
        arm()
        val connected = Intent(Intent.ACTION_POWER_CONNECTED)
        val receiver = shadowOf(app).getReceiversForIntent(connected).single()
        receiver.onReceive(service, Intent("unrelated"))
        power(Intent.ACTION_POWER_DISCONNECTED, 101)
        command(MonitorService.STOP)
        assertFalse(shadowOf(app).hasReceiverForIntent(connected))
        receiver.onReceive(service, connected)
        app.write { append(Entry("barrier", Kind.STOP)) }
        val events = runBlocking {
            withTimeout(5000) { app.entries.first { it.firstOrNull()?.session == "barrier" } }
        }.drop(1)
        assertEquals(listOf(Kind.STOP, Kind.POWER_DISCONNECTED, Kind.START), events.map { it.kind })
        assertNull(events[1].batteryPercent)
    }

    @Test fun upgradePreservesExistingMotionAndAddsNullableBattery() {
        val name = "migration-test.db"
        app.openOrCreateDatabase(name, 0, null).use { db ->
            db.execSQL("CREATE TABLE Entry (session TEXT NOT NULL, kind TEXT NOT NULL, time INTEGER NOT NULL, " +
                "delta REAL, threshold REAL, id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL)")
            db.execSQL("INSERT INTO Entry VALUES ('old','MOTION',1234,4.0,2.5,1)")
            db.version = 1
        }
        val db = androidx.room.Room.databaseBuilder(app, EventDatabase::class.java, name).build()
        try {
            runBlocking(Dispatchers.IO) {
                val log = db.timeline()
                assertEquals(Entry("old", Kind.MOTION, 1234, 4f, 2.5f, 1L), log.latest())
                log.append(Entry("old", Kind.POWER_CONNECTED, batteryPercent = 100))
                assertEquals(100, log.latest()?.batteryPercent)
            }
        } finally {
            db.close()
            app.deleteDatabase(name)
        }
    }

    @Test fun noFallbackWhenSelectedMicrophoneDenied() {
        shadowOf(app).denyPermissions("android.permission.RECORD_AUDIO")
        service.onStartCommand(Intent(MonitorService.START).putExtra("mic", true), 0, 1)
        assertOff()
        assertTrue(app.status.value.text.contains("permission"))
    }

    private var amplitude = 8192
    private fun micSession() {
        shadowOf(app).grantPermissions("android.permission.RECORD_AUDIO")
        ShadowAudioRecord.setSource(object : ShadowAudioRecord.AudioRecordSource {
            override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                if (amplitude < 0) return amplitude
                data.fill(amplitude.toShort())
                return size
            }
        })
        service.onStartCommand(Intent(MonitorService.START).putExtra("mic", true), 0, 1)
    }

    @Test fun audioLevelOnlyAfterArmingWithCooldownAndStopsOnRevocation() {
        amplitude = 100
        micSession()
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE, service.foregroundServiceType)
        val notice = notifications.activeNotifications.single().notification
        assertTrue(notice.extras.getString(Notification.EXTRA_TITLE)!!.contains("Microphone"))
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        amplitude = 100
        tick(2000)
        amplitude = 8192
        tick(600)
        val level = rows(2).first()
        assertEquals("AUDIO", level.kind.name)
        assertEquals(-12.04f, level.delta!!, 0.02f)
        assertEquals(-49.89f, level.threshold!!, .02f)
        shadowOf(app).denyPermissions("android.permission.RECORD_AUDIO")
        tick()
        assertOff()
        assertEquals(listOf("UNAVAILABLE", "AUDIO", "START"), rows(3).map { it.kind.name })
    }

    @Test fun micReadFailureStopsSession() {
        amplitude = -1
        micSession()
        tick(250)
        assertOff()
    }

    @Test fun zeroedMicFailsClosed() {
        amplitude = 0
        micSession()
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        tick(2000)
        assertOff()
        assertEquals(Kind.UNAVAILABLE, rows(2).first().kind)
    }

    @Test fun deniedCameraNeverOpensSensor() {
        shadowOf(app).denyPermissions("android.permission.CAMERA")
        service.onStartCommand(Intent(MonitorService.START).putExtra("lens", "REAR"), 0, 1)
        assertOff()
    }

    @Test fun stoppingDuringCameraInitializationNeverRestarts() {
        shadowOf(app).grantPermissions("android.permission.CAMERA")
        service.onStartCommand(Intent(MonitorService.START).putExtra("lens", "REAR"), 0, 1)
        val title = notifications.activeNotifications.single().notification.extras.getString(Notification.EXTRA_TITLE)
        assertTrue(title!!.contains("Rear camera"))
        command(MonitorService.STOP)
        tick(6000)
        assertOff()
        assertEquals(listOf(Kind.STOP, Kind.START), rows(2).map { it.kind })
    }

    @Test fun cameraCannotRemainArmedWithoutFrames() {
        val provider = mock(ProcessCameraProvider::class.java, RETURNS_DEEP_STUBS)
        service.cameraProvider = { CallbackToFutureAdapter.getFuture { it.set(provider); "no frames" } }
        shadowOf(app).grantPermissions("android.permission.CAMERA")
        service.onStartCommand(Intent(MonitorService.START).putExtra("lens", "FRONT"), 0, 1)
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        tick(2000)
        assertOff()
        assertTrue(app.status.value.text.contains("camera signal"))
        assertEquals(Kind.UNAVAILABLE, rows(2).first().kind)
    }

    private fun frame(luma: Int, changed: Int = 0): ImageProxy {
        val image = mock(ImageProxy::class.java)
        val plane = mock(ImageProxy.PlaneProxy::class.java)
        `when`(image.width).thenReturn(32)
        `when`(image.height).thenReturn(24)
        `when`(plane.pixelStride).thenReturn(2)
        `when`(plane.rowStride).thenReturn(72)
        val bytes = ByteArray(72 * 24)
        for (y in 0 until 24) for (x in 0 until 32) bytes[y * 72 + x * 2] = (if (y * 32 + x < changed) 200 else luma).toByte()
        `when`(plane.buffer).thenReturn(ByteBuffer.wrap(bytes))
        `when`(image.planes).thenReturn(arrayOf(plane))
        val info = mock(androidx.camera.core.ImageInfo::class.java)
        `when`(info.rotationDegrees).thenReturn(90)
        `when`(image.imageInfo).thenReturn(info)
        `when`(image.toBitmap()).thenReturn(android.graphics.Bitmap.createBitmap(32,24,android.graphics.Bitmap.Config.ARGB_8888))
        return image
    }

    @Test fun rearCameraChangesProduceLocalEventsAndReleaseFrames() {
        val provider = mock(ProcessCameraProvider::class.java, RETURNS_DEEP_STUBS)
        service.cameraProvider = { CallbackToFutureAdapter.getFuture { it.set(provider); "ready" } }
        shadowOf(app).grantPermissions("android.permission.CAMERA")
        service.onStartCommand(Intent(MonitorService.START).putExtra("lens", "REAR"), 0, 1)
        looper.idle()
        val bind = mockingDetails(provider).invocations.single { it.method.name == "bindToLifecycle" }
        assertEquals(CameraSelector.DEFAULT_BACK_CAMERA, bind.arguments[1])
        val analysis = bind.arguments[2] as ImageAnalysis
        val analyzer = ReflectionHelpers.getField<ImageAnalysis.Analyzer>(analysis, "mSubscribedAnalyzer")
        fun send(luma: Int) {
            val image = frame(luma)
            analyzer.analyze(image)
            verify(image).close()
        }
        send(80)
        send(200) // too early
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        repeat(4) { send(80); tick(250) }
        tick(800)
        send(190)
        tick(250)
        send(16) // dark frame within cooldown
        tick(250)
        send(80)
        tick(500)
        assertEquals(100f, rows(2).first().delta)
        command(MonitorService.STOP)
        send(200)
        verify(provider).unbind(analysis)
        assertEquals(listOf("STOP", "REAR_CAMERA", "START"), rows(3).map { it.kind.name })
    }

    @Test fun cameraBindingFailureStopsBothInputs() {
        val provider = mock(ProcessCameraProvider::class.java) { throw IllegalArgumentException("No front lens") }
        service.cameraProvider = { CallbackToFutureAdapter.getFuture { it.set(provider); "ready" } }
        shadowOf(app).grantPermissions("android.permission.CAMERA", "android.permission.RECORD_AUDIO")
        service.onStartCommand(Intent(MonitorService.START).putExtra("lens", "FRONT").putExtra("mic", true), 0, 1)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA,
            service.foregroundServiceType)
        looper.idle()
        assertOff()
        assertEquals(Kind.UNAVAILABLE, rows(2).first().kind)
    }

    @Test fun micLosingSignalDoesNotStopMotion() {
        micSession()
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        tick(2000)
        amplitude = 0
        repeat(8) { sample(10f); tick() }
        assertTrue(app.status.value.running)
        assertTrue(rows(2).first().details!!.contains("Microphone"))
        amplitude = 100
        repeat(12) { sample(10f); tick() }
        assertTrue(rows(3).first().details!!.contains("restored"))
        amplitude = -1
        tick()
        assertTrue(app.status.value.running)
        assertTrue(rows(4).first().details!!.contains("Microphone"))
        command(MonitorService.STOP)
    }

    @Test fun closingAnUnstartedRecorderIsSafe() {
        val mic = SoundMonitor()
        mic.close()
        assertTrue(mic.stale(0))
    }

    @Test fun stopBeforeProviderResolvesDoesNotBind() {
        val provider = mock(ProcessCameraProvider::class.java)
        lateinit var promise: CallbackToFutureAdapter.Completer<ProcessCameraProvider>
        val realSource = service.cameraProvider
        service.cameraProvider = {
            CallbackToFutureAdapter.getFuture { promise = it; "pending" }
        }
        shadowOf(app).grantPermissions("android.permission.CAMERA")
        service.onStartCommand(Intent(MonitorService.START).putExtra("lens", "FRONT"), 0, 1)
        command(MonitorService.STOP)
        promise.set(provider)
        looper.idle()
        verifyNoInteractions(provider)
        service.cameraProvider = realSource
        assertOff()
    }

    @Test fun lostAndMalformedCameraInput() {
        var failed = false
        val monitor = CameraMonitor({ _, _ -> fail("unexpected change") }, { failed = true }) { _,_ -> }
        monitor.analyze(frame(75))
        assertFalse(monitor.stale(SystemClock.elapsedRealtime()))
        tick(5100)
        assertTrue(monitor.stale(SystemClock.elapsedRealtime()))
        val bad = mock(ImageProxy::class.java)
        `when`(bad.planes).thenReturn(emptyArray())
        monitor.analyze(bad)
        assertTrue(failed)
        verify(bad).close()
        monitor.close()
    }

    @Test fun countdownUpdatesExistingNotificationWithoutPromotingAgain() {
        micSession()
        // Android may reject a new while-in-use promotion after the user presses Home.
        shadowOf(service).setThrowInStartForeground(SecurityException("No longer visible"))
        tick()
        assertEquals("Arming in 4 s", notifications.activeNotifications.single().notification
            .extras.getString(Notification.EXTRA_TEXT))
        notifications.cancel(1)
        tick()
        assertTrue(app.status.value.running)
        shadowOf(notifications).setNotificationsEnabled(false)
        tick()
        assertOff()
        assertEquals(Kind.UNAVAILABLE, rows(2).first().kind)
    }
    private val cameraState = androidx.lifecycle.MutableLiveData<androidx.camera.core.CameraState>()
    private fun pair(supported: Boolean = true, reject: Boolean = false, threshold: Int? = null): ProcessCameraProvider {
        fun info(facing: Int, selector: CameraSelector) = mock(androidx.camera.core.CameraInfo::class.java).also {
            `when`(it.cameraState).thenReturn(cameraState)
            `when`(it.lensFacing).thenReturn(facing)
            `when`(it.cameraSelector).thenReturn(selector)
        }
        val front = info(CameraSelector.LENS_FACING_FRONT, CameraSelector.DEFAULT_FRONT_CAMERA)
        val back = info(CameraSelector.LENS_FACING_BACK, CameraSelector.DEFAULT_BACK_CAMERA)
        val provider = mock(ProcessCameraProvider::class.java)
        val pairs = mutableListOf(listOf(front, front), listOf(back, back))
        if (supported) pairs.add(listOf(back, front))
        `when`(provider.availableConcurrentCameraInfos).thenReturn(pairs)
        if (reject) doThrow(IllegalArgumentException()).`when`(provider).bindToLifecycle(anyList())
        service.cameraProvider = { CallbackToFutureAdapter.getFuture { it.set(provider); "ready" } }
        shadowOf(app).grantPermissions("android.permission.CAMERA")
        val start = Intent(MonitorService.START).putExtra("lens", "BOTH")
        if (threshold != null) start.putExtra("cameraPercent", threshold).putExtra("margin", 50)
        service.onStartCommand(start, 0, 1)
        looper.idle()
        return provider
    }

    @Test fun noPairNeverBindsSeparateCameras() {
        val provider = pair(false)
        assertOff()
        assertTrue(app.status.value.text.contains("Dual cameras"))
        assertFalse(mockingDetails(provider).invocations.any { it.method.name == "bindToLifecycle" })
    }

    @Test fun rejectedConcurrentBindingReleasesBoth() {
        val provider = pair(reject = true)
        assertOff()
        verify(provider).unbindAll()
        assertTrue(app.status.value.text.contains("Dual cameras"))
    }

    @Suppress("UNCHECKED_CAST")
    private fun feeds(provider: ProcessCameraProvider): Map<CameraSelector, ImageAnalysis.Analyzer> {
        val bind = mockingDetails(provider).invocations.last { it.method.name == "bindToLifecycle" }
        val configs = bind.arguments.single() as List<androidx.camera.core.ConcurrentCamera.SingleCameraConfig>
        return configs.associate {
            it.cameraSelector to ReflectionHelpers.getField(it.useCaseGroup.useCases.single(), "mSubscribedAnalyzer")
        }
    }

    @Test fun bothFeedsPublishRotatedViewsAndIndependentEventsUntilStop() {
        val provider = pair()
        val feeds = feeds(provider)
        val front = feeds.getValue(CameraSelector.DEFAULT_FRONT_CAMERA)
        val rear = feeds.getValue(CameraSelector.DEFAULT_BACK_CAMERA)
        assertTrue(notifications.activeNotifications.single().notification.extras.getString(Notification.EXTRA_TITLE)!!.contains("Front + rear"))
        front.analyze(frame(90))
        assertTrue(app.live.frames.isEmpty())
        app.live.visible = true
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        front.analyze(frame(90))
        rear.analyze(frame(120))
        assertEquals(2, app.live.frames.size)
        assertTrue(app.live.frames.getValue(Lens.FRONT).height > app.live.frames.getValue(Lens.FRONT).width)
        repeat(4) {
            tick(250)
            front.analyze(frame(if (it % 2 == 0) 130 else 90))
            rear.analyze(frame(120))
        }
        tick(800)
        front.analyze(frame(170))
        rear.analyze(frame(70))
        assertEquals(listOf("REAR_CAMERA","FRONT_CAMERA","START"), rows(3).map { it.kind.name })
        assertEquals(15f, rows(3)[0].threshold!!, .001f)
        assertEquals(15f, rows(3)[1].threshold!!, .001f)
        tick(250)
        rear.analyze(frame(16))
        assertEquals(setOf(Lens.FRONT,Lens.REAR), app.live.frames.keys.toSet())
        command(MonitorService.STOP)
        verify(provider).unbindAll()
        front.analyze(frame(100))
        assertTrue(app.live.frames.isEmpty())
    }

    @Test fun missingSecondFeedStopsWholeSession() {
        feeds(pair()).getValue(CameraSelector.DEFAULT_FRONT_CAMERA).analyze(frame(85))
        tick(5000)
        assertOff()
        assertTrue(app.status.value.text.contains("Rear camera"))
    }

    @Test fun quietSoundAlsoAppearsBeforeThresholdAndClearsOnStop() {
        amplitude = 100
        micSession()
        tick(250)
        assertEquals(-50.31f, app.live.levels.last()!!, .02f)
        command(MonitorService.STOP)
        assertTrue(app.live.levels.all { it == null })
    }

    @Test fun malformedSecondCameraReleasesFirstAndClearsPreview() {
        app.live.visible = true
        val provider = pair()
        val cameras = feeds(provider)
        cameras.getValue(CameraSelector.DEFAULT_FRONT_CAMERA).analyze(frame(75))
        val bad = mock(ImageProxy::class.java)
        `when`(bad.planes).thenReturn(emptyArray())
        cameras.getValue(CameraSelector.DEFAULT_BACK_CAMERA).analyze(bad)
        verify(bad).close()
        assertOff()
        assertTrue(app.status.value.text.contains("Rear camera unavailable"))
        assertTrue(app.live.frames.isEmpty())
        verify(provider).unbindAll()
    }

    @Test fun marginChangesMotionAndNewSessionRecalibrates() {
        service.onStartCommand(Intent(MonitorService.START).putExtra("margin", 10), 0, 1)
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        tick(1800)
        for (v in listOf(10.9f, 10.9f, 11f, 11f)) { sample(v); tick(20) }
        assertEquals(1f, rows(2).first().threshold)
        command(MonitorService.STOP)
        arm()
        sample(10.5f)
        tick(20)
        sample(10.5f)
        assertEquals(.5f, rows(5).first().threshold)
    }

    @Test fun tooFewComparisonsOnOneLensCannotArm() {
        val cameras = feeds(pair())
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        repeat(4) {
            cameras.getValue(CameraSelector.DEFAULT_FRONT_CAMERA).analyze(frame(70))
            tick(250)
        }
        cameras.getValue(CameraSelector.DEFAULT_BACK_CAMERA).analyze(frame(70))
        tick(800)
        assertOff()
        assertTrue(app.status.value.text.contains("Rear camera"))
        assertEquals(listOf(Kind.UNAVAILABLE, Kind.START), rows(2).map { it.kind })
    }

    @Test fun clippedBackgroundCannotArm() {
        amplitude = 32767
        micSession()
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        tick(1800)
        assertOff()
        assertTrue(app.status.value.text.contains("Sound"))
    }
    @Test fun lateCalibrationSampleCannotMoveAnArmedThreshold() {
        arm()
        sensors.sendSensorEventToListeners(event(0f, 30f, 0f, (SystemClock.elapsedRealtime() - 100) * 1_000_000))
        sample(10.5f)
        tick(20)
        sample(10.5f)
        command(MonitorService.STOP)
        val results = runBlocking { withTimeout(5000) { app.entries.first { it.firstOrNull()?.kind == Kind.STOP } } }
        assertEquals(listOf(Kind.STOP, Kind.MOTION, Kind.START), results.map { it.kind })
        assertEquals(.5f, results[1].threshold)
    }

    @Test fun inputsAtDeadlineWaitForValidationAndCannotContaminateBaseline() {
        val cameras = feeds(pair())
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        repeat(4) {
            cameras.values.forEach { it.analyze(frame(90)) }
            tick(250)
        }
        ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(800))
        sample(14f)
        cameras.values.forEach { it.analyze(frame(180)) }
        looper.idle()
        assertTrue(app.status.value.calibration.contains("Front camera · trigger 15% changed"))
        assertTrue(app.status.value.calibration.contains("Rear camera · trigger 15% changed"))
        assertFalse(app.status.value.calibration.contains("Sound"))
        tick(20)
        sample(14f)
        command(MonitorService.STOP)
        assertEquals(listOf(Kind.STOP, Kind.START), rows(2).map { it.kind })
    }

    @Test fun microphoneWindowExcludesWarmupAndKeepsQuietLevelsBelowMargin() {
        amplitude = 12000
        micSession()
        tick(2900)
        amplitude = 1000
        tick(100)
        repeat(10) { sample(10f); tick(20) }
        tick(1800)
        assertTrue(app.status.value.calibration.contains("Sound · baseline -30.31 · trigger -29.89 dBFS"))
        assertEquals(-29.89f, app.status.value.soundGuide!!.trigger, .01f)
        amplitude = 1049
        tick(600)
        amplitude = 1051
        tick(200)
        command(MonitorService.STOP)
        val results = rows(3)
        assertEquals(listOf(Kind.STOP, Kind.AUDIO, Kind.START), results.map { it.kind })
        assertEquals(-29.88f, results[1].delta!!, .01f)
        assertTrue(app.status.value.calibration.isEmpty())
    }

    private fun verifyCameraCutoff(setting: Int?, cutoff: Float, points: Int) {
        val cameras = feeds(pair(threshold = setting))
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        repeat(4) {
            cameras.values.forEach { it.analyze(frame(80)) }
            tick(250)
        }
        tick(800)
        val front = cameras.getValue(CameraSelector.DEFAULT_FRONT_CAMERA)
        val rear = cameras.getValue(CameraSelector.DEFAULT_BACK_CAMERA)
        front.analyze(frame(80, points - 1))
        rear.analyze(frame(80, points))
        tick(250)
        front.analyze(frame(80, points - 1))
        command(MonitorService.STOP)
        val events = runBlocking { withTimeout(5000) { app.entries.first { it.firstOrNull()?.kind == Kind.STOP } } }
        assertEquals(listOf(Kind.STOP, Kind.REAR_CAMERA, Kind.START), events.map { it.kind })
        assertEquals(cutoff, events[1].threshold)
        assertEquals(100f * points / 768, events[1].delta)
    }

    @Test fun defaultCameraCutoffRequires116ChangedPoints() = verifyCameraCutoff(null, 15f, 116)
    @Test fun customCameraCutoffInclusiveAndIndependentOfMotionMargin() = verifyCameraCutoff(25, 25f, 192)
    @Test fun invalidCameraCutoffFallsBackToFifteen() = verifyCameraCutoff(0, 15f, 116)

    @Test fun lifecycleAndHeartbeatOnlyWhileArmed() {
        app.alerts.save(mapOf(Target.LOCAL to Route(true, heartbeat=true, minutes=1)))
        command()
        tick(1500)
        command(MonitorService.STOP)
        arm()
        repeat(59) { sample(10f); tick() }
        val first = rows(4)
        assertEquals(Kind.ARMED, first.first().kind)
        assertEquals(1,first.count { it.kind == Kind.ARMED })
        sample(10f)
        tick()
        command(MonitorService.STOP)
        tick(61000)
        assertEquals(listOf(Kind.STOP,Kind.HEARTBEAT,Kind.ARMED,Kind.START,Kind.STOP,Kind.START), rows(6).map { it.kind })
        val tickets = finishedAlerts()
        assertEquals(setOf(Kind.STOP, Kind.HEARTBEAT, Kind.ARMED),tickets.map { it.kind }.toSet())
    }

    private fun finishedAlerts(count: Int = 3) = runBlocking {
        withTimeout(5000) { app.receipts.first { it.size == count && it.none { item -> item.state == "Queued" } } }
    }

    @Test fun explicitCameraAttachmentUsesTriggerFrame() {
        app.alerts.save(mapOf(Target.LOCAL to Route(true, media = true)))
        val feeds = feeds(pair())
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        repeat(4) {
            feeds.values.forEach { it.analyze(frame(90)) }
            tick(250)
        }
        tick(800)
        feeds.getValue(CameraSelector.DEFAULT_FRONT_CAMERA).analyze(frame(180))
        val entry = rows(3).first()
        assertEquals(Kind.FRONT_CAMERA,entry.kind)
        runBlocking { withTimeout(5000) { while (app.alerts.attachment(entry.id) == null) delay(10) } }
        assertNotNull(app.alerts.attachment(entry.id))
        val image = frame(80)
        `when`(image.toBitmap()).thenThrow(IllegalStateException())
        assertNull(snapshot(image))
        command(MonitorService.STOP)
        finishedAlerts()
    }

    @Test fun optedInAudioAttachesThirtySeconds() {
        app.alerts.save(mapOf(Target.LOCAL to Route(true,media=true)))
        amplitude = 200
        micSession()
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        repeat(6) { sample(10f); tick() }
        amplitude = 12000
        tick(100)
        amplitude = 200
        val audio = rows(3).first()
        assertEquals(Kind.AUDIO,audio.kind)
        assertNull(app.alerts.attachment(audio.id))
        repeat(8) { sample(10f); tick() }
        runBlocking { withTimeout(5000) { while (app.alerts.attachment(audio.id) == null) delay(10) } }
        assertEquals(960044,app.alerts.attachment(audio.id)!!.size)
        command(MonitorService.STOP)
        finishedAlerts()
    }

    @Test fun failedCompressionOmitsMediaAndNotificationNamesEnabledCapture() {
        val image = frame(100)
        val broken = mock(android.graphics.Bitmap::class.java)
        mockStatic(android.graphics.Bitmap::class.java).use { factory ->
            factory.`when`<android.graphics.Bitmap> { android.graphics.Bitmap.createBitmap(
                org.mockito.ArgumentMatchers.any(android.graphics.Bitmap::class.java), anyInt(), anyInt(), anyInt(), anyInt(),
                org.mockito.ArgumentMatchers.any(android.graphics.Matrix::class.java), anyBoolean()) }.thenReturn(broken)
            assertNull(snapshot(image))
        }
        app.alerts.save(mapOf(Target.LOCAL to Route(true,media=true)))
        micSession()
        assertTrue(notifications.activeNotifications.single().notification.extras.getString(Notification.EXTRA_TITLE)!!.contains("attachments"))
        command(MonitorService.STOP)
        assertNull(app.alerts.activeSession)
    }

    @Test fun startAndHeartbeatReportActualConfiguration() {
        app.alerts.save(mapOf(Target.LOCAL to Route(true,heartbeat=true,minutes=1)))
        arm()
        shadowOf(service.getSystemService(BatteryManager::class.java)!!)
            .setIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY, 57)
        repeat(60) { sample(10f); tick() }
        assertTrue(rows(3).first().details!!.contains("Battery 57%"))
        runBlocking { withTimeout(5000) { app.receipts.first { it.size == 2 && it.all { r -> r.state=="Posted" } } } }
        val texts = notifications.activeNotifications.filter { it.id != 1 }.map {
            it.notification.extras.getString(Notification.EXTRA_TEXT)!!
        }
        assertEquals(2,texts.size)
        for (text in texts) {
            assertTrue(text,text.contains("Accelerometer and power"))
            assertTrue(text,text.contains("Heartbeat every 1 min"))
            assertFalse(text.contains("Microphone"))
        }
        command(MonitorService.STOP)
        finishedAlerts(3)
    }

    @Test fun validatedNetworkIsObservableWithoutAnExternalProbe() {
        assertEquals(android.content.pm.PackageManager.PERMISSION_GRANTED,
            app.packageManager.checkPermission("android.permission.ACCESS_NETWORK_STATE",app.packageName))
    }


    @Test fun outageOnceThenAlertOnRecoveryAndOnlyWhileArmed() {
        service.internet()
        var connected = true
        var checks = 0
        service.internet = { checks++; connected }
        app.alerts.save(mapOf(Target.LOCAL to Route(true)))
        arm()
        assertEquals(1,checks)
        connected = false
        repeat(10) { sample(10f); tick() }
        assertEquals(listOf(Kind.INTERNET_LOST,Kind.ARMED,Kind.START),rows(3).map { it.kind })
        assertEquals(1,runBlocking { app.receipts.first() }.size)
        connected = true
        repeat(5) { sample(10f); tick() }
        assertEquals(Kind.INTERNET_RESTORED,rows(4).first().kind)
        command(MonitorService.STOP)
        val jobs = finishedAlerts()
        assertEquals(1,jobs.count { it.kind == Kind.INTERNET_RESTORED })
        val notice = notifications.activeNotifications.map { it.notification.extras.getString(Notification.EXTRA_TEXT)!! }
        assertTrue(notice.any { it.contains("Internet restored") && it.contains("lost at") })
        tick(10000)
        assertEquals(4,checks)
    }

    @Test fun heartbeatAudioUsesPreviousThirtySecondsWithoutEnablingSoundEventMedia() {
        app.alerts.save(mapOf(Target.LOCAL to Route(true,heartbeat=true,minutes=1,beatAudio=true)))
        amplitude = 200
        micSession()
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        repeat(62) { sample(10f); tick() }
        val audio = rows(4).single { it.kind == Kind.PULSE_AUDIO }
        runBlocking { withTimeout(5000) { while (app.alerts.attachment(audio.id)==null) delay(10) } }
        assertEquals(960044,app.alerts.attachment(audio.id)!!.size)
        assertTrue(audio.details!!.contains("Microphone"))
        assertFalse(app.alerts.wantsMedia(Source.SOUND))
        amplitude = 12000
        tick(100)
        val soundEvent = rows(5).first()
        assertEquals(Kind.AUDIO,soundEvent.kind)
        command(MonitorService.STOP)
        finishedAlerts(5)
        assertNull(app.alerts.attachment(soundEvent.id))
    }

    @Test fun heartbeatPhotosUseNextFrameOfEachActiveLensWithoutMotion() {
        app.alerts.save(mapOf(Target.LOCAL to Route(true,heartbeat=true,minutes=1,beatPhotos=true)))
        val feeds = feeds(pair())
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        repeat(4) {
            feeds.values.forEach { it.analyze(frame(90)) }
            tick(250)
        }
        repeat(63) {
            sample(10f)
            feeds.values.forEach { it.analyze(frame(90)) }
            tick()
        }
        val pictures = rows(5).take(2)
        assertEquals(setOf(Kind.PULSE_FRONT,Kind.PULSE_REAR),pictures.map { it.kind }.toSet())
        for (pic in pictures) {
            runBlocking { withTimeout(5000) { while (app.alerts.attachment(pic.id)==null) delay(10) } }
            assertTrue(pic.details!!.contains("Front + rear"))
        }
        command(MonitorService.STOP)
        finishedAlerts(5)
    }


    @Test fun eventConsentDoesNotAllowHeartbeatCapture() {
        shadowOf(service.getSystemService(BatteryManager::class.java)!!)
            .setIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY, 101)
        app.alerts.save(mapOf(Target.LOCAL to Route(true,media=true,heartbeat=true,minutes=1)))
        amplitude = 200
        micSession()
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        repeat(62) { sample(10f); tick() }
        val pulse = rows(3).first()
        assertEquals(Kind.HEARTBEAT,pulse.kind)
        assertFalse(pulse.details!!.contains("Battery"))
        command(MonitorService.STOP)
        finishedAlerts()
        assertNull(app.alerts.attachment(pulse.id))
    }


    @Test fun staleOrUnconfirmedStopCannotEndCurrentSession() {
        arm()
        service.onStartCommand(Intent(MonitorService.STOP),0,1)
        assertTrue(app.status.value.running)
        service.onStartCommand(Intent(MonitorService.STOP).putExtra("session","old"),0,1)
        assertTrue(app.status.value.running)
        command(MonitorService.STOP)
        assertOff()
    }


    @Test fun removingLockEndsCaptureEvenWhenArmed() {
        arm()
        shadowOf(app.getSystemService(KeyguardManager::class.java)!!).setIsDeviceSecure(false)
        tick()
        assertOff()
        assertTrue(app.status.value.text.contains("screen lock"))
        assertEquals("Android screen lock removed",rows(2).first().details)
        command()
        assertOff()
    }

    @Test fun failureSendsStandaloneWarningOnlyWhenArmed() {
        app.alerts.save(mapOf(Target.LOCAL to Route(true)))
        arm()
        failWriter()
        runBlocking { withTimeout(2000) {
            while (notifications.activeNotifications.none { it.notification.extras.getString(Notification.EXTRA_TEXT)?.contains("local storage") == true }) delay(10)
        } }
        assertEquals("events",notifications.activeNotifications.single {it.tag=="latchpin-event-0"}.notification.channelId)
        controller.destroy()
    }


    @Test fun failedRepostShutsDown() {
        for (throws in listOf(true,false)) {
            command()
            notifications.cancel(1)
            val mockManager = mock(NotificationManager::class.java)
            val other = mock(android.service.notification.StatusBarNotification::class.java)
            `when`(mockManager.activeNotifications).thenReturn(arrayOf(other))
            if (throws) doThrow(SecurityException()).`when`(mockManager).notify(eq(1),any(Notification::class.java))
            ReflectionHelpers.setField(service,"notifications\$delegate", lazy { mockManager })
            tick()
            if (!throws) tick()
            assertFalse(app.status.value.running)
            ReflectionHelpers.setField(service,"notifications\$delegate", lazy { notifications })
        }
    }


    @Test fun fullDiskInDeliveryWorkerEndsSessionAndWarnsOnce() {
        arm()
        val job=Delivery(23,Target.LOCAL,"old",Kind.MOTION)
        val disk=mock(Timeline::class.java)
        `when`(disk.pendingEvent(job.ticket)).thenThrow(android.database.sqlite.SQLiteFullException())
        app.alerts.deliver(disk,job)
        runBlocking { withTimeout(5000) {
            while (!app.failed || notifications.activeNotifications.none { it.tag=="latchpin-event-0" }) {
                looper.idle()
                delay(10)
            }
        } }
        assertTrue(app.status.value.text.contains("Free up storage"))
        assertEquals(1,notifications.activeNotifications.count { it.tag=="latchpin-event-0" })
        assertEquals("monitor",notifications.activeNotifications.single {it.tag=="latchpin-event-0"}.notification.channelId)
        controller.destroy()
    }


    @Test fun blackFeedArmsKeepsSendingPhotosAndRecoversWithoutStoppingOtherInputs() {
        app.alerts.save(mapOf(Target.LOCAL to Route(true,media=true,heartbeat=true,minutes=1,beatPhotos=true)))
        val feeds=feeds(pair())
        val front=feeds.getValue(CameraSelector.DEFAULT_FRONT_CAMERA)
        val rear=feeds.getValue(CameraSelector.DEFAULT_BACK_CAMERA)
        app.live.visible=true
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        repeat(6) { front.analyze(frame(0)); rear.analyze(frame(100)); tick(250) }
        tick(300)
        assertTrue(app.status.value.running)
        assertTrue(rows(2).first().details!!.contains("Front camera · Dark"))
        repeat(62) {
            sample(10f)
            front.analyze(frame(0))
            rear.analyze(frame(if(it<2) 100 else 16))
            tick()
        }
        assertTrue(app.status.value.running)
        val events=rows(6)
        assertEquals(1,events.count { it.kind==Kind.REAR_CAMERA })
        assertEquals(0,events.count { it.kind==Kind.FRONT_CAMERA })
        val photo=events.single { it.kind==Kind.PULSE_FRONT }
        runBlocking { withTimeout(5000) { while(app.alerts.attachment(photo.id)==null) delay(10) } }
        assertTrue(photo.details!!.contains("Rear camera · Dark"))
        front.analyze(frame(120))
        assertEquals(Kind.FRONT_CAMERA,rows(7).first().kind)
        shadowOf(app).denyPermissions("android.permission.CAMERA")
        tick()
        assertFalse(app.status.value.running)
        assertTrue(app.live.frames.isEmpty())
    }

    @Test fun transientDeliveryLockDoesNotStopCapture() {
        arm()
        val job=Delivery(23,Target.LOCAL,"old",Kind.MOTION)
        val disk=mock(Timeline::class.java)
        `when`(disk.pendingEvent(job.ticket)).thenThrow(android.database.sqlite.SQLiteDatabaseLockedException())
        app.alerts.deliver(disk,job)
        val barrier=java.util.concurrent.CountDownLatch(1)
        app.write { barrier.countDown() }
        assertTrue(barrier.await(2,TimeUnit.SECONDS))
        assertTrue(app.status.value.running)
        command(MonitorService.STOP)
    }

    @Test fun asynchronousRepostCanAppearOneTickLater() {
        arm()
        val manager=mock(NotificationManager::class.java)
        val notice=notifications.activeNotifications.single()
        `when`(manager.activeNotifications).thenReturn(emptyArray(),emptyArray(),arrayOf(notice))
        ReflectionHelpers.setField(service,"notifications\$delegate",lazy { manager })
        tick()
        assertTrue(app.status.value.running)
        tick()
        assertTrue(app.status.value.running)
        verify(manager,times(1)).notify(eq(1),any(Notification::class.java))
        command(MonitorService.STOP)
    }


    @Test fun failedStopWriteStillWarnsAfterServiceCleanup() {
        arm()
        val held=java.util.concurrent.CountDownLatch(1)
        app.write {
            (app as TestLatchpin).db.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER reject_end BEFORE INSERT ON Entry WHEN NEW.kind='STOP' BEGIN SELECT RAISE(ABORT,'full'); END")
            held.await(3,TimeUnit.SECONDS)
        }
        command(MonitorService.STOP)
        assertNull(app.alerts.activeSession)
        held.countDown()
        runBlocking { withTimeout(2500) {
            while (notifications.activeNotifications.none { it.tag=="latchpin-event-0" }) {
                looper.idle()
                delay(10)
            }
        } }
        assertTrue(app.failed)
    }

    @Test fun stalledFrontCameraLeavesRearAlertsAndHeartbeatRunning() {
        app.alerts.save(mapOf(Target.LOCAL to Route(true,heartbeat=true,minutes=1,beatPhotos=true)))
        val cameras = feeds(pair())
        val front = cameras.getValue(CameraSelector.DEFAULT_FRONT_CAMERA)
        val rear = cameras.getValue(CameraSelector.DEFAULT_BACK_CAMERA)
        app.live.visible = true
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        repeat(6) { front.analyze(frame(0)); rear.analyze(frame(100)); tick(250) }
        tick(300)
        val session = app.sessionId
        repeat(62) {
            sample(10f)
            rear.analyze(frame(if (it < 10) 100 else 150))
            tick()
        }
        assertTrue(app.status.value.running)
        assertEquals(session,app.sessionId)
        assertFalse(app.live.frames.containsKey(Lens.FRONT))
        assertEquals(setOf(Kind.FRONT_CAMERA), app.status.value.unavailable)
        val notice = notifications.activeNotifications.single { it.id == 1 }.notification
        assertTrue(notice.extras.getString(Notification.EXTRA_TEXT)!!.contains("Front camera unavailable"))
        val log = rows(6)
        assertEquals(listOf("PULSE_REAR","HEARTBEAT","REAR_CAMERA","SIGNAL","ARMED","START"),log.map { it.kind.name })
        assertTrue(log[1].details!!.contains("Front camera unavailable"))
        assertTrue(log[3].message().contains("Front camera unavailable"))
        repeat(12) {
            sample(10f)
            rear.analyze(frame(150))
            front.analyze(frame(180))
            tick()
        }
        assertTrue(rows(7).first().details!!.contains("restored"))
        front.analyze(frame(30))
        command(MonitorService.STOP)
        assertEquals(listOf("STOP","FRONT_CAMERA","SIGNAL"), rows(9).take(3).map { it.kind.name })
        assertEquals(2,finishedAlerts(8).count { it.kind.name == "SIGNAL" })
        assertFalse(app.status.value.running)
        assertTrue(notifications.activeNotifications.none { it.id == 1 })
        assertTrue(sensors.listeners.isEmpty())
    }

    @Test fun providerOutageReportsBothLensesAndRestoresThemIndependently() {
        val cameras = feeds(pair())
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        repeat(6) { cameras.values.forEach { it.analyze(frame(80)) }; tick(250) }
        tick(300)
        val id = app.sessionId
        repeat(7) { sample(10f); tick() }
        assertEquals(setOf(Kind.FRONT_CAMERA, Kind.REAR_CAMERA), app.status.value.unavailable)
        sample(14f)
        tick(20)
        sample(14f)
        assertEquals(Kind.MOTION, rows(4).first().kind)
        repeat(12) { sample(10f); cameras.getValue(CameraSelector.DEFAULT_BACK_CAMERA).analyze(frame(100)); tick() }
        assertEquals(setOf(Kind.FRONT_CAMERA), app.status.value.unavailable)
        repeat(12) { sample(10f); cameras.values.forEach { it.analyze(frame(100)) }; tick() }
        assertTrue(app.status.value.unavailable.isEmpty())
        assertEquals(id,app.sessionId)
        command(MonitorService.STOP)
        assertEquals(listOf("Front camera unavailable", "Rear camera unavailable",
            "Rear camera restored", "Front camera restored"),
            rows(7).asReversed().filter { it.kind == Kind.SIGNAL }.map { it.details })
    }

    @Test fun malformedFrameAndMultipleOutagesLeavePowerMonitoringAndStopAvailable() {
        val cameras = feeds(pair())
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        repeat(6) { cameras.values.forEach { it.analyze(frame(80)) }; tick(250) }
        tick(300)
        val bad = mock(ImageProxy::class.java)
        `when`(bad.planes).thenReturn(emptyArray())
        repeat(3) { cameras.getValue(CameraSelector.DEFAULT_BACK_CAMERA).analyze(bad); tick(250) }
        verify(bad,times(3)).close()
        assertTrue(rows(2).first().details!!.contains("Rear camera unavailable"))
        tick(9000)
        assertTrue(app.status.value.running)
        app.sendBroadcast(Intent(Intent.ACTION_POWER_DISCONNECTED))
        looper.idle()
        assertEquals(Kind.POWER_DISCONNECTED,rows(5).first().kind)
        assertEquals(3,rows(5).count { it.kind == Kind.SIGNAL })
        command(MonitorService.STOP)
        assertFalse(app.status.value.running)
        assertTrue(notifications.activeNotifications.none { it.id == 1 })
        assertTrue(sensors.listeners.isEmpty())
    }

    @Test fun liveMicContinuesWhileMotionIsStale() {
        amplitude = 100
        micSession()
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        tick(7000)
        assertEquals(setOf(Kind.MOTION), app.status.value.unavailable)
        assertTrue(app.status.value.running)
        assertTrue(notifications.activeNotifications.single { it.id == 1 }.notification
            .extras.getString(Notification.EXTRA_TEXT)!!.contains("Microphone"))
        amplitude = 8000
        tick()
        assertEquals(Kind.AUDIO, rows(3).first().kind)
        command(MonitorService.STOP)
    }

    @Test fun failedMicrophoneCannotSupplyHeartbeatAudio() {
        app.alerts.save(mapOf(Target.LOCAL to Route(true,heartbeat=true,minutes=1,beatAudio=true)))
        micSession()
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        tick(1800)
        amplitude = 0
        repeat(8) { sample(10f); tick() }
        amplitude = -1
        repeat(53) { sample(10f); tick() }
        assertTrue(app.status.value.running)
        command(MonitorService.STOP)
        assertEquals(listOf(Kind.STOP, Kind.HEARTBEAT, Kind.SIGNAL, Kind.ARMED, Kind.START),rows(5).map { it.kind })
        assertTrue(rows(5)[1].details!!.contains("Microphone unavailable"))
        finishedAlerts(4)
    }

    private fun armedPair(provider: ProcessCameraProvider = pair()): Map<CameraSelector,ImageAnalysis.Analyzer> {
        val cameras = feeds(provider)
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        repeat(6) { cameras.values.forEach { it.analyze(frame(80)) }; tick(250) }
        tick(300)
        return cameras
    }

    @Test fun suspendDoesNotSendFalseLossAndStillChecksSafety() {
        arm()
        tick()
        ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(30))
        looper.idle()
        tick()
        sample(10f)
        tick()
        assertTrue(app.status.value.unavailable.isEmpty())
        shadowOf(notifications).setNotificationsEnabled(false)
        ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(6))
        looper.idle()
        assertFalse(app.status.value.running)
        assertEquals(listOf(Kind.UNAVAILABLE,Kind.START),rows(2).map { it.kind })
    }

    @Test fun previewConversionDoesNotInterruptDetection() {
        val cameras = armedPair()
        app.live.visible = true
        val front = cameras.getValue(CameraSelector.DEFAULT_FRONT_CAMERA)
        front.analyze(frame(80))
        tick(250)
        val broken = frame(180)
        doThrow(IllegalStateException()).`when`(broken).toBitmap()
        front.analyze(broken)
        verify(broken).close()
        assertTrue(app.live.frames.isEmpty())
        assertTrue(app.status.value.unavailable.isEmpty())
        assertEquals(Kind.FRONT_CAMERA, rows(2).first().kind)
        command(MonitorService.STOP)
    }

    @Test fun alternatingMalformedFramesStillDetectMotion() {
        val cameras = armedPair()
        val front = cameras.getValue(CameraSelector.DEFAULT_FRONT_CAMERA)
        val bad = mock(ImageProxy::class.java)
        `when`(bad.planes).thenReturn(emptyArray())
        repeat(8) {
            front.analyze(bad)
            tick(200)
            front.analyze(frame(if (it % 2 == 0) 200 else 80))
            cameras.getValue(CameraSelector.DEFAULT_BACK_CAMERA).analyze(frame(80))
            sample(10f)
            tick(200)
        }
        assertTrue(app.status.value.unavailable.isEmpty())
        command(MonitorService.STOP)
        assertEquals(listOf(Kind.STOP, Kind.FRONT_CAMERA, Kind.START), rows(3).map { it.kind })
    }

    @Test fun cameraDoesNotCompareAcrossAFiveSecondTimeout() {
        val changes = mutableListOf<Float>()
        val monitor = CameraMonitor({ delta, _ -> changes.add(delta) }, { fail() }) { _, _ -> }
        try {
            monitor.analyze(frame(80))
            repeat(3) {
                tick(5001)
                monitor.analyze(frame(200))
                assertTrue("Isolated frames cannot sustain detection", monitor.stale(SystemClock.elapsedRealtime()))
            }
            assertTrue(changes.isEmpty())
            tick(200)
            monitor.analyze(frame(80))
            assertEquals(listOf(100f), changes)
        } finally { monitor.close() }
    }

    @Test fun publicMonitoringNoticeHidesNamesFailuresAndActions() {
        app.alerts.save(emptyMap(), "Private hallway")
        val provider = pair()
        fun checkPublic(title: String) {
            val notice = notifications.activeNotifications.single { it.id == 1 }.notification
            assertTrue(notice.extras.getString(Notification.EXTRA_TITLE)!!.contains("Private hallway"))
            assertEquals(Notification.VISIBILITY_PRIVATE, notice.visibility)
            val redacted = requireNotNull(notice.publicVersion)
            assertEquals(title, redacted.extras.getString(Notification.EXTRA_TITLE))
            assertNull(redacted.extras.getCharSequence(Notification.EXTRA_TEXT))
            assertTrue(redacted.actions.isNullOrEmpty())
            assertNull(redacted.contentIntent)
            assertNotEquals(0, redacted.flags and Notification.FLAG_ONGOING_EVENT)
        }
        checkPublic("Latchpin is starting")
        val cameras = armedPair(provider)
        repeat(8) { sample(10f); cameras.getValue(CameraSelector.DEFAULT_BACK_CAMERA).analyze(frame(80)); tick() }
        assertTrue(Kind.FRONT_CAMERA in app.status.value.unavailable)
        checkPublic("Latchpin is monitoring")
    }

    @Test fun alternatingMalformedFramesDoNotFloodHistory() {
        val cameras = armedPair()
        val bad = mock(ImageProxy::class.java)
        `when`(bad.planes).thenReturn(emptyArray())
        val good = frame(80)
        repeat(600) {
            sample(10f)
            cameras.getValue(CameraSelector.DEFAULT_FRONT_CAMERA).analyze(if (it % 2 == 0) bad else good)
            cameras.getValue(CameraSelector.DEFAULT_BACK_CAMERA).analyze(good)
            tick(200)
        }
        command(MonitorService.STOP)
        assertEquals(listOf(Kind.STOP,Kind.START),rows(2).map { it.kind })
    }

    @Test fun recoverySettlesBeforeMotionIsReported() {
        val cameras = armedPair()
        val front = cameras.getValue(CameraSelector.DEFAULT_FRONT_CAMERA)
        val rear = cameras.getValue(CameraSelector.DEFAULT_BACK_CAMERA)
        repeat(8) { sample(10f); rear.analyze(frame(80)); tick() }
        assertTrue(Kind.FRONT_CAMERA in app.status.value.unavailable)
        repeat(12) {
            front.analyze(frame(if(it==0) 0 else if(it==1) 255 else 128))
            sample(10f)
            rear.analyze(frame(80))
            tick()
        }
        front.analyze(frame(20))
        command(MonitorService.STOP)
        assertEquals(listOf(Kind.STOP,Kind.FRONT_CAMERA,Kind.SIGNAL,Kind.SIGNAL,Kind.START),rows(5).map { it.kind })
    }

    @Test fun providerRetryStopsAfterThreeFailuresWithoutStoppingPower() {
        val provider = pair()
        armedPair(provider)
        doThrow(IllegalArgumentException()).`when`(provider).bindToLifecycle(anyList())
        repeat(180) { sample(10f); tick() }
        verify(provider,times(4)).bindToLifecycle(anyList())
        assertTrue(app.status.value.running)
        assertEquals(setOf(Kind.FRONT_CAMERA,Kind.REAR_CAMERA), app.status.value.unavailable)
        command(MonitorService.STOP)
        tick(70000)
        verify(provider,times(4)).bindToLifecycle(anyList())
    }

    @Test fun deadRecorderIsRecreatedWithinArmedSession() {
        micSession()
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        tick(1800)
        amplitude = -6
        tick(250)
        assertTrue(Kind.AUDIO in app.status.value.unavailable)
        amplitude = 100
        repeat(25) { sample(10f); tick() }
        assertTrue(app.status.value.unavailable.isEmpty())
        assertTrue(rows(3).first().details!!.contains("restored"))
        command(MonitorService.STOP)
    }


    @Test fun flappingMicReportsInstabilityOnceAndResetsAfterStability() {
        micSession()
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        tick(1800)
        repeat(50) {
            amplitude = 0
            repeat(6) { sample(10f); tick() }
            amplitude = 100
            repeat(6) { sample(10f); tick() }
        }
        repeat(605) { sample(10f); tick() }
        command(MonitorService.STOP)
        val details = rows(4).filter { it.kind == Kind.SIGNAL }.map { it.details }
        assertEquals(1, details.count { it == "Microphone unstable" })
        assertTrue(details.size <= 5)
        assertEquals("Microphone restored",details.first())
    }

    @Test fun persistentLossAfterLateTickStillReportedAndShortBurstsDoNotRestore() {
        arm()
        ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(30))
        looper.idle()
        tick()
        assertTrue(app.status.value.unavailable.isEmpty())
        tick(2000)
        assertEquals(setOf(Kind.MOTION),app.status.value.unavailable)
        sample(10f)
        tick(15000)
        assertEquals(setOf(Kind.MOTION),app.status.value.unavailable)
        command(MonitorService.STOP)
    }

    @Test fun rebindOnlyWhenBothStalledAndNeverAfterPermissionRevocation() {
        val provider = pair()
        val rear = armedPair(provider).getValue(CameraSelector.DEFAULT_BACK_CAMERA)
        repeat(30) { rear.analyze(frame(80)); sample(10f); tick() }
        verify(provider,times(1)).bindToLifecycle(anyList())
        repeat(8) { sample(10f); tick() }
        shadowOf(app).denyPermissions("android.permission.CAMERA")
        tick(61000)
        verify(provider,times(1)).bindToLifecycle(anyList())
        assertFalse(app.status.value.running)
    }

    @Test fun cameraDisabledSuppressesRebindThenStopDetachesObservers() {
        val provider = pair()
        armedPair(provider)
        val disabled = androidx.camera.core.CameraState.create(androidx.camera.core.CameraState.Type.CLOSED,
            androidx.camera.core.CameraState.StateError.create(androidx.camera.core.CameraState.ERROR_CAMERA_DISABLED))
        cameraState.value = androidx.camera.core.CameraState.create(androidx.camera.core.CameraState.Type.CLOSED,
            androidx.camera.core.CameraState.StateError.create(androidx.camera.core.CameraState.ERROR_CAMERA_FATAL_ERROR))
        cameraState.value = disabled
        repeat(40) { sample(10f); tick() }
        verify(provider,times(1)).bindToLifecycle(anyList())
        cameraState.value = androidx.camera.core.CameraState.create(androidx.camera.core.CameraState.Type.OPENING)
        cameraState.value = androidx.camera.core.CameraState.create(androidx.camera.core.CameraState.Type.OPEN)
        repeat(12) { sample(10f); tick() }
        verify(provider,times(2)).bindToLifecycle(anyList())
        command(MonitorService.STOP)
        assertFalse(cameraState.hasObservers())
    }

    @Test fun successfulDualRebindIgnoresOldCallbacksAndRelearnsBeforeTriggering() {
        val provider = pair()
        val old = armedPair(provider)
        repeat(17) { sample(10f); tick() }
        verify(provider,times(2)).bindToLifecycle(anyList())
        for (analyzer in old.values) analyzer.analyze(frame(160))
        val resumed = feeds(provider)
        repeat(12) { sample(10f); resumed.values.forEach { it.analyze(frame(100)) }; tick() }
        assertTrue(app.status.value.unavailable.isEmpty())
        resumed.getValue(CameraSelector.DEFAULT_BACK_CAMERA).analyze(frame(190))
        command(MonitorService.STOP)
        assertEquals(listOf(Kind.STOP, Kind.REAR_CAMERA, Kind.SIGNAL, Kind.SIGNAL, Kind.SIGNAL,
            Kind.SIGNAL, Kind.START), rows(7).map { it.kind })
    }

    @Test fun lateCameraWatchdogDoesNotDeclareLossWhileFramesAreQueued() {
        val cameras = armedPair()
        ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(6))
        looper.idle()
        sample(10f)
        cameras.values.forEach { it.analyze(frame(80)) }
        tick(2000)
        command(MonitorService.STOP)
        assertEquals(listOf(Kind.STOP,Kind.START),rows(2).map { it.kind })
    }

    @Test fun failedRecorderStartupRetriesOnlyWithinBudget() {
        micSession()
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        tick(1800)
        val mic = ReflectionHelpers.getField<SoundMonitor>(service, "sound")
        assertTrue(mic.stale(SystemClock.elapsedRealtime() + 6000))
        var count = 0
        service.startRecorder = { count++; throw IllegalStateException() }
        amplitude = android.media.AudioRecord.ERROR_DEAD_OBJECT
        repeat(150) { sample(10f); tick() }
        assertEquals(3,count)
        assertEquals(setOf(Kind.AUDIO), app.status.value.unavailable)
        command(MonitorService.STOP)
        assertEquals(listOf(Kind.STOP, Kind.SIGNAL, Kind.START),rows(3).map { it.kind })
    }

    @Test fun deadRecorderRecoversAfterOneRejectedReopen() {
        micSession()
        tick(3000)
        repeat(10) { sample(10f); tick(20) }
        tick(1800)
        val original = service.startRecorder
        var attempts = 0
        service.startRecorder = { if (++attempts == 1) error("Busy") else original(it) }
        amplitude = android.media.AudioRecord.ERROR_DEAD_OBJECT
        tick(300)
        amplitude = 100
        repeat(55) { sample(10f); tick() }
        assertEquals(2,attempts)
        assertTrue(app.status.value.unavailable.isEmpty())
        command(MonitorService.STOP)
    }

    @Test fun serviceDestructionExpiresUndeliveredSignals() {
        arm()
        val id = app.sessionId!!
        app.write { enqueue(Entry(id,Kind.SIGNAL,details="Microphone unavailable"),mapOf(Target.LOCAL to "test")) }
        controller.destroy()
        assertEquals(Kind.INTERRUPTED,rows(3).first().kind)
        runBlocking(Dispatchers.IO) { assertTrue(app.timeline.pending().isEmpty()) }
    }
}
