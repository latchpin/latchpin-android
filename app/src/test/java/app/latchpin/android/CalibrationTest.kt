package app.latchpin.android

import org.junit.Assert.*
import org.junit.Test

class CalibrationTest {
    @Test fun invalidMarginUsesDefault() {
        assertEquals(5, validMargin(-1))
        assertEquals(5, validMargin(200))
        assertEquals(50, validMargin(50))
    }

    @Test fun cameraThresholdIncludesBothEndpointsAndRejectsInvalidPreferences() {
        assertEquals(1, validCameraPercent(1))
        assertEquals(100, validCameraPercent(100))
        assertEquals(15, validCameraPercent(101))
        assertEquals(15, validCameraPercent(-1))
    }

    @Test fun averageLinearAmplitudeBeforeApplyingMargin() {
        val audio = SoundBaseline(25)
        repeat(2) { audio.add(-40f); audio.add(-20f) }
        assertNotNull(audio.error)
        audio.add(-40f)
        audio.add(-20f)
        assertNull(audio.error)
        assertEquals(-23.255f, audio.threshold, .002f)
    }

    @Test fun busyCameraDoesNotRaiseFixedThresholdOrPreventArming() {
        val camera = CameraTrigger("Front camera", DEFAULT_CAMERA_PERCENT)
        repeat(4) { camera.add(95f) }
        assertNull(camera.error)
        assertEquals(15f, camera.threshold)
    }
}
