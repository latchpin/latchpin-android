package app.latchpin.android

import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import android.view.WindowManager

internal fun Activity.hasLock() = getSystemService(KeyguardManager::class.java)!!.isDeviceSecure

// Neither the app nor the notification receives a PIN. A cancelled or stale request grants nothing.
internal class Challenge(private val activity: Activity) {
    private var signal: CancellationSignal? = null

    fun cancel() {
        val active = signal
        signal = null
        active?.cancel()
    }

    fun request(title: String, complete: (Boolean) -> Unit) {
        cancel()
        val active = CancellationSignal()
        signal = active
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            private fun finish(ok: Boolean) {
                if (signal !== active) return
                signal = null
                complete(ok)
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = finish(false)
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = finish(true)
        }
        try {
            BiometricPrompt.Builder(activity).setTitle(title)
                .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
                .build().authenticate(active,activity.mainExecutor,callback)
        } catch (_: RuntimeException) {
            callback.onAuthenticationError(1,"Unavailable")
        }
    }
}

class StopActivity : Activity() {
    private val challenge = Challenge(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val app = application as Latchpin
        val id = intent.getStringExtra("session")
        if (id == null || id != app.sessionId) {
            finish()
            return
        }
        challenge.request("Stop Latchpin monitoring") { confirmed ->
            if (!confirmed) android.widget.Toast.makeText(this,
                "Stop not confirmed. Check your screen lock and try again.",android.widget.Toast.LENGTH_LONG).show()
            if (confirmed && id == app.sessionId) {
                startService(Intent(this,MonitorService::class.java).setAction(MonitorService.STOP)
                    .putExtra("session",id))
            }
            finish()
        }
    }

    override fun onDestroy() {
        challenge.cancel()
        super.onDestroy()
    }
}
