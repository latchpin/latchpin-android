package app.latchpin.android

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.hardware.SensorManager
import android.os.*
import java.util.UUID
import androidx.lifecycle.LifecycleService

private const val CHANNEL = "monitor"
private const val NOTICE = 1

fun Context.canNotify(): Boolean {
    val manager = getSystemService(NotificationManager::class.java)!!
    manager.createNotificationChannel(
        NotificationChannel(CHANNEL, getString(R.string.lp_channel_name), NotificationManager.IMPORTANCE_LOW).apply {
            description = getString(R.string.lp_channel_description)
        }
    )
    return manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(CHANNEL).importance >= NotificationManager.IMPORTANCE_LOW
}

class MonitorService : LifecycleService() {
    private val app get() = application as Latchpin
    private val notifications by lazy { getSystemService(NotificationManager::class.java)!! }
    private val timer = Handler(Looper.getMainLooper())
    private val sensor by lazy { Accelerometer(getSystemService(SensorManager::class.java)!!, ::sample) }
    private lateinit var policy: MotionPolicy
    private var session: String? = null
    private var lastValid = 0L
    private var shown = ""
    private var startedAt = 0L
    private var powerReceiver: BroadcastReceiver? = null

    private var inputs = Inputs()
    private var sound: SoundMonitor? = null
    private var camera: CameraSession? = null
    internal var cameraProvider = { androidx.camera.lifecycle.ProcessCameraProvider.getInstance(this) }
    private val nextEvent = mutableMapOf<Kind, Long>()

    private val triggers = mutableMapOf<Kind, MediaTrigger>()
    private var calibration = ""
    private var beats = Heartbeats()
    private var connection = InternetWatch()
    internal var internet: () -> Boolean? = {
        validatedInternet(getSystemService(android.net.ConnectivityManager::class.java)!!)
    }
    private val pendingPhotos = mutableMapOf<Kind, Map<Target,String>>()
    private fun shares(kind: Kind) = app.alerts.routes.value.values.any { it.allows(kind) }

    // Only armed sessions can degrade. Preserve the original input selection.
    private val unavailable = mutableMapOf<Kind, String>()
    private val activeInputs get() = if (unavailable.isEmpty()) inputs.label else buildList {
        for (side in inputs.lens.feeds) if (side.event !in unavailable) add(side.label)
        if (inputs.mic && Kind.AUDIO !in unavailable) add("Microphone")
        if (Kind.MOTION !in unavailable) add("Accelerometer")
        add("Power")
    }.joinToString(" · ")

    private val watches = mutableMapOf<Kind, SignalWatch>()
    private var lastTick = 0L
    private var grace = false
    private var cameras = ReopenBudget()
    private var recorder = ReopenBudget()
    private var deadRecorder = false

    private fun signal(kind: Kind, name: String, now: Long, last: Long, hard: Boolean = false) {
        val watch = watches.getOrPut(kind) { SignalWatch() }
        val before = watch.lost
        val state = watch.check(now, last, hard)
        if (before != watch.lost) {
            if (watch.lost) {
                pendingPhotos.remove(kind)
                unavailable[kind] = "$name unavailable"
                if (kind == Kind.AUDIO) sound?.window?.clear()
                for (side in inputs.lens.feeds) if (side.event == kind) {
                    app.live.frames.remove(side)
                    app.live.dark.remove(side)
                    camera!!.resetComparison(side)
                }
            } else unavailable.remove(kind)
            show("Monitoring", refresh = true)
        }
        if (state != null) app.record(Entry(session!!, Kind.SIGNAL, details = "$name $state"), destinations())
    }

