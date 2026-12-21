package app.latchpin.android

import android.content.Intent
import android.hardware.biometrics.BiometricPrompt
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.mockito.Mockito.*
import org.robolectric.*
import org.robolectric.Shadows.shadowOf

fun interceptPrompt(block: (() -> BiometricPrompt.AuthenticationCallback) -> Unit) {
    mockConstruction(BiometricPrompt::class.java).use { prompts ->
        block {
            val call = mockingDetails(prompts.constructed().last()).invocations.single { it.method.name == "authenticate" }
            call.arguments.last() as BiometricPrompt.AuthenticationCallback
        }
    }
}

@RunWith(RobolectricTestRunner::class)
class ProtectionTest {
    val app = RuntimeEnvironment.getApplication() as Latchpin
    private fun stop(id: String?) = Robolectric.buildActivity(StopActivity::class.java,
        Intent(app,StopActivity::class.java).putExtra("session",id)).create()

    @Test fun stopRequiresLiveSessionAndSystemSuccess() {
        app.sessionId = "current"
        assertTrue(stop(null).get().isFinishing)
        assertTrue(stop("wrong").get().isFinishing)
        val ok = mock(BiometricPrompt.AuthenticationResult::class.java)
        interceptPrompt { response ->
            val cancelled = stop("current")
            val callback = response()
            callback.onAuthenticationError(1,"cancel")
            callback.onAuthenticationSucceeded(ok)
            cancelled.destroy()
            assertNull(shadowOf(app).nextStartedService)
            val stale = stop("current")
            app.sessionId="new"
            response().onAuthenticationSucceeded(ok)
            stale.destroy()
            assertNull(shadowOf(app).nextStartedService)
            val gone = stop("new")
            val late = response()
            gone.destroy()
            late.onAuthenticationSucceeded(ok)
            assertNull(shadowOf(app).nextStartedService)
            val live = stop("new")
            response().onAuthenticationSucceeded(ok)
            val command = shadowOf(app).nextStartedService
            assertEquals(MonitorService.STOP,command.action)
            assertEquals("new",command.getStringExtra("session"))
            live.destroy()
        }
    }

    @Test fun promptFailureCannotStop() {
        app.sessionId="test"
        mockConstruction(BiometricPrompt::class.java) { prompt,_ ->
            doThrow(IllegalStateException()).`when`(prompt).authenticate(any(),any(),any())
        }.use {
            assertTrue(stop("test").get().isFinishing)
            assertNotNull(org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
            assertNull(shadowOf(app).nextStartedService)
        }
    }
}
