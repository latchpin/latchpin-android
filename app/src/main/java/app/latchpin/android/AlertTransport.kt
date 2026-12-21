package app.latchpin.android

import java.time.Instant
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

fun Entry.message(): String {
    val detail = when (kind) {
        Kind.UNKNOWN -> "Event from a newer version"
        Kind.SIGNAL -> "Monitoring continues"
        Kind.INTERNET_LOST -> "Internet lost"
        Kind.INTERNET_RESTORED -> "Internet restored"
        Kind.PULSE_AUDIO -> "Heartbeat audio"
        Kind.PULSE_FRONT -> "Heartbeat photo · Front camera"
        Kind.PULSE_REAR -> "Heartbeat photo · Rear camera"
        Kind.HEARTBEAT -> "Monitoring is running"
        Kind.ARMED -> "Monitoring started"
        Kind.STOP -> "Monitoring stopped"
        Kind.UNAVAILABLE -> if (details == null) "Monitoring stopped · input or notification unavailable" else "Monitoring stopped"
        Kind.MOTION -> "Device motion · Δ %.2f m/s²".format(Locale.ROOT, delta)
        Kind.POWER_CONNECTED -> "Power connected"
        Kind.POWER_DISCONNECTED -> "Power disconnected"
        Kind.FRONT_CAMERA -> "Front camera"
        Kind.REAR_CAMERA -> "Rear camera"
        Kind.AUDIO -> "Microphone"
        else -> "Camera"
    }
    return "${Instant.ofEpochMilli(time)} · $detail" + (details?.let { " · $it" } ?: "")
}

fun Route.problem(target: Target, discovering: Boolean = false): String? = when {
    minutes !in 1..1440 -> "Choose 1 to 1440 minutes."
    sources.isEmpty() -> "Select at least one event type."
    target == Target.LOCAL -> null
    !server.matches(Regex("https://[A-Za-z0-9.-]+(:[0-9]{1,5})?")) -> "Use an HTTPS server origin without a path."
    !token.matches(Regex("[!-~]*")) -> "Remove spaces and control characters from the token."
    target == Target.NTFY -> if (destination.matches(Regex("[A-Za-z0-9_-]{1,64}"))) null else "Enter a valid topic."
    oauth.isNotEmpty() && (server != MATRIX_ORG || token.isNotEmpty()) -> "Invalid matrix.org session."
    oauth.isEmpty() && token.isBlank() -> "Sign in with matrix.org or supply a dedicated token."
    !destination.matches(Regex("!(?:[A-Za-z0-9_-]{43}|[^/\\s]+:[^/\\s]+)")) -> "Use a room ID such as !room:example.org."
    !receiver.matches(Regex("@[^/\\s:]+:[^/\\s]+")) -> "Enter the recipient Matrix ID."
    discovering -> null
    !device.matches(Regex("[A-Za-z0-9._=-]{1,255}")) -> "Enter the recipient device ID."
    !fingerprint.matches(Regex("[a-zA-Z0-9+/]{43}")) -> "Verify the 43-character device fingerprint."
    else -> null
}

private fun request(
    open: (String) -> HttpsURLConnection, route: Route, path: String, method: String,
    type: String, data: ByteArray, filename: String = "", description: String = ""
): String {
    val connection = open(route.server + path)
    try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 10000
        connection.readTimeout = 15000
        connection.requestMethod = method
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", type)
        if (route.token.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer ${route.token}")
        if (filename.isNotEmpty()) {
            connection.setRequestProperty("X-Filename", filename)
            connection.setRequestProperty("X-Message", description.replace(" · ", " - ").replace(Regex("[^ -~]"), "?"))
        }
        connection.setFixedLengthStreamingMode(data.size)
        connection.outputStream.use { it.write(data) }
        val code = connection.responseCode
        return when {
            code == 429 || code >= 500 -> "Retry"
            code !in 200..299 -> "HTTP $code"
            else -> "Accepted"
        }
    } finally {
        connection.disconnect()
    }
}

fun publish(route: Route, job: Delivery, entry: Entry, media: ByteArray?, sensorName: String = "", open: (String) -> HttpsURLConnection): String {
    val text = entry.message().withSensorName(sensorName)
    val audio = entry.kind.audio
    val type = if (audio) "audio/wav" else "image/jpeg"
    val name = if (audio) "latchpin.wav" else "latchpin.jpg"
    require(job.target == Target.NTFY)
    val path = "/${route.destination}"
    return if (media == null) request(open, route, path, "POST", "text/plain; charset=utf-8", text.toByteArray())
    else request(open, route, path, "PUT", type, media, name, text)
}
