package app.latchpin.android

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class HubDeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun platformKeystoreRoundTripAndAuthentication() {
        val route = Route(true, server="https://alerts.example.invalid", destination="test",
            token="not-a-real-token", media=true, heartbeat=true, minutes=60)
        val encrypted = route.encode(Target.NTFY, ::deviceKey)
        assertFalse(encrypted.contains(route.token))
        assertEquals(route,decodeRoute(Target.NTFY,encrypted,::deviceKey))
        assertThrows(Exception::class.java) { decodeRoute(Target.MATRIX,encrypted,::deviceKey) }
    }

    @Test fun v2UpgradeDoesNotAlertOnHistoryAndPreservesQueuedWork() {
        val name = "hub-upgrade-test.db"
        fun open() = Room.databaseBuilder(app, EventDatabase::class.java, name).build()
        try {
            app.openOrCreateDatabase(name,0,null).use { old ->
                old.execSQL("CREATE TABLE Entry (session TEXT NOT NULL, kind TEXT NOT NULL, time INTEGER NOT NULL, delta REAL, threshold REAL, id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, batteryPercent INTEGER)")
                old.execSQL("INSERT INTO Entry VALUES ('past','REAR_CAMERA',123,NULL,15,1,NULL)")
                old.version = 2
            }
            val db = open()
            val job = try {
                val log = db.timeline()
                assertEquals("past",log.latest()!!.session)
                assertTrue(log.pending().isEmpty())
                log.enqueue(Entry("new",Kind.POWER_DISCONNECTED),mapOf(Target.MATRIX to "test")).single()
            } finally { db.close() }
            val reopened = open()
            try { assertEquals(job, reopened.timeline().pending().single()) }
            finally { reopened.close() }
        } finally { app.deleteDatabase(name) }
    }

    @Test fun upgradeFromVersionThreePreservesHistoryAndQueuedJobs() {
        val name = "hub-upgrade-v3.db"
        try {
            app.openOrCreateDatabase(name,0,null).use { old ->
                old.execSQL("CREATE TABLE Entry (session TEXT NOT NULL, kind TEXT NOT NULL, time INTEGER NOT NULL, delta REAL, threshold REAL, id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, batteryPercent INTEGER)")
                old.execSQL("CREATE TABLE Delivery (entryId INTEGER NOT NULL, target TEXT NOT NULL, revision TEXT NOT NULL, kind TEXT NOT NULL, ticket TEXT NOT NULL PRIMARY KEY, state TEXT NOT NULL)")
                old.execSQL("INSERT INTO Entry VALUES ('s','ARMED',10,NULL,NULL,1,NULL)")
                old.execSQL("INSERT INTO Delivery VALUES (1,'LOCAL','rev','ARMED','ticket','Queued')")
                old.version = 3
            }
            val db = Room.databaseBuilder(app,EventDatabase::class.java,name).build()
            try {
                val log = db.timeline()
                assertEquals(Entry("s",Kind.ARMED,10,id=1),log.latest())
                assertEquals("ticket",log.pending().single().ticket)
                log.append(Entry("s",Kind.HEARTBEAT,details="Status"))
                assertEquals("Status",log.latest()?.details)
            } finally { db.close() }
        } finally { app.deleteDatabase(name) }
    }


    @Test fun installedHistorySurvivesEncryption() {
        val dao = (app.applicationContext as Latchpin).timeline
        assertFalse("Plaintext database remains",app.getDatabasePath("events.db").exists())
        val file = app.getDatabasePath("history.db")
        assertTrue(file.exists())
        assertFalse(file.inputStream().use { String(it.readNBytes(16)) }.startsWith("SQLite format"))
        org.junit.Assume.assumeTrue("Requires seeded migration from device_suite.py",
            InstrumentationRegistry.getArguments().getString("seeded") == "yes")
        for (candidate in file.parentFile!!.listFiles()!!.filter { it.name.startsWith("history.db") }) {
            assertFalse(String(candidate.readBytes(),Charsets.ISO_8859_1).contains("private-synthetic-"))
        }
        // The wrong wrapping key must fail before opening or replacing the installed history.
        val wrong = javax.crypto.spec.SecretKeySpec(ByteArray(32){77},"AES")
        assertThrows(java.security.GeneralSecurityException::class.java) {
            HistoryStore(app,{_,_->wrong}).open()
        }
        repeat(513) { i ->
            val n=i+1
            assertEquals(Entry("upgrade-test",if(n==513) Kind.STOP else Kind.MOTION,100L+n,
                id=n.toLong(),details="private-synthetic-$n"),dao.event(n.toLong()))
            if (n<513) assertEquals(Delivery(n.toLong(),Target.LOCAL,"old",Kind.MOTION,
                "test-$n",listOf("Queued","Retry","Failed","Posted")[n%4]),dao.delivery("test-$n"))
        }
        assertEquals(384,dao.pending().size)
    }


    @Test fun wrongDatabasePassphraseDoesNotReplaceAnEncryptedFile() {
        System.loadLibrary("sqlcipher")
        val name = "wrong-key-test.db"
        fun open(key:Byte) = Room.databaseBuilder(app,EventDatabase::class.java,name)
            .openHelperFactory(net.zetetic.database.sqlcipher.SupportOpenHelperFactory(ByteArray(32){key}))
            .build()
        try {
            val first = open(23)
            try { first.timeline().append(Entry("sealed",Kind.STOP,111)) } finally { first.close() }
            val wrong = open(32)
            try { assertThrows(Exception::class.java) { wrong.timeline().latest() } } finally { wrong.close() }
            val next = open(23)
            try { assertEquals("sealed",next.timeline().latest()?.session) } finally { next.close() }
        } finally { app.deleteDatabase(name) }
    }

}
