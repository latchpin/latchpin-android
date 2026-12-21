package app.latchpin.android

/** Per input, per armed session. All times are elapsedRealtime milliseconds. */
internal class SignalWatch {
    var lost = false
        private set
    // A delayed watchdog tick breaks confirmation, but cannot end an outage.
    private var inOutage = false
    private var staleTicks = 0
    private var freshSince = -1L
    private var unstable = false
    private val outages = ArrayDeque<Long>()

    fun pause() {
        staleTicks = 0
        freshSince = -1
    }

    /** A hard error closes an input immediately. Silence and missed frames require confirmation. */
    fun check(now: Long, last: Long, hard: Boolean = false): String? {
        val age = now - last
        if (hard || age > 5000) {
            freshSince = -1
            staleTicks++
            if (!inOutage) {
                inOutage = true
                while (outages.isNotEmpty() && now - outages.first() >= 900_000) outages.removeFirst()
                if (!unstable) outages.addLast(now)
            }
            val newlyLost = !lost && (hard || staleTicks >= 2)
            if (newlyLost) lost = true
            // Count near misses as well, including repeated six-second gaps.
            if (outages.size >= 3) {
                unstable = true
                outages.clear()
                return "unstable"
            }
            return if (newlyLost && !unstable) "unavailable" else null
        }
        inOutage = false
        staleTicks = 0
        if (age > 2500) {
            freshSince = -1
            return null
        }
        if (freshSince < 0) freshSince = now
        val duration = now - freshSince
        if (unstable && duration >= 600_000) {
            unstable = false
            return "restored"
        }
        if (lost && duration >= 10_000) {
            lost = false
            if (!unstable) return "restored"
        }
        return null
    }
}

/** Never schedule callbacks outside the service tick. At most three attempts per session. */
internal class ReopenBudget {
    private val delays = longArrayOf(10_000, 30_000, 60_000)
    private var attempt = 0
    private var since = -1L

    fun due(now: Long, needed: Boolean): Boolean {
        if (!needed) {
            since = -1
            return false
        }
        if (since < 0) since = now
        if (attempt >= delays.size || now - since < delays[attempt]) return false
        attempt++
        since = now
        return true
    }
}
