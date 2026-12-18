package app.latchpin.android

import android.hardware.Sensor
import android.hardware.SensorManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.util.Locale

private val plannedSensors = mapOf(
    Sensor.TYPE_ACCELEROMETER to "Accelerometer",
    Sensor.TYPE_PRESSURE to "Barometer",
    Sensor.TYPE_LIGHT to "Ambient light",
    Sensor.TYPE_SIGNIFICANT_MOTION to "Significant motion"
)

private fun Sensor.rateLabel(): String = when (reportingMode) {
    Sensor.REPORTING_MODE_ON_CHANGE -> "On change"
    Sensor.REPORTING_MODE_ONE_SHOT -> "One-shot"
    Sensor.REPORTING_MODE_SPECIAL_TRIGGER -> "Special trigger"
    else -> if (minDelay > 0) "Up to %.1f Hz".format(Locale.ROOT, 1_000_000.0 / minDelay)
            else "Rate unavailable"
}

@Composable
fun SensorInventory(close: () -> Unit) {
    BackHandler(onBack = close)
    val context = LocalContext.current
    val sensors = remember(context) {
        context.getSystemService(SensorManager::class.java)!!
            .getSensorList(Sensor.TYPE_ALL).groupBy { it.type }
    }
    Column(Modifier.safeDrawingPadding().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = close) { Text("Back") }
        Text("Sensor inventory", style = MaterialTheme.typography.headlineMedium)
        Text("Android reports these capabilities. Actual rates may vary. This screen takes no readings.")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (type in plannedSensors.keys + sensors.keys) {
                val title = plannedSensors[type]
                val devices = sensors[type]
                item {
                    Panel {
                        if (title != null) Text(title, style = MaterialTheme.typography.titleMedium)
                        if (devices == null) Text("Not reported")
                        else for (device in devices) {
                            Text(device.name)
                            Text(device.rateLabel(), style = mono, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}
