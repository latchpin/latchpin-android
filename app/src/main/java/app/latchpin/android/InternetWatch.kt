package app.latchpin.android

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.time.Instant

// Android validates the default network. No Latchpin probe, host, Wi-Fi identity or location.
fun validatedInternet(manager: ConnectivityManager): Boolean? = try {
    manager.getNetworkCapabilities(manager.activeNetwork)
        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ?: false
} catch (_: SecurityException) {
    null // Unknown access must not manufacture a loss or recovery.
}

class InternetWatch {
    private var next = 0L
    private var online = false
    private var lost: Long? = null
    var status = "unknown"
        private set

    fun poll(now: Long, time: Long, session: String, check: () -> Boolean?): Entry? {
        if (now < next) return null
        next = now + 5000
        status = "unknown"
        val current = check() ?: return null
        status = if (current) "online" else "offline"
        if (current == online) return null
        online = current
        if (!current) {
            lost = time
            return Entry(session,Kind.INTERNET_LOST,time)
        }
        val start = lost ?: return null
        lost = null
        return Entry(session,Kind.INTERNET_RESTORED,time,details="lost at ${Instant.ofEpochMilli(start)}")
    }
}
