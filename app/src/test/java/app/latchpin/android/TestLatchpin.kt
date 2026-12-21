package app.latchpin.android

import androidx.room.Room

// SQLCipher JNI requires Android. Exercise the real encrypted store in instrumentation tests.
class TestLatchpin : Latchpin() {
    lateinit var db: EventDatabase
    val platformOpen = openHistory
    override fun onCreate() {
        openHistory = { Room.inMemoryDatabaseBuilder(this,EventDatabase::class.java).build().also { db=it } }
        super.onCreate()
    }
}