    private fun checkSignals(now: Long, missing: Set<Lens>) {
        val late = now - lastTick > 2500
        lastTick = now
        val skip = late || grace
        grace = late
        if (skip) {
            // Give queued callbacks a chance to run after suspend or a blocked main looper.
            watches.values.forEach { it.pause() }
            return
        }
        camera?.let { monitor ->
            for (side in inputs.lens.feeds) signal(side.event, side.label, now, monitor.last(side))
            // Never tear down a healthy lens to recover the other half of a pair.
            if (cameras.due(now, missing.size == inputs.lens.feeds.size && monitor.canRebind)) {
                monitor.rebind(this)
            }
        }
        sound?.let { signal(Kind.AUDIO, "Microphone", now, it.lastSignal) }
        if (recorder.due(now, deadRecorder)) {
            try {
                openSound()
                deadRecorder = false
            } catch (error: RuntimeException) {
                sound!!.close()
                sound = null
                android.util.Log.w("LatchpinAudio", "Reopen failed: ${error.javaClass.simpleName}")
            }
        }
        signal(Kind.MOTION, "Accelerometer", now, lastValid)
    }

    internal var startRecorder: (SoundMonitor) -> Unit = { it.start() }

    private fun openSound() {
        val mic = SoundMonitor(if (app.alerts.wantsMedia(Source.SOUND) || shares(Kind.PULSE_AUDIO)) AudioWindow() else null)
        sound = mic
        startRecorder(mic)
        readSound(mic)
    }

    private fun statusDetails(): String {
        val battery = getSystemService(BatteryManager::class.java)!!
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return buildString {
            for (problem in unavailable.values) append("$problem · ")
            append("Active: $activeInputs · Internet ${connection.status}")
            if (battery in 0..100) append(" · Battery $battery%")
            for (side in inputs.lens.feeds) {
                if (app.live.dark[side] == true) append(" · ${side.label} · Dark")
            }
            append(" · Motion/sound margin +${policy.margin}%")
            if (inputs.camera) append(" · Camera threshold ${triggers.getValue(inputs.lens.event).threshold.toInt()}%")
        }
    }

    private fun checkInternet(id: String, now: Long) {
        val event = connection.poll(now,System.currentTimeMillis(),id,internet) ?: return
        app.record(event, if (event.kind == Kind.INTERNET_LOST) emptyMap() else destinations())
    }

    private fun heartbeat(id: String, due: Map<Target,String>) {
        val routes = app.alerts.routes.value
        val status = Entry(id,Kind.HEARTBEAT,details=statusDetails())
        app.record(status,due)
        val audio = due.filterKeys { routes.getValue(it).allows(Kind.PULSE_AUDIO) }
        if (inputs.mic && Kind.AUDIO !in unavailable && audio.isNotEmpty()) {
            app.record(status.copy(kind=Kind.PULSE_AUDIO),audio,
                java.util.concurrent.CompletableFuture.completedFuture(sound!!.window!!.recent()))
        }
        val photos = due.filterKeys { routes.getValue(it).allows(Kind.PULSE_FRONT) }
        if (photos.isNotEmpty()) {
            for (feed in inputs.lens.feeds) if (feed.event !in unavailable) pendingPhotos[feed.event] = photos
        }
    }
    private var armedTime = 0L
    private var nextPrune = 0L
    private fun destinations() = app.alerts.routes.value.mapValues { it.value.revision }

