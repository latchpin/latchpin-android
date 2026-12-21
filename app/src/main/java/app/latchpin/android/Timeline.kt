package app.latchpin.android

import android.app.Application
import androidx.core.content.edit
import androidx.room.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

enum class Kind { START, MOTION, STOP, INTERRUPTED, UNAVAILABLE, POWER_CONNECTED, POWER_DISCONNECTED, AUDIO, CAMERA, FRONT_CAMERA, REAR_CAMERA, ARMED, HEARTBEAT,
    INTERNET_LOST, INTERNET_RESTORED, PULSE_AUDIO, PULSE_FRONT, PULSE_REAR, SIGNAL, UNKNOWN }

// Leave future values intact on disk. Older clients may read them, never forward them.
class EventKinds {
    @TypeConverter fun encode(kind: Kind): String = kind.name
    @TypeConverter fun decode(value: String): Kind =
        Kind.entries.firstOrNull { it.name == value } ?: Kind.UNKNOWN
}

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
    Kind.UNKNOWN, Kind.SIGNAL, Kind.INTERNET_LOST, Kind.INTERNET_RESTORED, Kind.PULSE_AUDIO, Kind.PULSE_FRONT, Kind.PULSE_REAR,
    Kind.START, Kind.ARMED, Kind.HEARTBEAT, Kind.MOTION, Kind.POWER_CONNECTED, Kind.POWER_DISCONNECTED, Kind.AUDIO, Kind.CAMERA, Kind.FRONT_CAMERA, Kind.REAR_CAMERA -> Entry(last.session, Kind.INTERRUPTED)
    else -> null
}

@Dao
abstract class Timeline {
    @Insert abstract fun append(entry: Entry): Long
    @Insert abstract fun queue(jobs: List<Delivery>)
    @Update abstract fun update(job: Delivery)
    // Do not resurrect a superseded job when an in-flight request finishes late.
    @Query("""UPDATE Delivery SET state = :state WHERE ticket = :ticket
        AND state IN ('Queued','Retry','Failed')""")
    abstract fun complete(ticket: String, state: String): Int

    @Query("""UPDATE Delivery SET state = 'Expired'
        WHERE kind = 'SIGNAL' AND state IN ('Queued','Retry','Failed')
        AND entryId IN (SELECT id FROM Entry WHERE session = :session
        AND (:prefix IS NULL OR substr(details,1,length(:prefix)) = :prefix))""")
    abstract fun expireSignals(session: String, prefix: String?)

    @Query("""UPDATE Delivery SET state = 'Expired'
        WHERE kind = 'SIGNAL' AND state IN ('Queued','Retry','Failed')""")
    abstract fun expirePastSignals()
    // A timer can outlive an expired receipt. Read the event and check eligibility together.
    @Query("""SELECT e.* FROM Entry e JOIN Delivery d ON e.id = d.entryId
        WHERE d.ticket = :ticket AND d.state IN ('Queued','Retry','Failed')""")
    abstract fun pendingEvent(ticket: String): Entry?

    @Query("SELECT * FROM Delivery WHERE ticket = :ticket")
    abstract fun delivery(ticket: String): Delivery
    @Query("SELECT * FROM Delivery WHERE state IN ('Queued','Retry','Failed') ORDER BY entryId")
    abstract fun pending(): List<Delivery>
    @Query("SELECT COUNT(*) FROM Delivery WHERE state IN ('Queued','Retry','Failed')")
    abstract fun pendingCount(): Flow<Int>
    @Query("SELECT * FROM Delivery WHERE entryId IN (SELECT id FROM Entry ORDER BY id DESC LIMIT 200) ORDER BY target")
    abstract fun receipts(): Flow<List<Delivery>>

