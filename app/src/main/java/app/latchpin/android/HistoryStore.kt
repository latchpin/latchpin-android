package app.latchpin.android

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.core.content.edit
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKey
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

internal fun storageMessage(error: Exception): String = when (error) {
    is android.database.sqlite.SQLiteFullException -> "Local log unavailable. Free up storage and reopen Latchpin."
    is java.security.UnrecoverableKeyException -> "Cannot decrypt history. Reopen Latchpin to retry. Do not clear app storage."
    is HistoryMissing -> error.message!!
    is HotJournal -> "Unfinished database journal. Migration paused to protect the original files. Keep app storage intact."
    is java.security.ProviderException, is java.security.KeyStoreException -> "Key service unavailable. Reopen Latchpin to retry."
    is LegacyFailure -> if (error.cause is android.database.sqlite.SQLiteFullException) storageMessage(error.cause as android.database.sqlite.SQLiteFullException) else "Cannot verify the previous log. Its files were kept. Reopen to retry migration."
    else -> "Local log unavailable. Monitoring disabled."
}

internal class HistoryKeyLost : java.security.UnrecoverableKeyException("Cannot decrypt history")
internal class HotJournal : IllegalStateException()
internal class HistoryMissing : IllegalStateException("Encrypted history file or key information is missing.")
internal class LegacyFailure(cause: Exception) : IllegalStateException("Legacy database unavailable",cause)

private const val OLD = "events.db"
private const val NEW = "history.db"

