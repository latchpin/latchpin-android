package app.latchpin.android

import kotlin.math.abs
import kotlin.math.sqrt

data class Reading(val ms: Long, val x: Float, val y: Float, val z: Float) {
    val magnitude get() = sqrt(x*x + y*y + z*z)
}

data class Motion(val delta: Float, val threshold: Float)

/** One instance per session. All times use elapsed realtime, including sensor timestamps. */
class MotionPolicy(startMs: Long, val margin: Int = 5) {
    val armAt = startMs + 5_000
    private var baseline = 0.0
    private var squaredDeviations = 0.0
    private val noise get() = sqrt(squaredDeviations / samples)
    private val threshold get() = (baseline * margin / 100 + 2 * noise).toFloat()
    val summary get() = "Motion · rest %.2f · noise %.2f · trigger Δ %.2f m/s²".format(baseline, noise, threshold)
    private var samples = 0
    private var previousHit: Long? = null
    private var eligibleAt = armAt
    private var lastMs = startMs - 1
    val calibrated get() = samples >= 10

    fun accept(sample: Reading): Motion? {
        val time = sample.ms
        if (time <= lastMs) return null
        lastMs = time
        val magnitude = sample.magnitude
        if (!magnitude.isFinite() || magnitude == 0f) {
            previousHit = null
            return null
        }
        if (time < armAt) {
            // Ignore the initial placement, then average gravity while the phone rests.
            if (time >= armAt - 2_000) {
                // Welford's update retains only the mean and sum of squared deviations.
                val difference = magnitude - baseline
                baseline += difference / (++samples)
                squaredDeviations += difference * (magnitude - baseline)
            }
            return null
        }
        if (!calibrated || time < eligibleAt) return null
        val delta = abs(magnitude - baseline).toFloat()
        val prior = previousHit
        previousHit = if (delta >= threshold) time else null
        if (previousHit == null || prior == null || time - prior > 150) return null
        previousHit = null
        eligibleAt = time + 3_000
        return Motion(delta, threshold)
    }
}
