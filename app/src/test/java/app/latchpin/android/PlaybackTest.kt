package app.latchpin.android

import android.content.Intent
import android.widget.Button
import android.view.ViewGroup
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*

@RunWith(RobolectricTestRunner::class)
class PlaybackTest {
    private val app = RuntimeEnvironment.getApplication() as Latchpin
    private fun play(expected: String) {
        val intent = Intent(app,ClipActivity::class.java).putExtra("entry", 1L)
        val controller = Robolectric.buildActivity(ClipActivity::class.java,intent).setup()
        val button = controller.get().findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as Button
        assertEquals(expected,button.text)
        button.performClick()
        controller.pause().stop().destroy()
    }

    @Test fun playsOnlyRequestedClipAndHandlesExpiredData() {
        play("Clip expired · Close")
        app.alerts.remember(1,ByteArray(960044))
        play("Stop playback and close")
        app.alerts.remember(1,ByteArray(1))
        play("Playback unavailable · Close")
    }

    @Test fun shortWriteFailsClosed() {
        val track = org.mockito.Mockito.mock(android.media.AudioTrack::class.java)
        org.mockito.Mockito.mockConstruction(android.media.AudioTrack.Builder::class.java,org.mockito.Mockito.withSettings()
            .defaultAnswer(org.mockito.Mockito.RETURNS_SELF)) { builder, _ ->
            org.mockito.Mockito.`when`(builder.build()).thenReturn(track)
        }.use {
            app.alerts.remember(1,ByteArray(960044))
            play("Playback unavailable · Close")
        }
    }
}
