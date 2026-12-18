package app.latchpin.android

import android.app.Activity
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.widget.Button

/** Opened only by the explicit Play clip notification action. No media files or exported URI. */
class ClipActivity : Activity() {
    private var player: AudioTrack? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        val clip = (application as Latchpin).alerts.attachment(intent.getLongExtra("entry", -1))
        val button = Button(this)
        button.setOnClickListener { finish() }
        setContentView(button)
        if (clip == null) {
            button.setText(R.string.clip_expired)
            return
        }
        try {
            val track = AudioTrack.Builder().setAudioFormat(AudioFormat.Builder()
                .setSampleRate(16000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(clip.size - 44).build()
            player = track
            check(track.write(clip, 44, clip.size - 44) == clip.size - 44)
            track.play()
            button.setText(R.string.clip_stop)
        } catch (_: RuntimeException) {
            button.setText(R.string.clip_error)
        }
    }

    override fun onPause() {
        player?.release()
        player = null
        finish()
        super.onPause()
    }
}