    private fun measurement(kind: Kind, value: Float, image: androidx.camera.core.ImageProxy? = null) {
        // Power registration marks the end of the shared arming countdown.
        val now = SystemClock.elapsedRealtime()
        val trigger = triggers.getValue(kind)
        if (powerReceiver == null) {
            if (now in policy.armAt - 2000 until policy.armAt) trigger.add(value)
            return
        }
        // Comparisons continue warming up during the stable recovery window.
        if (kind in unavailable) return
        // Take the next valid frame after the scheduled heartbeat, independent of motion.
        pendingPhotos.remove(kind)?.let { plan ->
            val photo = if (kind == Kind.FRONT_CAMERA) Kind.PULSE_FRONT else Kind.PULSE_REAR
            app.record(Entry(session!!,photo,details=statusDetails()),plan,
                java.util.concurrent.CompletableFuture.completedFuture(snapshot(image!!)))
        }
        val threshold = trigger.threshold
        if (value < threshold) return
        if (now < (nextEvent[kind] ?: 0L)) return
        nextEvent[kind] = now + 3000
        val event = Entry(session!!, kind, delta = value, threshold = threshold)
        val window = sound?.window
        when {
            image != null && app.alerts.wantsMedia(Source.CAMERA) ->
                app.record(event, media = java.util.concurrent.CompletableFuture.completedFuture(snapshot(image)))
            kind == Kind.AUDIO && window != null && app.alerts.wantsMedia(Source.SOUND) -> app.record(event, media = window.trigger())
            else -> app.record(event)
        }
    }

