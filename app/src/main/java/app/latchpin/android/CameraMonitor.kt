package app.latchpin.android

import android.os.SystemClock
import androidx.camera.core.CameraSelector
import androidx.camera.core.ConcurrentCamera
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.lifecycle.LifecycleService
import com.google.common.util.concurrent.ListenableFuture
import kotlin.math.abs

/** Main-executor callbacks serialize with Stop. Keep only a sparse, in-memory luma grid. */
class CameraMonitor(
    private val changed: (Float, ImageProxy) -> Unit,
    private val unavailable: () -> Unit,
    private val preview: (ImageProxy?) -> Unit
) : ImageAnalysis.Analyzer {
    val analysis = ImageAnalysis.Builder()
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
    private var closed = false
    private var previous: IntArray? = null
    private var nextFrame = 0L
    private var lastSignal = -1L

    override fun analyze(image: ImageProxy) {
        try {
            val now = SystemClock.elapsedRealtime()
            if (closed || now < nextFrame) return
            nextFrame = now + 200
            val plane = image.planes[0]
            val buffer = plane.buffer
            val grid = IntArray(32 * 24) { index ->
                val x = index % 32 * image.width / 32
                val y = index / 32 * image.height / 24
                buffer.get(y * plane.rowStride + x * plane.pixelStride).toInt() and 255
            }
            // Blank feeds (including privacy switches) must not become motion events.
            if (grid.all { it <= 16 }) {
                previous = null
                preview(null)
                return
            }
            preview(image)
            lastSignal = now
            val old = previous
            previous = grid
            if (old != null) {
                val count = grid.indices.count { abs(grid[it] - old[it]) >= 24 }
                changed(count * 100f / grid.size, image)
            }
        } catch (_: RuntimeException) {
            unavailable()
        } finally {
            image.close()
        }
    }

    fun stale(now: Long) = lastSignal < 0 || now - lastSignal > 5000

    fun close() {
        closed = true
        analysis.clearAnalyzer()
        previous = null
    }
}

class CameraSession(
    private val lens: Lens,
    live: LivePanel,
    changed: (Kind, Float, ImageProxy) -> Unit,
    private val unavailable: (String) -> Unit
) {
    private var provider: ProcessCameraProvider? = null
    private var closed = false
    private val feeds = lens.feeds.associateWith { side ->
        val kind = side.event
        CameraMonitor({ value, image -> changed(kind, value, image) }, { unavailable("${side.label} unavailable") }) {
            live.preview(side, it)
        }
    }

    fun start(owner: LifecycleService, future: ListenableFuture<ProcessCameraProvider>) {
        future.addListener({
            if (!closed) {
                try {
                    val ready = future.get()
                    feeds.values.forEach { it.analysis.setAnalyzer(owner.mainExecutor, it) }
                    if (lens == Lens.BOTH) {
                        val facing = mapOf(Lens.FRONT to CameraSelector.LENS_FACING_FRONT,
                            Lens.REAR to CameraSelector.LENS_FACING_BACK)
                        val pair = ready.availableConcurrentCameraInfos.first { group ->
                            group.map { it.lensFacing }.containsAll(facing.values)
                        }
                        val configs = feeds.map { (side, monitor) ->
                            val info = pair.first { it.lensFacing == facing.getValue(side) }
                            val group = UseCaseGroup.Builder().addUseCase(monitor.analysis).build()
                            ConcurrentCamera.SingleCameraConfig(info.cameraSelector, group, owner)
                        }
                        provider = ready
                        ready.bindToLifecycle(configs)
                    } else {
                        val selector = if (lens == Lens.FRONT) CameraSelector.DEFAULT_FRONT_CAMERA
                            else CameraSelector.DEFAULT_BACK_CAMERA
                        ready.bindToLifecycle(owner, selector, feeds.getValue(lens).analysis)
                        provider = ready
                    }
                } catch (_: Exception) {
                    unavailable(if (lens == Lens.BOTH) "Dual cameras unsupported or unavailable. Choose one camera."
                        else "${lens.label} unavailable. Check camera access.")
                }
            }
        }, owner.mainExecutor)
    }

    fun missing(now: Long) = feeds.entries.firstOrNull { it.value.stale(now) }?.key

    fun close() {
        closed = true
        feeds.values.forEach { it.close() }
        provider?.let {
            if (lens == Lens.BOTH) it.unbindAll() else it.unbind(feeds.getValue(lens).analysis)
        }
    }
}
