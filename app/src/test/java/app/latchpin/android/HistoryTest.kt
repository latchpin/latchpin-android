package app.latchpin.android

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import javax.crypto.spec.SecretKeySpec
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class HistoryTest {
    private val app = RuntimeEnvironment.getApplication() as Latchpin
    private val key = SecretKeySpec(ByteArray(32){8},"AES")
    private fun store() = HistoryStore(app,{_,_->key},{}) { FrameworkSQLiteOpenHelperFactory() }
    private val prefs = app.getSharedPreferences("history",0)
    @Before fun capacity() {
        org.robolectric.shadows.ShadowStatFs.registerStats(app.dataDir,100000,90000,90000)
    }
    private fun seed(v:Int=4) {
        app.openOrCreateDatabase("events.db",0,null).use {
            it.execSQL("CREATE TABLE Entry (id INTEGER PRIMARY KEY, session TEXT, kind TEXT, time INTEGER, delta REAL, threshold REAL)")
            it.execSQL("INSERT INTO Entry VALUES (42,'s','MOTION',1234,1.75,NULL)")
            if(v>=3) {
                it.execSQL("CREATE TABLE Delivery (ticket TEXT, entryId INTEGER, target TEXT, revision TEXT, kind TEXT, state TEXT)")
                it.execSQL("INSERT INTO Delivery VALUES ('t',42,'MATRIX','rev','MOTION','Retry')")
            }
            it.version=v
        }
    }

    @Test fun cleanupFailureDoesNotBlockHistory() = runBlocking<Unit>(Dispatchers.IO) {
        seed()
        store().open().close()
        val base = app.getDatabasePath("events.db").path
        val blocked = java.io.File(base + "-wal")
        assertTrue(blocked.mkdir())
        val child = blocked.resolve("preserve").apply { writeText("keep") }
        val later = java.io.File(base + "-shm").apply { writeText("legacy") }
        val db = store().open()
        try {
            assertEquals(42L, db.timeline().latest()!!.id)
            assertEquals("t", db.timeline().pending().single().ticket)
            assertEquals("keep", child.readText())
            assertFalse(later.exists())
        } finally { db.close() }
    }

    @Test fun removesOnlyLegacySidecarsAfterVerifiedMigration() = runBlocking<Unit>(Dispatchers.IO) {
        seed()
        store().open().close()
        val base = app.getDatabasePath("events.db").path
        val orphans = listOf("-journal", "-wal", "-shm", ".recovery", ".recovery-journal",
            ".recovery-wal", ".recovery-shm").map { java.io.File(base + it).apply { writeBytes(ByteArray(768) { 1 }) } }
        val other = java.io.File(base + ".recovery-backup").apply { writeText("keep") }
        val db = store().open()
        try {
            assertEquals(42L, db.timeline().latest()!!.id)
            assertEquals("t", db.timeline().pending().single().ticket)
        } finally { db.close() }
        assertTrue(orphans.none { it.exists() })
        assertEquals("keep", other.readText())
    }

    @Test fun verifiesBothTablesAndReopensBeforeRemovingSource() = runBlocking<Unit>(Dispatchers.IO) {
        seed()
        repeat(2) {
            val db=store().open()
            assertEquals(Entry("s",Kind.MOTION,1234,1.75f,id=42),db.timeline().latest())
            assertEquals(Delivery(42,Target.MATRIX,"rev",Kind.MOTION,"t","Retry"),db.timeline().pending().single())
            db.close()
        }
        assertFalse(app.getDatabasePath("events.db").exists())
        assertTrue(app.getDatabasePath("history.db").exists())
        prefs.edit().clear().commit()
        assertThrows(IllegalStateException::class.java) { store().open() }
        assertTrue(app.getDatabasePath("history.db").exists())
    }

    @Test fun interruptedCopyAndOldSchema() = runBlocking<Unit>(Dispatchers.IO) {
        seed(1)
        var connects = 0
        val interrupted = HistoryStore(app,{_,_->key},{}) {
            if (++connects == 2) error("interruption")
            FrameworkSQLiteOpenHelperFactory()
        }
        assertThrows(IllegalStateException::class.java) { interrupted.open() }
        assertTrue(app.getDatabasePath("events.db").exists())
        val next = store().open()
        assertEquals(42L,next.timeline().latest()!!.id)
        next.close()
    }

    @Test fun retentionProtectsPendingAlertsAndTheirEntries() = runBlocking<Unit>(Dispatchers.IO) {
        val db = store().open()
        val log = db.timeline()
        for (state in listOf("Posted","Accepted","Queued","Failed","Retry")) {
            val job = log.enqueue(Entry("old",Kind.MOTION,0), mapOf(Target.LOCAL to "a")).single()
            log.update(job.copy(state=state))
        }
        log.append(Entry("recent",Kind.STOP,1000))
        log.expire(1000)
        assertEquals(3,log.pending().size)
        assertEquals(listOf(3L,4L,5L,6L),db.openHelper.readableDatabase.query("SELECT id FROM Entry ORDER BY id").use {
            buildList { while(it.moveToNext()) add(it.getLong(0)) }
        })
        db.close()
    }

    @Test fun unexpectedSchemaAndMissingDestinationAreNeverReset() = runBlocking<Unit>(Dispatchers.IO) {
        seed(5)
        assertThrows(IllegalStateException::class.java) { store().open() }
        assertTrue(app.getDatabasePath("events.db").exists())
        app.deleteDatabase("events.db")
        store().open().close()
        app.deleteDatabase("history.db")
        assertThrows(IllegalStateException::class.java) { store().open() }
    }

    @Test fun startupFailsClosedWithoutKeystoreOrCipher() {
        assertThrows(Exception::class.java) { (app as TestLatchpin).platformOpen() }
        assertThrows(IllegalStateException::class.java) { HistoryStore(app,{_,_->key}).open() }
        assertThrows(Exception::class.java) { HistoryStore(app,load={assertEquals("sqlcipher",it)}).open() }
        val database = org.mockito.Mockito.mock(EventDatabase::class.java)
        org.mockito.Mockito.mockConstruction(HistoryStore::class.java) { mock,_ ->
            org.mockito.Mockito.`when`(mock.open()).thenReturn(database)
        }.use { assertSame(database,(app as TestLatchpin).platformOpen()) }
    }

    @Test fun copyMustMatchOnReopen() = runBlocking<Unit>(Dispatchers.IO) {
        seed()
        var connects = 0
        val first = HistoryStore(app,{_,_->key},{}) {
            if (++connects == 2) app.openOrCreateDatabase("events.db",0,null).use { it.execSQL("UPDATE Entry SET time=73") }
            FrameworkSQLiteOpenHelperFactory()
        }
        assertThrows(IllegalStateException::class.java) { first.open() }
        app.openOrCreateDatabase("events.db",0,null).use { it.execSQL("DELETE FROM Entry") }
        assertThrows(IllegalStateException::class.java) { store().open() }
        assertTrue(app.getDatabasePath("events.db").exists())
    }

    @Test fun unknownOrMalformedLegacyDataRemainsIntact() = runBlocking<Unit>(Dispatchers.IO) {
        seed(0)
        assertThrows(IllegalStateException::class.java) { store().open() }
        app.openOrCreateDatabase("events.db",0,null).use {
            it.version=1
            it.execSQL("ALTER TABLE Entry ADD COLUMN [bad name] TEXT")
        }
        assertThrows(IllegalStateException::class.java) { store().open() }
        assertTrue(app.getDatabasePath("events.db").exists())
    }

    @Test fun failedStorageCommitsAndCleanupNeverEraseOriginal() = runBlocking<Unit>(Dispatchers.IO) {
        seed()
        val bad = object : android.content.ContextWrapper(app) {
            override fun deleteDatabase(name:String) = false
        }
        assertThrows(IllegalStateException::class.java) { HistoryStore(bad,{_,_->key},{}) { FrameworkSQLiteOpenHelperFactory() }.open() }
        assertTrue(app.getDatabasePath("events.db").exists())
        store().open().close()
        assertFalse(app.getDatabasePath("events.db").exists())
    }


    @Test fun storageMetadataMustBeDurable() = runBlocking<Unit>(Dispatchers.IO) {
        val broken = org.mockito.Mockito.mock(android.content.SharedPreferences.Editor::class.java,
            org.mockito.Mockito.RETURNS_SELF)
        for (write in 1..2) {
            val failing = object : android.content.SharedPreferences by prefs {
                var calls=0
                override fun edit() = if (++calls == write) broken else prefs.edit()
            }
            val context = object : android.content.ContextWrapper(app) {
                override fun getSharedPreferences(name:String,mode:Int) = failing
            }
            val db = HistoryStore(context,{_,_->key},{}) { FrameworkSQLiteOpenHelperFactory() }
            assertThrows(IllegalStateException::class.java) { db.open() }
        }
        val damaged=org.mockito.Mockito.mock(SQLiteDatabase::class.java)
        assertThrows(IllegalStateException::class.java) { store().verifySource(damaged) }
        val raw = SQLiteDatabase.create(null)
        assertThrows(IllegalStateException::class.java) { store().corrupt.onCorruption(raw) }
        assertTrue(raw.isOpen)
        raw.close()
    }


    @Test fun expiredStopDoesNotTurnAPendingAlertIntoAnInterruption() = runBlocking<Unit>(Dispatchers.IO) {
        val db = store().open()
        val log = db.timeline()
        val job = log.enqueue(Entry("old",Kind.MOTION,0),mapOf(Target.LOCAL to "a")).single()
        log.append(Entry("old",Kind.STOP,10))
        log.expire(1000)
        log.recover()
        assertEquals(Kind.STOP,log.latest()?.kind)
        log.update(job.copy(state="Posted"))
        log.expire(1000)
        assertEquals(null,log.latest())
        db.close()
    }

    @Test fun activeSessionSurvivesPruningAndStillRecordsInterruption() = runBlocking<Unit>(Dispatchers.IO) {
        val db = store().open()
        db.timeline().apply {
            append(Entry("quiet", Kind.START, 1))
            expire(172800000)
            recover()
            assertEquals(Kind.INTERRUPTED, latest()?.kind)
        }
        db.close()
    }
    @Test fun missingHistoryHasActionableError() {
        prefs.edit().putBoolean("ready",true).putString("wrapped","missing").commit()
        val failure = assertThrows(IllegalStateException::class.java) { store().open() }
        assertTrue(failure.message!!.contains("missing"))
        assertFalse(app.getDatabasePath("history.db").exists())
    }


    @Test fun fullDiskBlocksCopyBeforeWritingAMetadataFile() {
        seed()
        org.robolectric.shadows.ShadowStatFs.registerStats(app.dataDir,1,0,0)
        assertThrows(android.database.sqlite.SQLiteFullException::class.java) { store().open() }
        assertFalse(prefs.contains("wrapped"))
        assertTrue(app.getDatabasePath("events.db").exists())
    }

    @Test fun inaccessibleKeyNeverOverwritesExistingHistory() = runBlocking<Unit>(Dispatchers.IO) {
        store().open().close()
        val original=app.getDatabasePath("history.db").readBytes()
        val wrong=HistoryStore(app,{_,_->SecretKeySpec(ByteArray(32),"AES")},{}) { FrameworkSQLiteOpenHelperFactory() }
        val error=assertThrows(Exception::class.java) { wrong.open() }
        assertTrue(storageMessage(error).contains("decrypt"))
        assertArrayEquals(original,app.getDatabasePath("history.db").readBytes())
        wrong.startFresh()
        assertArrayEquals(original,app.getDatabasePath("history.db").readBytes())
        assertNotNull(prefs.getString("wrapped",null))
        HistoryStore(app,{_,_->SecretKeySpec(ByteArray(32),"AES")},{}) { FrameworkSQLiteOpenHelperFactory() }.open().close()
    }


    @Test fun startFreshNeverSkipsLegacyOrLosesActivePointer() = runBlocking<Unit>(Dispatchers.IO) {
        seed()
        assertThrows(IllegalStateException::class.java) { store().startFresh() }
        store().open().close()
        val editor=org.mockito.Mockito.mock(android.content.SharedPreferences.Editor::class.java,org.mockito.Mockito.RETURNS_SELF)
        val location=object:android.content.SharedPreferences by app.getSharedPreferences("history-location",0) {
            override fun edit()=editor
        }
        val wrapper=object:android.content.ContextWrapper(app) {
            override fun getSharedPreferences(name:String,mode:Int) =
                if(name=="history-location") location else super.getSharedPreferences(name,mode)
        }
        assertThrows(IllegalStateException::class.java) {
            HistoryStore(wrapper,{_,_->key},{}) { FrameworkSQLiteOpenHelperFactory() }.startFresh()
        }
        val db=store().open()
        assertEquals(42L,db.timeline().latest()!!.id)
        db.close()
    }

    @Test fun recoveryFailureNeverReenablesMonitoring() = runBlocking<Unit> {
        org.mockito.Mockito.mockConstruction(HistoryStore::class.java).use { stores ->
            app.prepareHistory()
            org.mockito.Mockito.verify(stores.constructed().single()).startFresh()
            app.selectEarlier("history.db")
            org.mockito.Mockito.verify(stores.constructed().last()).requestReturn("history.db")
        }
        app.startFresh()
        app.recovery.value=true
        app.startFresh()
        kotlinx.coroutines.withTimeout(5000) {
            while(!app.recovery.value) kotlinx.coroutines.delay(5)
        }
        assertFalse(app.status.value.running)
        assertTrue(storageMessage(HistoryMissing()).contains("missing"))
        assertTrue(storageMessage(java.security.KeyStoreException()).contains("retry"))
        assertTrue(storageMessage(LegacyFailure(Exception())).contains("kept"))
    }

    @Test fun missingAliasOnLegacyWrapperNeverRegeneratesIt() {
        val mock=org.mockito.Mockito.mock(java.security.KeyStore::class.java)
        org.mockito.Mockito.mockStatic(java.security.KeyStore::class.java).use { ks ->
            ks.`when`<java.security.KeyStore>{ java.security.KeyStore.getInstance("AndroidKeyStore") }.thenReturn(mock)
            prefs.edit().putString("wrapped",seal("history.db","old"){key}).commit()
            assertThrows(java.security.UnrecoverableKeyException::class.java) {
                HistoryStore(app,load={}).open()
            }
            org.mockito.Mockito.verify(mock).getKey("Latchpin.alerts",null)
        }
    }
    @Test fun hotJournalRequiresRecoveryBeforeMigration() {
        seed()
        val journal=java.io.File(app.getDatabasePath("events.db").path+"-journal")
        journal.writeBytes(byteArrayOf(0,2,3)+ByteArray(600))
        val err=assertThrows(Exception::class.java){store().open()}
        assertTrue(storageMessage(err).contains("journal"))
        assertTrue(journal.exists())
        journal.writeBytes(ByteArray(1024))
        assertFalse(assertThrows(Exception::class.java){store().open()} is HotJournal)
        assertTrue(app.getDatabasePath("events.db").exists())
    }


    @Test fun truncatedJournalIsNeverAssumedSafe() {
        val journal=java.io.File(app.cacheDir,"short-journal")
        journal.writeBytes(byteArrayOf(1))
        assertThrows(java.io.EOFException::class.java) { store().hasJournalHeader(journal) }
    }

    @Test fun temporaryProviderFailureCannotOfferRecovery() = runBlocking<Unit>(Dispatchers.IO) {
        store().open().close()
        val busy=HistoryStore(app,{_,_->throw java.security.ProviderException("busy")},{}) { FrameworkSQLiteOpenHelperFactory() }
        val err=assertThrows(Exception::class.java) { busy.open() }
        assertFalse(err is java.security.UnrecoverableKeyException)
        assertTrue(storageMessage(err).contains("retry"))
        store().open().close()
    }
    @Test fun migrationFullErrorIsActionable() {
        assertTrue(storageMessage(LegacyFailure(android.database.sqlite.SQLiteFullException())).contains("Free up storage"))
    }


    @Test fun freshHistoryRemembersPriorDatabase() = runBlocking<Unit>(Dispatchers.IO) {
        val db=store().open()
        db.timeline().enqueue(Entry("prior",Kind.MOTION), mapOf(Target.LOCAL to "first"))
        db.close()
        store().startFresh()
        val location=app.getSharedPreferences("history-location",0)
        assertTrue(location.getStringSet("previous",emptySet())!!.contains("history.db"))
    }

    @Test fun wallClockJumpCannotDestroyCompletedHistory() = runBlocking<Unit>(Dispatchers.IO) {
        // Startup also writes the clock reference. Finish that pass before simulating a jump.
        val ready = java.util.concurrent.CountDownLatch(1)
        app.write { ready.countDown() }
        assertTrue(ready.await(5,java.util.concurrent.TimeUnit.SECONDS))
        val saved=System.currentTimeMillis()
        app.timeline.append(Entry("retain",Kind.STOP,saved-4*86400000L))
        app.retention.edit().putInt("days",1).putLong("lastWall",saved-3650L*86400000)
            .putLong("lastElapsed",android.os.SystemClock.elapsedRealtime()).commit()
        app.prune()
        val done=java.util.concurrent.CountDownLatch(1)
        app.write { done.countDown() }
        assertTrue(done.await(5,java.util.concurrent.TimeUnit.SECONDS))
        assertEquals("retain",app.timeline.latest()?.session)
    }


    @Test fun returnRequiresReadableArchiveAndPreservesPendingJobs() = runBlocking<Unit>(Dispatchers.IO) {
        val first=store().open()
        first.timeline().enqueue(Entry("old",Kind.MOTION,1),mapOf(Target.LOCAL to "r"))
        first.timeline().append(Entry("old",Kind.STOP,2))
        first.close()
        store().startFresh()
        val location=app.getSharedPreferences("history-location",0)
        val other=location.getString("active",null)!!
        location.edit().putStringSet("previous",setOf("history.db","absent")).commit()
        val current=store()
        assertEquals(listOf("history.db"),current.earlier(null))
        assertEquals(listOf("history.db"),current.earlier(100))
        assertThrows(IllegalStateException::class.java){ current.requestReturn("not-listed") }
        val broken = org.mockito.Mockito.mock(android.content.SharedPreferences.Editor::class.java, org.mockito.Mockito.RETURNS_SELF)
        val proxy=object:android.content.SharedPreferences by location {
            override fun edit()=broken
        }
        val ctx=object:android.content.ContextWrapper(app) {
            override fun getSharedPreferences(name:String,mode:Int)=if(name=="history-location")proxy else super.getSharedPreferences(name,mode)
        }
        val fail=HistoryStore(ctx,{_,_->key},{}){FrameworkSQLiteOpenHelperFactory()}
        assertThrows(IllegalStateException::class.java){ fail.requestReturn("history.db") }
        current.requestReturn("history.db")
        assertThrows(IllegalStateException::class.java){ fail.open() }
        assertEquals(other,location.getString("active",null))
        val restored=store().open()
        assertEquals(1,restored.timeline().pending().size)
        restored.close()
        assertEquals(listOf(other),store().earlier(null))
    }

    @Test fun unavailableRequestedArchiveDoesNotBlockCurrentHistory() = runBlocking<Unit>(Dispatchers.IO) {
        val db=store().open()
        db.timeline().append(Entry("current",Kind.STOP))
        db.close()
        app.getSharedPreferences("history-location",0).edit().putString("next","missing").commit()
        val reopened=store().open()
        assertEquals("current",reopened.timeline().latest()!!.session)
        reopened.close()
    }

    @Test fun validRollbackHeaderUsesScratchAndNeverReplacesSourceOnMismatch() = runBlocking<Unit>(Dispatchers.IO) {
        seed()
        val legacy=app.getDatabasePath("events.db")
        val journal=java.io.File(legacy.path+"-journal")
        journal.writeBytes(byteArrayOf(-39,-43,5,-7,32,-95,99,-41)+ByteArray(600))
        val ctx=object:android.content.ContextWrapper(app) {
            override fun deleteDatabase(name:String)=false
        }
        val bad=HistoryStore(ctx,{_,_->key},{}){FrameworkSQLiteOpenHelperFactory()}
        assertThrows(IllegalStateException::class.java) { bad.open() }
        assertTrue(legacy.exists())
        assertTrue(journal.exists())
        val migrated=store().open()
        assertEquals("s",migrated.timeline().latest()!!.session)
        migrated.close()
        assertFalse(java.io.File(legacy.path+".recovery").exists())
    }
}
