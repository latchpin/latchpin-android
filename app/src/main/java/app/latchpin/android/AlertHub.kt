package app.latchpin.android

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.coroutines.flow.MutableStateFlow
import android.graphics.BitmapFactory
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val SENSOR_NAME = "sensor-name"

// ntfy attachment captions use an HTTP header. Keep one safe, single-line name across channels.
fun validSensorName(value: String) = value.matches(Regex("[ -~]{0,32}"))

fun String.withSensorName(name: String) = if (name.isEmpty()) this else "$name · $this"

enum class Target(val label: String) { LOCAL("Android"), NTFY("ntfy"), MATRIX("Matrix") }
enum class Source(val label: String) { MOTION("Device motion"), CAMERA("Camera"), SOUND("Sound"), POWER("Power") }

fun Kind.source(): Source? = when (this) {
    Kind.MOTION -> Source.MOTION
    Kind.AUDIO -> Source.SOUND
    Kind.FRONT_CAMERA, Kind.REAR_CAMERA, Kind.CAMERA -> Source.CAMERA
    Kind.POWER_CONNECTED, Kind.POWER_DISCONNECTED -> Source.POWER
    else -> null
}

data class Route(
    val enabled: Boolean = false,
    val sources: Set<Source> = Source.entries.toSet(),
    val server: String = "",
    val destination: String = "",
    val token: String = "",
    val revision: String = "",
    val media: Boolean = false,
    val heartbeat: Boolean = false,
    val minutes: Int = 60,
    val receiver: String = "",
    val device: String = "",
    val fingerprint: String = "",
    val oauth: String = "",
    val sender: String = "",
    val beatPhotos: Boolean = false,
    val beatAudio: Boolean = false
)

val Kind.audio get() = this == Kind.AUDIO || this == Kind.PULSE_AUDIO

val Kind.pulseSource: Source? get() = when (this) {
    Kind.PULSE_FRONT, Kind.PULSE_REAR -> Source.CAMERA
    Kind.PULSE_AUDIO -> Source.SOUND
    else -> null
}

fun Route.allows(kind: Kind): Boolean {
    val source = kind.pulseSource ?: return media && kind.source() in setOf(Source.CAMERA, Source.SOUND)
    return heartbeat && source in sources && (if (source == Source.CAMERA) beatPhotos else beatAudio)
}

// Add only the receiving destination's schedule. Never include other routes or credentials.
fun Route.describe(entry: Entry): Entry {
    if (entry.details == null || entry.kind !in setOf(Kind.ARMED,Kind.HEARTBEAT)) return entry
    val frequency = if (heartbeat) "every $minutes min" else "off"
    return entry.copy(details="${entry.details} · Heartbeat $frequency")
}

@Entity
data class Delivery(
    val entryId: Long,
    val target: Target,
    val revision: String,
    val kind: Kind,
    @PrimaryKey val ticket: String = UUID.randomUUID().toString(),
    val state: String = "Queued"
)

