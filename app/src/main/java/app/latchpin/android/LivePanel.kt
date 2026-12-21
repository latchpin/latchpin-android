package app.latchpin.android

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.ImageProxy
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Main-thread only. One thumbnail per visible feed and one peak RMS reading per second. */
class LivePanel {
    var visible = false
    val dark = mutableStateMapOf<Lens, Boolean>()
    val frames = mutableStateMapOf<Lens, Bitmap>()
    private var second = 0L
    var levels by mutableStateOf(List<Float?>(30) { null })
        private set

    fun preview(lens: Lens, image: ImageProxy, isDark: Boolean) {
        dark[lens] = isDark
        if (!visible) return
        try {
            val scale = 320f / maxOf(image.width, image.height)
            val transform = Matrix().apply {
                setScale(scale, scale)
                postRotate(image.imageInfo.rotationDegrees.toFloat())
            }
            frames[lens] = Bitmap.createBitmap(image.toBitmap(), 0, 0, image.width, image.height, transform, true)
        } catch (_: RuntimeException) {
            // Thumbnail conversion is optional and must not change signal health.
            frames.remove(lens)
        }
    }

    fun sound(ms: Long, value: Float?) {
        val now = ms / 1000
        val elapsed = (now - second).coerceIn(0, 30).toInt()
        second = now
        val next = levels.drop(elapsed) + List(elapsed) { null }
        if (value != null && value > (next.last() ?: Float.NEGATIVE_INFINITY)) {
            levels = next.dropLast(1) + value
        } else levels = next
    }

    fun clear() {
        frames.clear()
        dark.clear()
        levels = List(30) { null }
    }
}

@Composable
fun Dashboard(live: LivePanel, status: Status) {
    if (status.running && status.text != "Monitoring") return
    val inputs = status.inputs
    if (!inputs.camera) Detail(stringResource(R.string.lp_camera_off))
    else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (lens in inputs.lens.feeds) {
            val name = lens.label.substringBefore(' ')
            val frame = live.frames[lens]
            Box(Modifier.weight(1f).clip(corners).background(colorResource(R.color.lp_preview))) {
                if (frame != null) Image(frame.asImageBitmap(), "$name live view", Modifier.matchParentSize())
                Column(Modifier.fillMaxWidth().heightIn(min = 132.dp).padding(8.dp),
                    verticalArrangement = Arrangement.SpaceBetween) {
                    val state = if (lens.event in status.unavailable) "Unavailable"
                        else if (frame == null) "Waiting" else if (live.dark[lens] == true) "Dark" else "Live"
                    Text("$name · $state", Modifier.background(colorResource(R.color.lp_preview)).padding(2.dp),
                        color = Color.White, style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.lp_preview),
                        Modifier.background(colorResource(R.color.lp_preview)).padding(2.dp),
                        color = colorResource(R.color.lp_caption), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    if (inputs.mic) SoundChart(live.levels, status.soundGuide)
}

private fun scale(value: Float) = ((value + 96f) / 96f).coerceIn(0f, 1f)

@Composable
private fun SoundChart(levels: List<Float?>, guide: SoundGuide?) {
    val latest = levels.last()
    val flag = colorResource(R.color.lp_event)
    val ink = MaterialTheme.colorScheme.primary.copy(alpha = .85f)
    val limit = guide?.trigger ?: Float.POSITIVE_INFINITY
    val heights = levels.map { it ?: -96f }
    val count = heights.count { it >= limit }
    val description = stringResource(R.string.lp_chart_cd, count)
    Panel {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.lp_chart), style = MaterialTheme.typography.titleSmall)
            Text(if (latest == null) "Waiting" else "Now ${latest.roundToInt()} dBFS".replace('-', '−'), style = mono)
        }
        Box(Modifier.fillMaxWidth().height(84.dp).semantics { contentDescription = description }) {
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.Bottom) {
                heights.forEachIndexed { i, peak ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.BottomCenter) {
                        Box(Modifier.fillMaxWidth(.68f).fillMaxHeight(scale(peak))
                            .background(if (peak >= limit) flag else ink).testTag("peak-$i"))
                    }
                }
            }
            if (guide != null) {
                HorizontalDivider(Modifier.offset(y = 83.dp * (1 - scale(guide.baseline))),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth().offset(y = 82.dp * (1 - scale(guide.trigger))),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    repeat(40) { Spacer(Modifier.weight(1f).height(1.25.dp).background(flag)) }
                }
            }
        }
        if (guide != null) {
            Text("Solid · baseline %.2f dBFS".format(guide.baseline), style = compact)
            Text("Dashed · trigger %.2f dBFS".format(guide.trigger), style = compact)
            Detail("$count of 30 seconds at or above the trigger. Each bar shows a one-second peak.")
        } else Detail("One-second peaks · newest on the right")
    }
}
