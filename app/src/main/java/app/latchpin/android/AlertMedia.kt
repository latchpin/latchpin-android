package app.latchpin.android

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.ImageProxy
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CompletableFuture

private const val RATE = 16000
private const val HALF = RATE * 15
private const val SIZE = HALF * 2

/** One shared rolling buffer. Overlapping triggers retain only their sample deadlines. */
class AudioWindow {
    private val ring = ShortArray(SIZE)
    private var written = 0L
    private val pending = mutableMapOf<Long, CompletableFuture<ByteArray?>>()

    fun add(samples: ShortArray, count: Int) {
        var from = 0
        while (from < count) {
            val at = (written % SIZE).toInt()
            val until = (pending.keys.firstOrNull() ?: Long.MAX_VALUE) - written
            val n = minOf(count - from, SIZE - at, until.coerceAtMost(SIZE.toLong()).toInt())
            samples.copyInto(ring, at, from, from + n)
            written += n
            from += n
            pending.remove(written)?.complete(wav())
        }
    }

    fun trigger(): CompletableFuture<ByteArray?> {
        if (written < HALF) return CompletableFuture.completedFuture(null)
        return pending.getOrPut(written + HALF) { CompletableFuture() }
    }

    fun recent(): ByteArray? = if (written >= SIZE) wav() else null

    private fun wav(): ByteArray {
        val start = (written % SIZE).toInt()
        val file = ByteBuffer.allocate(44 + SIZE * 2).order(ByteOrder.LITTLE_ENDIAN)
        file.put("RIFF".toByteArray()).putInt(file.capacity() - 8).put("WAVEfmt ".toByteArray())
        file.putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
        file.put("data".toByteArray()).putInt(SIZE * 2)
        file.asShortBuffer().put(ring, start, SIZE - start).put(ring, 0, start)
        return file.array()
    }

    fun clear() {
        ring.fill(0)
        written = 0
        pending.values.forEach { it.complete(null) }
        pending.clear()
    }
}

fun snapshot(image: ImageProxy): ByteArray? = try {
    val matrix = Matrix().apply { postRotate(image.imageInfo.rotationDegrees.toFloat()) }
    val photo = Bitmap.createBitmap(image.toBitmap(), 0, 0, image.width, image.height, matrix, true)
    val bytes = ByteArrayOutputStream()
    check(photo.compress(Bitmap.CompressFormat.JPEG, 80, bytes))
    bytes.toByteArray()
} catch (_: RuntimeException) {
    null
}
