package app.latchpin.android

import android.Manifest.permission.*
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo.*

enum class Lens(val label: String) {
    OFF("Camera off"), REAR("Rear camera"), FRONT("Front camera"), BOTH("Front + rear");
    val event get() = if (this == FRONT) Kind.FRONT_CAMERA else Kind.REAR_CAMERA
    val feeds: List<Lens> get() = when (this) {
        OFF -> emptyList()
        BOTH -> listOf(FRONT, REAR)
        else -> listOf(this)
    }
}

data class Inputs(val lens: Lens = Lens.OFF, val mic: Boolean = false) {
    val camera get() = lens != Lens.OFF

    fun missing(context: Context): List<String> {
        val required = mutableListOf<String>()
        if (camera) required.add(CAMERA)
        if (mic) required.add(RECORD_AUDIO)
        return required.filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
    }

    val types get() = (if (camera) FOREGROUND_SERVICE_TYPE_CAMERA else 0) or
        (if (mic) FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)

    val label get() = buildString {
        if (camera) append("${lens.label} · ")
        if (mic) append("Microphone · ")
        append("Accelerometer and power")
    }
}
