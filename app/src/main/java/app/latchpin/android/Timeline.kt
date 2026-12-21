package app.latchpin.android

import android.app.Application
import androidx.room.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

enum class Kind { START, MOTION, STOP, INTERRUPTED, UNAVAILABLE, POWER_CONNECTED, POWER_DISCONNECTED, AUDIO, CAMERA, FRONT_CAMERA, REAR_CAMERA, ARMED, HEARTBEAT,
    INTERNET_LOST, INTERNET_RESTORED, PULSE_AUDIO, PULSE_FRONT, PULSE_REAR }

@Entity
data class Entry(
    val session: String,
    val kind: Kind,
    val time: Long = System.currentTimeMillis(),
    val delta: Float? = null,
    val threshold: Float? = null,
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val batteryPercent: Int? = null,
    val details: String? = null
)

fun interruption(last: Entry?): Entry? = when (last?.kind) {
    Kind.INTERNET_LOST, Kind.INTERNET_RESTORED, Kind.PULSE_AUDIO, Kind.PULSE_FRONT, Kind.PULSE_REAR,
    Kind.START, Kind.ARMED, Kind.HEARTBEAT, Kind.MOTION, Kind.POWER_CONNECTED, Kind.POWER_DISCONNECTED, Kind.AUDIO, Kind.CAMERA, Kind.FRONT_CAMERA, Kind.REAR_CAMERA -> Entry(last.session, Kind.INTERRUPTED)
    else -> null
}

@Dao
abstract class Timeline {
    @Insert abstract fun append(entry: Entry): Long
    @Insert abstract fun queue(jobs: List<Delivery>)
    @Update abstract fun update(job: Delivery)
    @Query("SELECT * FROM Delivery WHERE ticket = :ticket")
    abstract fun delivery(ticket: String): Delivery
    @Query("SELECT * FROM Delivery WHERE state IN ('Queued','Retry','Failed') ORDER BY entryId")
    abstract fun pending(): List<Delivery>
    @Query("SELECT * FROM Delivery WHERE entryId IN (SELECT id FROM Entry ORDER BY id DESC LIMIT 200) ORDER BY target")
    abstract fun receipts(): Flow<List<Delivery>>

    @Transaction
    open fun enqueue(event: Entry, plan: Map<Target, String>): List<Delivery> {
        val id = append(event)
        val jobs = plan.map { (target, revision) -> Delivery(id, target, revision, event.kind) }
        queue(jobs)
        return jobs
    }

    @Query("SELECT * FROM Entry WHERE id = :id") abstract fun event(id: Long): Entry
    @Query("SELECT * FROM Entry ORDER BY id DESC LIMIT 1")
    abstract fun latest(): Entry?
    @Query("SELECT * FROM Entry ORDER BY id DESC LIMIT 200")
    abstract fun recent(): Flow<List<Entry>>

    @Transaction
    open fun recover() {
        interruption(latest())?.let { append(it) }
    }
}

@Database(entities = [Entry::class, Delivery::class], version = 4,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4)])
abstract class EventDatabase : RoomDatabase() {
    abstract fun timeline(): Timeline
}

data class SoundGuide(val baseline: Float, val trigger: Float)

data class Status(val text: String = "Off", val running: Boolean = false, val inputs: Inputs = Inputs(),
    val calibration: String = "", val soundGuide: SoundGuide? = null, val startedAt: Long = 0L,
    val elapsedBase: Long = 0L)

class Latchpin : Application() {
    val live = LivePanel()
    val status = MutableStateFlow(Status())
    val timeline by lazy {
        Room.databaseBuilder(this, EventDatabase::class.java, "events.db").build().timeline()
    }
    val alerts by lazy { AlertHub(this) }
    val receipts by lazy { timeline.receipts() }
    val entries by lazy { timeline.recent() }
    // Serialise recovery, session boundaries and writes even across rapid stop/start cycles.
    private val writer = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    @Volatile var failed = false
        private set

    override fun onCreate() {
        super.onCreate()
        write { recover() }
    }

    fun record(entry: Entry, plan: Map<Target, String> = alerts.plan(entry.kind),
        media: java.util.concurrent.CompletableFuture<ByteArray?> = java.util.concurrent.CompletableFuture.completedFuture(null)) {
        // Snapshot consent at detection. Dispatch only after Room commits the event and outbox.
        write {
            val jobs = enqueue(entry, plan)
            media.thenAccept { bytes ->
                if (bytes != null) alerts.remember(jobs.first().entryId, bytes)
                for (job in jobs) alerts.dispatch(job)
            }
        }
    }

    fun write(action: Timeline.() -> Unit) {
        writer.launch {
            if (failed) return@launch
            try {
                timeline.action()
            } catch (_: Exception) {
                failed = true
                withContext(Dispatchers.Main) {
                    status.value = Status("Local log unavailable. Monitoring disabled.")
                    stopService(android.content.Intent(this@Latchpin, MonitorService::class.java))
                }
            }
        }
    }
}
