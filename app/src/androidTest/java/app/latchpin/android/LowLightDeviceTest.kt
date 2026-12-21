package app.latchpin.android

import android.app.KeyguardManager
import android.content.Intent
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import androidx.test.platform.app.InstrumentationRegistry
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class LowLightDeviceTest {
    @Test fun blackFramesStayFreshThenRecoverAndTimeOutOnlyWithoutFrames() {
        var closed = 0
        var dark = false
        val changes = mutableListOf<Float>()
        val monitor = CameraMonitor({ delta, _ -> changes.add(delta) }, { fail("Unavailable") }) { _, value -> dark=value }
        fun send(luma:Int) {
            val plane = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ImageProxy.PlaneProxy::class.java)) { _, method, _ ->
                when (method.name) {
                    "getRowStride" -> 32
                    "getPixelStride" -> 1
                    "getBuffer" -> ByteBuffer.wrap(ByteArray(768){luma.toByte()})
                    else -> error(method.name)
                }
            } as ImageProxy.PlaneProxy
            val image = Proxy.newProxyInstance(javaClass.classLoader,arrayOf(ImageProxy::class.java)) { _, method, _ ->
                when (method.name) {
                    "getWidth" -> 32
                    "getHeight" -> 24
                    "getPlanes" -> arrayOf(plane)
                    "close" -> { closed++; null }
                    else -> error(method.name)
                }
            } as ImageProxy
            monitor.analyze(image)
        }
        try {
            repeat(7) {
                send(0)
                assertTrue(dark)
                assertFalse(monitor.stale(SystemClock.elapsedRealtime()))
                SystemClock.sleep(1000)
            }
            send(100)
            assertFalse(dark)
            assertEquals(listOf(0f,0f,0f,0f,0f,0f,100f),changes)
            assertEquals(8,closed)
            assertTrue(monitor.stale(SystemClock.elapsedRealtime()+5001))
        } finally { monitor.close() }
    }

    @Test fun noLockRefusalSurvivesPromotionDeadline() {
        org.junit.Assume.assumeTrue("Requires noLock fixture from device_suite.py",
            InstrumentationRegistry.getArguments().getString("noLock") == "yes")
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val app=instrumentation.targetContext.applicationContext as Latchpin
        check(!app.getSystemService(KeyguardManager::class.java)!!.isDeviceSecure)
        check(app.canNotify())
        val screen=instrumentation.startActivitySync(Intent(app,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            instrumentation.runOnMainSync {
                screen.startService(Intent(screen,MonitorService::class.java).setAction(MonitorService.START))
            }
            SystemClock.sleep(15000)
            assertFalse(app.status.value.running)
            assertTrue(app.status.value.text.contains("screen lock"))
            assertNull(app.sessionId)
        } finally { instrumentation.runOnMainSync { screen.finish() } }
    }
}