    @Transaction
    open fun enqueue(event: Entry, plan: Map<Target, String>): List<Delivery> {
        // SIGNAL details have a stable input name followed by a one-word state.
        if (event.kind == Kind.SIGNAL) expireSignals(event.session, event.details.orEmpty().substringBeforeLast(" ") + " ")
        if (event.kind in setOf(Kind.STOP, Kind.UNAVAILABLE, Kind.INTERRUPTED)) expireSignals(event.session, null)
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

    // Keep the active session (identified by its latest non-terminal entry) until it closes.
    @Query("""DELETE FROM Delivery WHERE entryId IN (SELECT id FROM Entry WHERE time < :before
        AND session NOT IN (SELECT session FROM Entry WHERE id = (SELECT MAX(id) FROM Entry)
            AND kind NOT IN ('STOP','INTERRUPTED','UNAVAILABLE')))
        AND entryId NOT IN (SELECT entryId FROM Delivery WHERE state IN ('Queued','Retry','Failed'))""")
    abstract fun expireReceipts(before: Long)
    // Recovery reads the last remaining row. Keep the closing marker with a pending alert
    // so expiring the rest of that session cannot look like a crash on the next launch.
    @Query("""
        DELETE FROM Entry WHERE time < :before AND id NOT IN (SELECT entryId FROM Delivery)
        AND session NOT IN (SELECT session FROM Entry WHERE id = (SELECT MAX(id) FROM Entry)
            AND kind NOT IN ('STOP','INTERRUPTED','UNAVAILABLE'))
        AND NOT (kind IN ('STOP','INTERRUPTED','UNAVAILABLE') AND session IN (
            SELECT e.session FROM Entry e JOIN Delivery d ON e.id = d.entryId
            WHERE d.state IN ('Queued','Retry','Failed')
        ))
    """)
    abstract fun expireEvents(before: Long)
    @Transaction
    open fun expire(before: Long) {
        expireReceipts(before)
        expireEvents(before)
    }

    @Transaction
    open fun recover() {
        expirePastSignals()
        interruption(latest())?.let { append(it) }
    }
}

@TypeConverters(EventKinds::class)
@Database(entities = [Entry::class, Delivery::class], version = 4,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4)])
abstract class EventDatabase : RoomDatabase() {
    abstract fun timeline(): Timeline
}

data class SoundGuide(val baseline: Float, val trigger: Float)

data class Status(val text: String = "Off", val running: Boolean = false, val inputs: Inputs = Inputs(),
    val calibration: String = "", val soundGuide: SoundGuide? = null, val startedAt: Long = 0L,
    val elapsedBase: Long = 0L, val unavailable: Set<Kind> = emptySet())

@OptIn(ExperimentalCoroutinesApi::class)
open class Latchpin : Application() {
    var sessionId: String? = null
    val live = LivePanel()
    val status = MutableStateFlow(Status())
    internal var openHistory: () -> EventDatabase = { HistoryStore(this).open() }
    private val available = MutableStateFlow<Timeline?>(null)
    val timeline by lazy { openHistory().timeline().also { available.value = it } }
    val alerts by lazy { AlertHub(this) }
    val pendingAlerts = available.filterNotNull().flatMapLatest { it.pendingCount() }
    val receipts = available.filterNotNull().flatMapLatest { it.receipts() }
    val entries = available.filterNotNull().flatMapLatest { it.recent() }
    // Serialise recovery, session boundaries and writes even across rapid stop/start cycles.
    private val writer = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    @Volatile var failed = false
        private set

    val recovery = MutableStateFlow(false)
    internal var prepareHistory: () -> Unit = { HistoryStore(this).startFresh() }

    fun startFresh() {
        if (!recovery.compareAndSet(true,false)) return
        writer.launch {
            try {
                prepareHistory()
                timeline.latest()
                failed = false
                prune()
                status.value = Status("New history ready. Check your alert destinations before starting.")
            } catch (error: Exception) {
                status.value = Status(storageMessage(error))
                recovery.value = true
            }
        }
    }

    internal val retention by lazy { getSharedPreferences("retention",0) }

