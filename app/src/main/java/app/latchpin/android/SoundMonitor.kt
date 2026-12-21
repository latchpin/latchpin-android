package app.latchpin.android

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.log10

/** Poll 16 kHz mono PCM without blocking. Buffer samples only for explicitly enabled sound attachments. */
class SoundMonitor(val window: AudioWindow? = null) {
    private val pcm = ShortArray(3200)
    private var recorder: AudioRecord? = null
    var lastSignal = -1L
        private set
    var dead = false
        private set

    @SuppressLint("MissingPermission") // Checked in the service before foreground promotion.
    fun start() {
        val source = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.MIC)
            .setAudioFormat(AudioFormat.Builder()
                .setSampleRate(16000)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
            .setBufferSizeInBytes(16000)
            .build()
        recorder = source
        source.startRecording()
    }

    fun read(now: Long): Float? {
        val count = recorder!!.read(pcm, 0, pcm.size, AudioRecord.READ_NON_BLOCKING)
        dead = count == AudioRecord.ERROR_DEAD_OBJECT
        check(count >= 0)
        var energy = 0.0
        for (i in 0 until count) energy += pcm[i].toDouble() * pcm[i]
        window?.add(pcm, count)
        pcm.fill(0)
        if (energy == 0.0) return null
        lastSignal = now
        return (10 * log10(energy / count / (32768.0 * 32768.0))).toFloat()
    }

    fun stale(now: Long) = lastSignal < 0 || now - lastSignal > 5000

    fun close() {
        window?.clear()
        recorder?.release()
        recorder = null
    }
}