    private fun readSound(monitor: SoundMonitor) {
        timer.postDelayed({
            try {
                val now = SystemClock.elapsedRealtime()
                val level = monitor.read(now)
                app.live.sound(now, level)
                level?.let { measurement(Kind.AUDIO, it) }
                readSound(monitor)
            } catch (_: RuntimeException) {
                if (powerReceiver == null) finish("Microphone unavailable")
                else {
                    deadRecorder = monitor.dead
                    android.util.Log.w("LatchpinAudio", "Read failed, dead recorder=$deadRecorder")
                    monitor.close()
                    sound = null
                    signal(Kind.AUDIO, "Microphone", SystemClock.elapsedRealtime(), -1, hard = true)
                }
            }
        }, 100)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == STOP) {
            if (session == intent.getStringExtra("session")) finish()
        } else if (intent?.action == START && session == null && !app.failed && canNotify()) {
            try {
                if (app.historyBlocksStart()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (!getSystemService(KeyguardManager::class.java)!!.isDeviceSecure) {
                    finish("Off · Set an Android screen lock to protect Stop")
                    return START_NOT_STICKY
                }
                inputs = Inputs(Lens.valueOf(intent.getStringExtra("lens") ?: "OFF"),
                    intent.getBooleanExtra("mic", false))
                if (inputs.missing(this).isNotEmpty()) {
                    finish("Off · Selected permissions required")
                    return START_NOT_STICKY
                }
                val margin = validMargin(intent.getIntExtra("margin", 5))
                app.sessionId = UUID.randomUUID().toString()
                show("Arming in 5 s")
                startedAt = System.currentTimeMillis()
                val id = app.sessionId!!
                session = id
                app.write { append(Entry(id, Kind.START)) }
                policy = MotionPolicy(SystemClock.elapsedRealtime(), margin)
                val cameraPercent = validCameraPercent(intent.getIntExtra(CAMERA_PERCENT_KEY, DEFAULT_CAMERA_PERCENT))
                for (lens in inputs.lens.feeds) {
                    triggers[lens.event] = CameraTrigger(lens.label, cameraPercent)
                }
                if (inputs.mic) triggers[Kind.AUDIO] = SoundBaseline(margin)
                if (inputs.camera) {
                    val monitor = CameraSession(inputs.lens, app.live,
                        changed = ::measurement,
                        unavailable = { side, reason, failures ->
                            if (powerReceiver == null) finish(reason)
                            else if (failures == 0 || failures == 3) {
                                for (feed in side.feeds) signal(feed.event, feed.label,
                                    SystemClock.elapsedRealtime(), -1, hard = true)
                            }
                        })
                    camera = monitor
                    monitor.start(this, cameraProvider())
                }
                if (inputs.mic) openSound()
                if (sensor.start()) schedule(id) else finish("Accelerometer unavailable")
            } catch (_: RuntimeException) {
                finish("Unable to start monitoring. Check sensor and notification access.")
            }
        } else if (session == null) {
            if (!app.failed) app.status.value = Status("Off · Enable monitoring notifications")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun sample(reading: Reading) {
        val id = session ?: return
        // Do not accept late calibration samples or hits before all inputs pass validation.
        if ((reading.ms >= policy.armAt) != (powerReceiver != null)) return
        if (reading.magnitude.isFinite() && reading.magnitude > 0) lastValid = reading.ms
        if (Kind.MOTION in unavailable) return
        val motion = policy.accept(reading) ?: return
        val time = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - reading.ms)
        app.record(Entry(id, Kind.MOTION, time, motion.delta, motion.threshold))
    }

    private fun listenForPower(id: String) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (powerReceiver !== this) return
                val kind = when (intent.action) {
                    Intent.ACTION_POWER_CONNECTED -> Kind.POWER_CONNECTED
                    Intent.ACTION_POWER_DISCONNECTED -> Kind.POWER_DISCONNECTED
                    else -> return
                }
                val percent = context.getSystemService(BatteryManager::class.java)!!
                    .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 0..100 }
                val entry = Entry(id, kind, batteryPercent = percent)
                app.record(entry)
            }
        }
        val filter = IntentFilter(Intent.ACTION_POWER_CONNECTED).apply {
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        registerReceiver(receiver, filter, RECEIVER_NOT_EXPORTED)
        powerReceiver = receiver
    }

    private fun schedule(id: String) {
        timer.postDelayed({
            val now = SystemClock.elapsedRealtime()
            val remaining = policy.armAt - now
            val missing = camera?.missing(now).orEmpty()
            val validating = remaining <= 0 && powerReceiver == null
            when {
                !getSystemService(KeyguardManager::class.java)!!.isDeviceSecure ->
                    finish("Monitoring stopped · Android screen lock removed", "Android screen lock removed")
                !canNotify() || !ensureVisible() ->
                    finish("Monitoring notification unavailable")
                inputs.missing(this).isNotEmpty() -> finish("Sensor permission revoked")
                validating && missing.isNotEmpty() -> finish("No camera signal · ${missing.first().label}. Check camera access.")
                validating && sound?.stale(now) == true -> finish("No microphone signal. Check microphone access.")
                validating && (!policy.calibrated || now - lastValid > 5_000) ->
                    finish("No usable readings. Check Sensors access.")
                else -> {
                    if (validating) {
                        for (trigger in triggers.values) {
                            trigger.error?.let {
                                finish(it)
                                return@postDelayed
                            }
                        }
                        calibration = buildString {
                            appendLine("Motion / sound margin · +${policy.margin}%")
                            append(policy.summary)
                            for (trigger in triggers.values) append("\n${trigger.summary}")
                            append("\nPower · plug or unplug")
                        }
                        listenForPower(id)
                        connection = InternetWatch()
                        checkInternet(id,now)
                        armedTime = now
                        lastTick = now
                        beats = Heartbeats()
                        app.alerts.activeSession = id
                        val routes = destinations()
                        if (routes.isNotEmpty()) app.record(Entry(id, Kind.ARMED, details=statusDetails()), routes)
                    } else if (remaining <= 0) {
                        checkSignals(now, missing)
                        checkInternet(id,now)
                        if (now >= nextPrune) {
                            app.prune()
                            nextPrune = now + 3_600_000
                        }
                        val due = beats.due(now - armedTime, app.alerts.routes.value)
                        if (due.isNotEmpty()) heartbeat(id,due)
                    }
                    show(if (remaining > 0) "Arming in ${(remaining + 999) / 1000} s" else "Monitoring")
                    schedule(id)
                }
            }
        }, 1000)
    }

    @android.annotation.SuppressLint("MissingPermission") // canNotify() gates every post and checks channel visibility.
    private fun show(text: String, refresh: Boolean = false) {
        if (!refresh && shown == text) return
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getActivity(this, 1, Intent(this, StopActivity::class.java)
            .putExtra("session",app.sessionId), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val monitoring = text == "Monitoring"
        val sharing = (inputs.camera && (app.alerts.wantsMedia(Source.CAMERA) || shares(Kind.PULSE_FRONT))) ||
            (inputs.mic && (app.alerts.wantsMedia(Source.SOUND) || shares(Kind.PULSE_AUDIO)))
        val inputSummary = (unavailable.values + activeInputs).joinToString(" · ")
        val label = if (sharing) "$inputSummary · attachments enabled" else inputSummary
        val title = if (monitoring) getString(R.string.lp_notif_title) else getString(R.string.lp_countdown_title, label)
        val publicNotice = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_latchpin)
            .setContentTitle(getString(if (monitoring) R.string.lp_notif_title else R.string.lp_public_starting))
            .setShowWhen(false)
            .setOngoing(true)
            .build()
        val notice = Notification.Builder(this, CHANNEL)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(publicNotice)
            .setSmallIcon(R.drawable.ic_stat_latchpin)
            .setColor(getColor(R.color.ic_launcher_foreground))
            .setContentTitle(title.withSensorName(app.alerts.sensorName))
            .setContentText(if (monitoring) getString(
                R.string.lp_notif_inputs, label, android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date(startedAt))
            ) else text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(Notification.Action.Builder(null, getString(R.string.lp_notif_stop), stop).build())
            .build()
        if (shown.isEmpty()) {
            val base = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
            startForeground(NOTICE, notice, base or inputs.types)
        } else {
            notifications.notify(NOTICE, notice)
        }
        shown = text
        app.status.value = if (monitoring) {
            val guide = (triggers[Kind.AUDIO] as SoundBaseline?)?.let { SoundGuide(it.audioBaseline, it.threshold) }
            val summary = (unavailable.values + calibration).joinToString("\n")
            Status(text, true, inputs, summary, guide, startedAt, policy.armAt - 5000, unavailable.keys.toSet())
        } else Status(text, true, inputs)
    }

    private var awaitingPost = false
    private fun ensureVisible(): Boolean {
        if (notifications.activeNotifications.any { it.id == NOTICE }) {
            awaitingPost = false
            return true
        }
        if (awaitingPost) return false
        // Android posts asynchronously. Allow one service tick for acknowledgement.
        // Channel and permission loss remain immediate safety stops.
        awaitingPost = true
        return try {
            show(shown, refresh = true)
            awaitingPost = notifications.activeNotifications.none { it.id == NOTICE }
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun finish(reason: String? = null, detail: String? = null) {
        val id = session
        session = null
        if (id != null) {
            val end = Entry(id, if (reason == null) Kind.STOP else Kind.UNAVAILABLE, details = detail)
            if (powerReceiver != null) app.record(end, destinations()) else app.write { append(end) }
        }
        cleanup()
        if (!app.failed) app.status.value = Status(reason ?: "Off")
        stopSelf()
    }

    private fun cleanup() {
        app.sessionId = null
        app.alerts.activeSession = null
        timer.removeCallbacksAndMessages(null)
        camera?.close()
        camera = null
        sound?.close()
        sound = null
        app.live.clear()
        unavailable.clear()
        watches.clear()
        grace = false
        cameras = ReopenBudget()
        recorder = ReopenBudget()
        deadRecorder = false
        pendingPhotos.clear()
        triggers.clear()
        calibration = ""
        nextEvent.clear()
        shown = ""
        awaitingPost = false
        startedAt = 0L
        sensor.stop()
        powerReceiver?.let { unregisterReceiver(it) }
        powerReceiver = null
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        session?.let { id ->
            app.write { enqueue(Entry(id, Kind.INTERRUPTED), emptyMap()) }
            if (!app.failed) app.status.value = Status("Monitoring ended unexpectedly")
        }
        cleanup()
        super.onDestroy()
    }

    companion object {
        const val START = "app.latchpin.android.START"
        const val STOP = "app.latchpin.android.STOP"
    }
}
