package app.latchpin.android

import android.os.SystemClock
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.CameraInfo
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
    private val unavailable: (Int) -> Unit,
    private val preview: (ImageProxy, Boolean) -> Unit
) : ImageAnalysis.Analyzer {
    val analysis = ImageAnalysis.Builder()
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
    private var closed = false
    private var previous: IntArray? = null
    private var previousAt = -1L
    private var nextFrame = 0L
    var lastSignal = -1L
        private set
    private var failures = 0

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
            // Darkness describes the image, not whether the camera delivered a frame.
            preview(image, grid.all { it <= 16 })
            val old = previous
            // Give the first grid a startup grace period. Later isolated grids
            // cannot keep the watchdog healthy without a completed comparison.
            if (previousAt < 0) lastSignal = now
            if (old != null && now - previousAt <= 5000) {
                val count = grid.indices.count { abs(grid[it] - old[it]) >= 24 }
                changed(count * 100f / grid.size, image)
                lastSignal = now
            }
            previous = grid
            previousAt = now
            failures = 0
        } catch (_: RuntimeException) {
            // Keep the last usable grid across transient malformed frames.
            if (++failures == 3) {
                resetComparison()
                lastSignal = -1L
            }
            unavailable(failures)
        } finally {
            image.close()
        }
    }

    fun stale(now: Long) = lastSignal < 0 || now - lastSignal > 5000

    fun resetComparison() { previous = null }

    fun close() {
        closed = true
        analysis.clearAnalyzer()
        previous = null
    }
}

class CameraSession(
    private val lens: Lens,
    private val live: LivePanel,
    private val changed: (Kind, Float, ImageProxy) -> Unit,
    private val unavailable: (Lens, String, Int) -> Unit
) {
    private var provider: ProcessCameraProvider? = null
    private var closed = false
    private val blocked = mutableSetOf<Lens>()
    private val observers = mutableListOf<() -> Unit>()
    private var feeds = newFeeds()

    private fun newFeeds() = lens.feeds.associateWith { side ->
        CameraMonitor({ value, image -> changed(side.event, value, image) },
            { count -> unavailable(side, "${side.label} unavailable", count) }) { image, dark ->
            live.preview(side, image, dark)
        }
    }

    private fun observe(side: Lens, info: CameraInfo) {
        val states = info.cameraState
        val observer = androidx.lifecycle.Observer<CameraState> { state ->
            val code = state.error?.code
            android.util.Log.i("LatchpinCamera", "${side.name} ${state.type} error=$code")
            if (code == CameraState.ERROR_CAMERA_DISABLED) blocked.add(side)
            else if (state.type == CameraState.Type.OPEN) blocked.remove(side)
        }
        states.observeForever(observer)
        observers.add { states.removeObserver(observer) }
    }

    fun start(owner: LifecycleService, future: ListenableFuture<ProcessCameraProvider>) {
        future.addListener({
            if (!closed) {
                try {
                    bind(owner, future.get())
                } catch (_: Exception) {
                    unavailable(lens, if (lens == Lens.BOTH) "Dual cameras unsupported or unavailable. Choose one camera."
                        else "${lens.label} unavailable. Check camera access.", 0)
                }
            }
        }, owner.mainExecutor)
    }

    private fun bind(owner: LifecycleService, ready: ProcessCameraProvider) {
        feeds.values.forEach { it.analysis.setAnalyzer(owner.mainExecutor, it) }
        if (lens == Lens.BOTH) {
            val facing = mapOf(Lens.FRONT to CameraSelector.LENS_FACING_FRONT,
                Lens.REAR to CameraSelector.LENS_FACING_BACK)
            val pair = ready.availableConcurrentCameraInfos.first { group ->
                group.map { it.lensFacing }.containsAll(facing.values)
            }
            val configs = feeds.map { (side, monitor) ->
                val info = pair.first { it.lensFacing == facing.getValue(side) }
                observe(side, info)
                val group = UseCaseGroup.Builder().addUseCase(monitor.analysis).build()
                ConcurrentCamera.SingleCameraConfig(info.cameraSelector, group, owner)
            }
            provider = ready
            ready.bindToLifecycle(configs)
        } else {
            val selector = if (lens == Lens.FRONT) CameraSelector.DEFAULT_FRONT_CAMERA
                else CameraSelector.DEFAULT_BACK_CAMERA
            val camera = ready.bindToLifecycle(owner, selector, feeds.getValue(lens).analysis)
            provider = ready
            observe(lens, camera.cameraInfo)
        }
    }

    val canRebind get() = blocked.isEmpty()

    // Synchronous on the same main-thread tick as safety checks. Never split a concurrent pair.
    fun rebind(owner: LifecycleService) {
        try {
            release()
            feeds = newFeeds()
            bind(owner, provider!!)
        } catch (error: RuntimeException) {
            android.util.Log.w("LatchpinCamera", "Rebind failed: ${error.javaClass.simpleName}")
            unavailable(lens, "Rebind failed", 0)
        }
    }

    fun last(side: Lens) = feeds.getValue(side).lastSignal
    fun missing(now: Long) = feeds.filterValues { it.stale(now) }.keys

    fun resetComparison(side: Lens) = feeds.getValue(side).resetComparison()

    fun close() {
        closed = true
        release()
    }

    private fun release() {
        observers.forEach { it() }
        observers.clear()
        feeds.values.forEach { it.close() }
        provider?.let {
            if (lens == Lens.BOTH) it.unbindAll() else it.unbind(feeds.getValue(lens).analysis)
        }
    }
}
