package app.latchpin.android

import android.content.ContextWrapper
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.security.KeyStore
import java.util.UUID

// Never seed or destroy the application's own database, preferences or key.
class RecoveryDeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "fixture-${UUID.randomUUID()}"
    private val legacy = "$prefix-old.db"
    private val initial = "$prefix.db"
    private val context = object : ContextWrapper(app) {
        override fun getDatabasePath(name:String) = app.getDatabasePath(if(name=="events.db") legacy else name)
        override fun deleteDatabase(name:String) = app.deleteDatabase(if(name=="events.db") legacy else name)
        override fun getSharedPreferences(name:String,mode:Int) = app.getSharedPreferences("$prefix-$name",mode)
    }
    private val location=context.getSharedPreferences("history-location",0)
    private val store=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun fixture(test:()->Unit) {
        check(location.edit().putString("active",initial).commit())
        try { test() } finally {
            for(name in setOf(initial,location.getString("active",initial)!!)) {
                check(name==initial || name.matches(Regex("history-[0-9a-f-]+[.]db")))
                app.deleteDatabase(name)
                app.deleteSharedPreferences("$prefix-$name")
                store.deleteEntry("Latchpin.$name")
            }
            app.deleteDatabase(legacy)
            app.deleteSharedPreferences("$prefix-history-location")
        }
    }

    @Test fun migratesOlderRoomSchemasIntoCipher() {
        for(v in 1..3) fixture {
            app.openOrCreateDatabase(legacy,0,null).use { db ->
                val battery=if(v>1) ",batteryPercent INTEGER" else ""
                db.execSQL("CREATE TABLE Entry (session TEXT, kind TEXT, time INTEGER, delta REAL, threshold REAL, id INTEGER PRIMARY KEY AUTOINCREMENT $battery)")
                db.execSQL("INSERT INTO Entry(session,kind,time,delta,id) VALUES ('test','MOTION',41,2.25,77)")
                if(v==3) {
                    db.execSQL("CREATE TABLE Delivery(entryId INTEGER,target TEXT,revision TEXT,kind TEXT,ticket TEXT PRIMARY KEY,state TEXT)")
                    db.execSQL("INSERT INTO Delivery VALUES (77,'MATRIX','old','MOTION','t','Retry')")
                }
                db.version=v
            }
            repeat(2) {
                val db=HistoryStore(context).open()
                try {
                    assertEquals(Entry("test",Kind.MOTION,41,2.25f,id=77),db.timeline().latest())
                    assertEquals(if(v==3) 1 else 0,db.timeline().pending().size)
                } finally { db.close() }
            }
            assertFalse(app.getDatabasePath(legacy).exists())
        }
    }

    @Test fun lostKeyPreservesOriginalAndAllowsSeparateHistory() = fixture {
        val db=HistoryStore(context).open()
        db.timeline().enqueue(Entry("sealed",Kind.MOTION),mapOf(Target.LOCAL to "first"))
        db.close()
        val original=app.getDatabasePath(initial)
        val bytes=original.readBytes()
        store.deleteEntry("Latchpin.$initial")
        assertThrows(java.security.UnrecoverableKeyException::class.java){HistoryStore(context).open()}
        assertFalse(store.containsAlias("Latchpin.$initial"))
        HistoryStore(context).startFresh()
        val fresh=HistoryStore(context).open()
        assertNull(fresh.timeline().latest())
        assertTrue(fresh.timeline().pending().isEmpty())
        fresh.timeline().append(Entry("after",Kind.STOP))
        fresh.close()
        val reopened=HistoryStore(context).open()
        assertEquals("after",reopened.timeline().latest()!!.session)
        reopened.close()
        assertArrayEquals(bytes,original.readBytes())
        assertTrue(context.getSharedPreferences(initial,0).contains("wrapped"))
    }

    @Test fun existingSharedKeyDatabaseStillOpens() = fixture {
        val db=HistoryStore(context).open()
        db.timeline().append(Entry("before",Kind.STOP))
        db.close()
        val metadata=context.getSharedPreferences(initial,0)
        val secret=unseal(initial,metadata.getString("wrapped",null)!!) { keystoreKey("Latchpin.$initial",false) }
        check(metadata.edit().remove("alias").putString("wrapped",seal(initial,secret,::deviceKey)).commit())
        val upgraded=HistoryStore(context).open()
        assertEquals("before",upgraded.timeline().latest()!!.session)
        upgraded.close()
    }

    @Test fun cleanupFailureDoesNotBlockHistory() = fixture {
        val db = HistoryStore(context).open()
        try {
            db.timeline().enqueue(Entry("preserved", Kind.MOTION), mapOf(Target.LOCAL to "original"))
        } finally { db.close() }
        val base = app.getDatabasePath(legacy).path
        val blocked = java.io.File(base + "-wal")
        val child = blocked.resolve("preserve")
        val later = java.io.File(base + "-shm")
        try {
            assertTrue(blocked.mkdir())
            child.writeText("keep")
            later.writeText("legacy")
            val next = HistoryStore(context).open()
            try {
                assertEquals("preserved", next.timeline().latest()!!.session)
                assertEquals("original", next.timeline().pending().single().revision)
                assertEquals("keep", child.readText())
                assertFalse(later.exists())
            } finally { next.close() }
        } finally {
            child.delete()
            blocked.delete()
            later.delete()
        }
    }

    @Test fun orphanedLegacyFilesRemovedWithoutChangingEncryptedHistory() = fixture {
        val db = HistoryStore(context).open()
        try {
            db.timeline().enqueue(Entry("preserved", Kind.MOTION), mapOf(Target.LOCAL to "original"))
        } finally { db.close() }
        val files = listOf("-wal", "-shm", "-journal", ".recovery", ".recovery-journal").map {
            java.io.File(app.getDatabasePath(legacy).path + it).apply { writeBytes(ByteArray(768) { 1 }) }
        }
        try {
            val next = HistoryStore(context).open()
            try {
                assertEquals("preserved", next.timeline().latest()!!.session)
                assertEquals("original", next.timeline().pending().single().revision)
                assertTrue(files.none { it.exists() })
            } finally { next.close() }
        } finally { files.forEach { it.delete() } }
    }

    @Test fun damagedPageCannotTriggerDeletion() = fixture {
        val db=HistoryStore(context).open()
        db.timeline().append(Entry("before",Kind.STOP))
        db.close()
        val file=app.getDatabasePath(initial)
        java.io.RandomAccessFile(file,"rw").use { it.seek(4096);it.write(ByteArray(4096)) }
        val broken=file.readBytes()
        assertThrows(Exception::class.java) {
            val reopened=HistoryStore(context).open()
            try { reopened.openHelper.readableDatabase.query("PRAGMA integrity_check").use { it.moveToFirst() } }
            finally { reopened.close() }
        }
        assertArrayEquals(broken,file.readBytes())
    }

    @Test fun interruptedRollbackUsesOnlyCommittedRows() = fixture {
        org.junit.Assume.assumeTrue("Requires hot fixture from device_suite.py",
            InstrumentationRegistry.getArguments().getString("hot") == "yes")
        val file=app.getDatabasePath(legacy)
        val journal=java.io.File(file.path+"-journal")
        app.filesDir.resolve("fixture-hot").copyTo(file)
        app.filesDir.resolve("fixture-hot-journal").copyTo(journal)
        val db=HistoryStore(context).open()
        try {
            assertEquals("A".repeat(3000),db.timeline().event(54).session)
            assertEquals(100,runBlocking { db.timeline().recent().first() }.size)
        } finally { db.close() }
        assertFalse(file.exists())
        assertFalse(journal.exists())
        assertFalse(java.io.File(file.path+".recovery").exists())
    }

    @Test fun encryptedSignalsAndFutureKindsSurviveReopen() = fixture {
        fun withStore(block: (EventDatabase) -> Unit) {
            val db = HistoryStore(context).open()
            try { block(db) } finally { db.close() }
        }
        withStore { db ->
            db.timeline().enqueue(Entry("test",Kind.SIGNAL,1,details="Front camera unavailable"),mapOf(Target.LOCAL to "x"))
            db.openHelper.writableDatabase.execSQL("INSERT INTO Entry(session,kind,time) VALUES ('test','FUTURE_KIND',2)")
        }
        withStore { db ->
            val log = db.timeline()
            assertEquals("UNKNOWN",log.latest()!!.kind.name)
            assertEquals(Kind.SIGNAL,log.pending().single().kind)
            val recent = kotlinx.coroutines.runBlocking { log.recent().first() }
            assertEquals(listOf("UNKNOWN","SIGNAL"),recent.map { it.kind.name })
            log.recover()
            assertEquals(Kind.INTERRUPTED,log.latest()!!.kind)
            assertTrue(log.pending().isEmpty())
            log.expire(3)
        }
    }

}
