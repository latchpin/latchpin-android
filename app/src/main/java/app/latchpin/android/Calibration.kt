package app.latchpin.android

import kotlin.math.log10
import kotlin.math.pow

val margins = listOf(5, 10, 25, 50)

fun validMargin(value: Int) = if (value in margins) value else margins.first()

const val DEFAULT_CAMERA_PERCENT = 15
const val CAMERA_PERCENT_KEY = "cameraPercent"

fun validCameraPercent(value: Int) = if (value in 1..100) value else DEFAULT_CAMERA_PERCENT

sealed interface MediaTrigger {
    fun add(value: Float)
    val error: String?
    val threshold: Float
    val summary: String
}

/** Frame comparisons validate the feed during arming. Scene activity never sets the trigger. */
class CameraTrigger(private val name: String, private val percent: Int) : MediaTrigger {
    private var comparisons = 0
    override fun add(value: Float) { comparisons++ }
    override val error: String? get() = if (comparisons < 3) "$name · Too few frames. Check access and retry." else null
    override val threshold = percent.toFloat()
    override val summary = "$name · trigger $percent% changed"
}

/** Audio arrives in dBFS but is averaged as RMS amplitude. */
class SoundBaseline(private val margin: Int) : MediaTrigger {
    private var sum = 0.0
    private var count = 0

    override fun add(value: Float) {
        sum += 10.0.pow(value / 20.0)
        count++
    }

    private val mean get() = sum / count
    private val factor get() = 1 + margin / 100.0
    override val threshold get() = (20 * log10(mean * factor)).toFloat()

    override val error: String? get() = when {
        count < 5 -> "Sound · Too few baseline samples. Check access and retry."
        threshold > 0f -> "Sound · Baseline too high. Reduce background activity or margin."
        else -> null
    }

    val audioBaseline get() = (20 * log10(mean)).toFloat()
    override val summary get() = "Sound · baseline %.2f · trigger %.2f dBFS".format(20 * log10(mean), threshold)
}