// Only the serial history writer opens this store. No other code opens the legacy file.
internal class HistoryStore(
    private val context: Context,
    private val key: (String,Boolean) -> SecretKey = ::keystoreKey,
    private val load: (String) -> Unit = System::loadLibrary,
    private val factory: (ByteArray) -> SupportSQLiteOpenHelper.Factory = ::SupportOpenHelperFactory
) {
    private val location = context.getSharedPreferences("history-location",0)
    private val name = location.getString("active",NEW)!!
    private fun metadata(file: String) = context.getSharedPreferences(if (file == NEW) "history" else file,0)
    private val previous = location.getStringSet("previous",emptySet())!! - name

    // Archives keep their own keys and queues. Never create an empty file for a lost archive.
    private fun previousDatabase(file: String): EventDatabase {
        check(file in previous)
        val prefs = metadata(file)
        check(prefs.getBoolean("ready",false))
        return openFile(file,prefs)
    }

    fun earlier(cutoff: Long?): List<String> = previous.filter { file ->
        try {
            val db = previousDatabase(file)
            try {
                if (cutoff != null) db.timeline().expire(cutoff)
                db.timeline().latest()
                true
            } finally { db.close() }
        } catch (_: Exception) {
            false // An unavailable old key must never disable the selected history.
        }
    }

    @android.annotation.SuppressLint("UseKtx")
    fun requestReturn(file: String) {
        previousDatabase(file).close()
        check(location.edit().putString("next",file).commit())
    }

    // Switch only after a new, independently keyed database has survived a reopen.
    // The old database, its wrapped key and any pending work remain untouched.
    @android.annotation.SuppressLint("UseKtx","ApplySharedPref") // Pointer rollback must finish before a retry.
    fun startFresh() {
        check(!context.getDatabasePath(OLD).exists())
        val next = "history-${java.util.UUID.randomUUID()}.db"
        val nextPrefs = context.getSharedPreferences(next,0)
        repeat(2) { openFile(next,nextPrefs).close() }
        select(next)
    }

    @android.annotation.SuppressLint("UseKtx","ApplySharedPref")
    private fun select(next: String) {
        if (!location.edit().putString("active",next).putStringSet("previous",previous + name - next).remove("next").commit()) {
            location.edit().putString("active",name).putStringSet("previous",previous).commit()
            error("Cannot save history selection")
        }
    }
    internal val corrupt = android.database.DatabaseErrorHandler { error("Damaged legacy history") }

    fun open(): EventDatabase {
        // Switch only at process start, never under a running alert worker.
        location.getString("next",null)?.let { prior ->
            val db = try {
                previousDatabase(prior)
            } catch (_: Exception) {
                location.edit { remove("next") }
                return openFile(name,metadata(name))
            }
            try {
                select(prior)
                return db
            } catch (failure: Exception) {
                db.close()
                throw failure
            }
        }
        return openFile(name,metadata(name))
    }

    @android.annotation.SuppressLint("UseKtx")
    private fun openFile(fileName:String, metadata:android.content.SharedPreferences): EventDatabase {
        try {
            load("sqlcipher")
        } catch (error: LinkageError) {
            throw IllegalStateException("Encrypted storage unavailable",error)
        }
        val installed = metadata.getBoolean("ready",false)
        val file = context.getDatabasePath(fileName)
        val legacy = context.getDatabasePath(OLD)
        if (installed && file.length() == 0L) throw HistoryMissing()
        val journal = java.io.File(legacy.path + "-journal")
        val hot = legacy.exists() && journal.length() > 512 && hasJournalHeader(journal)
        if (legacy.exists()) {
            val bytes = legacy.length() + java.io.File(legacy.path + "-wal").length() + journal.length()
            if (android.os.StatFs(context.dataDir.path).availableBytes < 3 * bytes + 4_194_304)
                throw android.database.sqlite.SQLiteFullException()
        }
        val wrapped = metadata.getString("wrapped",null) ?: run {
            if (file.exists()) throw HistoryMissing()
            val alias = "Latchpin.$fileName"
            val random = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val blob = seal(fileName,Base64.getEncoder().encodeToString(random)) {
                key(alias,true)
            }
            check(metadata.edit().putString("alias",alias).putString("wrapped",blob).commit())
            blob
        }
        fun connect(): EventDatabase {
            val passphrase = try {
                unseal(fileName,wrapped) {
                    key(metadata.getString("alias",ALIAS)!!,false)
                }
            } catch (error: javax.crypto.AEADBadTagException) {
                throw HistoryKeyLost().apply { initCause(error) }
            }
            return Room.databaseBuilder(context,EventDatabase::class.java,fileName)
                .openHelperFactory(factory(passphrase.toByteArray()))
                .setJournalMode(RoomDatabase.JournalMode.TRUNCATE).build()
        }
        var db = connect()
        try {
            db.openHelper.writableDatabase
            if (context.getDatabasePath(OLD).exists()) {
                // If interrupted, compare the committed copy again. Never overwrite either file.
                val scratch = java.io.File(legacy.path+".recovery")
                try {
                    val source = if (hot) {
                        legacy.copyTo(scratch, overwrite=true)
                        journal.copyTo(java.io.File(scratch.path+"-journal"),overwrite=true)
                        scratch
                    } else legacy
                    val mode = if (hot) SQLiteDatabase.OPEN_READWRITE else SQLiteDatabase.OPEN_READONLY
                    val old = SQLiteDatabase.openDatabase(source.path,null,mode,corrupt)
                    try {
                        verifySource(old)
                        check(old.version in 1..4)
                        if (!installed && db.timeline().latest() == null) {
                            db.runInTransaction { transfer(old,db,true) }
                        }
                        db.close()
                        db = connect()
                        transfer(old,db,false)
                    } finally { old.close() }
                } finally {
                    if (hot) check(context.deleteDatabase(scratch.name))
                }
            }
            if (!installed) check(metadata.edit().putBoolean("ready",true).commit())
            if (legacy.exists()) {
                check(context.deleteDatabase(OLD))
            } else if (installed) {
                // A crash can leave sidecars after SQLite removes the main file.
                // Retry each leftover independently whenever this ready history opens.
                for (suffix in listOf("-journal", "-wal", "-shm", ".recovery", ".recovery-journal",
                    ".recovery-wal", ".recovery-shm")) {
                    try {
                        java.nio.file.Files.deleteIfExists(java.io.File(legacy.path + suffix).toPath())
                    } catch (_: Exception) {
                        android.util.Log.w("LatchpinHistory", "Legacy cleanup deferred for $suffix")
                    }
                }
            }
            return db
        } catch (error: Exception) {
            db.close()
            if (legacy.exists()) throw LegacyFailure(error)
            throw error
        }
    }

    internal fun verifySource(db: SQLiteDatabase) {
        check(db.isDatabaseIntegrityOk)
    }

    internal fun hasJournalHeader(file: java.io.File): Boolean =
        java.io.DataInputStream(file.inputStream()).use {
            when (it.readLong()) {
                0L -> false
                0xd9d505f920a163d7UL.toLong() -> true
                else -> throw HotJournal()
            }
        }

    private fun transfer(old: SQLiteDatabase, db: EventDatabase, copy: Boolean) {
        val target = db.openHelper.writableDatabase
        fun table(name: String, order: String) {
            val sql = "SELECT * FROM $name ORDER BY $order"
            old.rawQuery(sql,null).use { source ->
                // Only use known column names. v1–3 omit nullable columns added later.
                val names = source.columnNames.toList()
                val columns = names.joinToString(",")
                check(names.all { it.matches(Regex("[a-zA-Z]+")) })
                if (copy) {
                    val args = names.joinToString(",") { "?" }
                    while (source.moveToNext()) {
                        target.execSQL("INSERT INTO $name ($columns) VALUES ($args)", row(source))
                    }
                } else {
                    target.query("SELECT $columns FROM $name ORDER BY $order").use { copied ->
                        check(source.count == copied.count)
                        while (source.moveToNext()) {
                            copied.moveToNext() // counts match and both queries are ordered by primary key
                            check(row(source).contentEquals(row(copied)))
                        }
                    }
                }
            }
        }
        table("Entry","id")
        if (old.version >= 3) table("Delivery","ticket")
    }

    private fun row(c: Cursor) = Array<Any?>(c.columnCount) { i ->
        when (c.getType(i)) {
            Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
            Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
            else -> c.getString(i)
        }
    }
}