@SuppressLint("MissingPermission") // Only posts when Android allows notifications.
fun postLocal(context: Context, entry: Entry, media: ByteArray?, sensorName: String = "", channel: String = "events"): String {
    val manager = context.getSystemService(NotificationManager::class.java)!!
    manager.createNotificationChannel(NotificationChannel("events", context.getString(R.string.lp_events), NotificationManager.IMPORTANCE_DEFAULT))
    if (!manager.areNotificationsEnabled() ||
        manager.getNotificationChannel(channel).importance == NotificationManager.IMPORTANCE_NONE) return "Blocked"
    val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    val notice = Notification.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_stat_latchpin)
        .setColor(context.getColor(R.color.ic_launcher_foreground))
        .setContentTitle(context.getString(R.string.lp_event_title).withSensorName(sensorName))
        .setContentText(entry.message())
        .setWhen(entry.time)
        .setVisibility(Notification.VISIBILITY_PRIVATE)
        .setPublicVersion(Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_latchpin)
            .setContentTitle(context.getString(R.string.lp_event_title)).build())
        .setContentIntent(open)
        .setAutoCancel(true)
    if (entry.details != null) notice.setStyle(Notification.BigTextStyle().bigText(entry.message()))
    if (media != null) {
        if (entry.kind.audio) {
            val play = PendingIntent.getActivity(context, entry.id.toInt(),
                Intent(context, ClipActivity::class.java).putExtra("entry", entry.id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            notice.addAction(Notification.Action.Builder(null, "Play clip", play).build())
        } else {
            notice.setStyle(Notification.BigPictureStyle().bigPicture(BitmapFactory.decodeByteArray(media, 0, media.size)))
        }
    }
    manager.notify("latchpin-event-${entry.id}", 2, notice.build())
    return "Posted"
}

class Heartbeats {
    private val last = mutableMapOf<Target, Long>()
    fun due(elapsed: Long, routes: Map<Target, Route>): Map<Target, String> =
        routes.filter { (target, route) ->
            val ready = route.heartbeat && elapsed - (last[target] ?: 0L) >= route.minutes * 60000L
            if (ready) last[target] = elapsed
            ready
        }.mapValues { it.value.revision }
}

class AlertHub(
    private val app: Latchpin,
    private val key: () -> javax.crypto.SecretKey = ::deviceKey,
    private val open: (String) -> HttpsURLConnection = { URL(it).openConnection() as HttpsURLConnection }
) {
    private val prefs = app.getSharedPreferences("alerts", 0)
    @Volatile var sensorName = prefs.getString(SENSOR_NAME,null).orEmpty()
        private set
    val accounts = MatrixAccounts(prefs,key,open)
    val problem = MutableStateFlow("")
    val routes = MutableStateFlow<Map<Target, Route>>(emptyMap())
    @Volatile var activeSession: String? = null
    private val workers = Target.entries.associateWith { Executors.newSingleThreadScheduledExecutor() }
    private val media = linkedMapOf<Long, ByteArray>()

    init {
        try {
            routes.value = (prefs.all - SESSION - SENSOR_NAME).map { (name, value) ->
                val target = Target.valueOf(name)
                target to decodeRoute(target, value as String, key)
            }.toMap().filter { (target, route) ->
                val legacy = target == Target.MATRIX && route.fingerprint.isBlank()
                if (legacy) problem.value = "Matrix disabled · configure a new E2EE device and verify the recipient."
                !legacy
            }
        } catch (_: Exception) {
            problem.value = "Alert settings unavailable. Reconfigure destinations before sending."
        }
    }

    @Synchronized fun remember(id: Long, bytes: ByteArray) {
        media[id] = bytes
        if (media.size > 10) media.remove(media.keys.first())
    }

    @Synchronized fun attachment(id: Long) = media[id]

    @SuppressLint("UseKtx") // Need the commit result to avoid activating unsaved destinations.
    fun save(draft: Map<Target, Route>, name: String = sensorName) {
        val trimmed = name.trim()
        require(validSensorName(trimmed))
        val updated = draft.filterValues { it.enabled }.mapValues { (target, route) ->
            require(route.problem(target) == null)
            if (route == routes.value[target]) route else route.copy(revision = UUID.randomUUID().toString())
        }
        val edit = prefs.edit().clear()
        if (trimmed.isNotEmpty()) edit.putString(SENSOR_NAME,trimmed)
        updated.forEach { (target, route) -> edit.putString(target.name, route.encode(target, key)) }
        accounts.commit(edit,updated[Target.MATRIX])
        sensorName = trimmed
        routes.value = updated
        problem.value = ""
    }

    fun plan(kind: Kind): Map<Target, String> {
        val source = kind.source() ?: return emptyMap()
        return routes.value.filterValues { source in it.sources }.mapValues { it.value.revision }
    }

    fun wantsMedia(source: Source) = routes.value.values.any { it.media && source in it.sources }

    fun dispatch(job: Delivery, attempt: Int = 0) {
        val delay = listOf(0L, 15L, 60L)[attempt]
        workers.getValue(job.target).schedule({
            deliver(app.timeline, job, attempt)
        }, delay, TimeUnit.SECONDS)
    }

    val matrixStatus = MutableStateFlow<Pair<String?,String>>(null to "")

    fun signIn(route: Route) = MatrixSignIn(accounts,route) { seconds,task ->
        workers.getValue(Target.MATRIX).schedule(task,seconds.toLong(),TimeUnit.SECONDS)
    }

    fun pairing(route: Route): PairingSession {
        val wire = accounts.wire(route)
        return PairingSession(workers.getValue(Target.MATRIX), { discoverDevices(route,wire) }) { device, exchange ->
            pairDevice(app,key,route,wire,device,exchange)
        }
    }

    fun verifyMatrix(route: Route) {
        matrixStatus.value = route.matrixBinding() to "Checking encrypted room and recipient…"
        workers.getValue(Target.MATRIX).execute {
            matrix(route,null,"",null)
        }
    }

    internal fun matrix(route: Route, event: Entry?, ticket: String, media: ByteArray?): String {
        return try {
            val result = encryptedMatrix(app,key,route,accounts.wire(route),event,ticket,media,sensorName)
            matrixStatus.value = route.matrixBinding() to if (event == null) result else "Last alert encrypted · recipient verified"
            result
        } catch (_: LinkageError) {
            matrixStatus.value = route.matrixBinding() to "Matrix blocked · encryption library unavailable."
            "Failed"
        } catch (error: Exception) {
            matrixStatus.value = route.matrixBinding() to "Matrix blocked · ${matrixProblem(error)}"
            "Retry"
        }
    }

    // One best-effort status alert per route. Storage is broken, so do not touch Room,
    // attach captured media or retry. Matrix always uses the same encrypted sender.
    internal fun storageFailure(session: String) {
        val event = Entry(session, Kind.STOP, details = "local storage unavailable")
        for ((target, route) in mapOf(Target.LOCAL to Route()) + routes.value) {
            workers.getValue(target).execute { sendFailure(target,route,event) }
        }
    }

    internal fun sendFailure(target: Target, route: Route, event: Entry) {
        if (target != Target.LOCAL && routes.value[target] != route) return
        val job = Delivery(0,target,route.revision,event.kind)
        try {
            when (target) {
                Target.LOCAL -> postLocal(app,event,null,sensorName,if (route.enabled) "events" else "monitor")
                Target.MATRIX -> matrix(route,event,job.ticket,null)
                Target.NTFY -> publish(route,job,event,null,sensorName,open)
            }
        } catch (_: Exception) {
            // Never re-enter a broken outbox or fall back to another route.
        }
    }

    fun retry() {
        app.write { pending().forEach { dispatch(it) } }
    }

    fun deliver(log: Timeline, job: Delivery, attempt: Int = 0) {
        try {
            deliverFromOutbox(log,job,attempt)
        } catch (_: android.database.sqlite.SQLiteDatabaseLockedException) {
            // The durable pending job is still available for manual retry.
        } catch (error: android.database.sqlite.SQLiteException) {
            // Route database failures to the same serial shutdown path as event writes.
            app.write { throw error }
        }
    }

    private fun deliverFromOutbox(log: Timeline, job: Delivery, attempt: Int) {
        val current = log.delivery(job.ticket)
        if (current.state !in listOf("Queued", "Retry", "Failed")) return
        val event = log.event(job.entryId)
        val route = routes.value[job.target]
        val pulse = event.kind == Kind.HEARTBEAT || event.kind.pulseSource != null
        var state = when {
            route == null || route.revision != job.revision -> "Cancelled"
            pulse && activeSession != event.session -> "Expired"
            else -> {
                val wants = route.allows(event.kind)
                val described = route.describe(event)
                val bytes = if (wants) attachment(event.id) else null
                try {
                    val result = if (job.target == Target.LOCAL) postLocal(app, described, bytes, sensorName)
                        else if (job.target == Target.MATRIX) matrix(route,described,job.ticket,bytes)
                        else publish(route, job, described, bytes, sensorName, open)
                    if (wants && bytes == null && result in listOf("Posted", "Accepted")) "$result · media unavailable" else result
                } catch (_: Exception) {
                    "Retry"
                }
            }
        }
        if (state == "Retry" && (attempt == 2 || pulse)) state = if (pulse) "Expired" else "Failed"
        log.update(job.copy(state = state))
        if (state == "Retry") dispatch(job, attempt + 1)
    }
}