    @android.annotation.SuppressLint("UseKtx","ApplySharedPref") // Roll back an unsuccessful commit before allowing more pruning.
    fun saveRetention(days: Int, complete: (Boolean) -> Unit) {
        writer.launch {
            val previous = retention.getInt("days",0)
            val saved = retention.edit().putInt("days",days).commit()
            if (saved) {
                retention.edit { remove("lastWall").remove("lastElapsed") }
                prune()
            } else retention.edit().putInt("days",previous).commit()
            android.os.Handler(mainLooper).post { complete(saved) }
        }
    }

    val clockPaused = MutableStateFlow(false)
    val earlier = MutableStateFlow<List<String>>(emptyList())
    fun prune() {
        write {
            val days = retention.getInt("days",0)
            val wall = System.currentTimeMillis()
            val elapsed = android.os.SystemClock.elapsedRealtime()
            val lastWall = retention.getLong("lastWall",wall)
            val lastElapsed = retention.getLong("lastElapsed",elapsed)
            val expected = if (elapsed >= lastElapsed) elapsed - lastElapsed else 0L
            // Refuse irreversible expiry after a large clock discontinuity. Saving a
            // policy again authenticates the user and establishes a fresh reference.
            clockPaused.value = days > 0 && wall-lastWall-expected > 86_400_000L
            if (clockPaused.value) return@write
            retention.edit { putLong("lastWall",wall).putLong("lastElapsed",elapsed) }
            val cutoff = if (days > 0) wall - days * 86_400_000L else null
            if (cutoff != null) expire(cutoff)
            earlier.value = HistoryStore(this@Latchpin).earlier(cutoff)
        }
    }

    internal var selectEarlier: (String) -> Unit = { HistoryStore(this).requestReturn(it) }

    // Authentication and Start arrive on the main thread. Block Start immediately,
    // including while the serial writer is still verifying the selected history.
    @Volatile private var selectingHistory = false

    fun historyBlocksStart(): Boolean {
        if (!selectingHistory && !getSharedPreferences("history-location", 0).contains("next")) return false
        status.value = Status("Off · Restart Latchpin to finish switching history before monitoring")
        return true
    }

    fun requestReturn(file:String) {
        if (sessionId != null || selectingHistory) return
        selectingHistory = true
        writer.launch {
            val result = try {
                selectEarlier(file)
                Status("History selected. Restart Latchpin to switch logs.")
            } catch (_: Exception) {
                Status("Earlier history unavailable. Current log unchanged.")
            }
            status.value = result
            selectingHistory = false
        }
    }

    override fun onCreate() {
        super.onCreate()
        write { recover() }
        prune()
    }

    fun record(entry: Entry, plan: Map<Target, String> = alerts.plan(entry.kind),
        media: java.util.concurrent.CompletableFuture<ByteArray?> = java.util.concurrent.CompletableFuture.completedFuture(null)) {
        // Snapshot consent at detection. Dispatch only after Room commits the event and outbox.
        write(alerts.activeSession) {
            val jobs = enqueue(entry, plan)
            media.thenAccept { bytes ->
                if (bytes != null) alerts.remember(jobs.first().entryId, bytes)
                for (job in jobs) alerts.dispatch(job)
            }
        }
    }

    fun write(armedAtRequest: String? = null, action: Timeline.() -> Unit) {
        writer.launch {
            if (failed) return@launch
            try {
                timeline.action()
            } catch (error: Exception) {
                failed = true
                withContext(Dispatchers.Main) {
                    recovery.value = (error is HistoryKeyLost || error is HistoryMissing) &&
                        !getDatabasePath("events.db").exists()
                    val reason = storageMessage(error)
                    status.value = Status(reason)
                    (armedAtRequest ?: alerts.activeSession)?.let { alerts.storageFailure(it) }
                    stopService(android.content.Intent(this@Latchpin, MonitorService::class.java))
                }
            }
        }
    }
}
