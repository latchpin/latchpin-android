package app.latchpin.android

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.*
import androidx.compose.ui.viewinterop.AndroidView
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics

class MainActivity : ComponentActivity() {
    private val app get() = application as Latchpin
    private var exempt by mutableStateOf(false)

    override fun onResume() {
        super.onResume()
        app.live.visible = true
        exempt = getSystemService(PowerManager::class.java)!!.isIgnoringBatteryOptimizations(packageName)
    }

    override fun onPause() {
        app.live.visible = false
        app.live.frames.clear()
        super.onPause()
    }

    @Composable
    private fun BatteryGuidance() {
        var open by rememberSaveable { mutableStateOf(false) }
        TextButton(onClick = { open = true }) { Text("Battery guidance") }
        if (!open) return

        var unavailable by remember { mutableStateOf(false) }
        val close = { open = false }
        AlertDialog(
            onDismissRequest = close,
            title = { Text("Battery optimization") },
            text = {
                val status = stringResource(if (exempt) R.string.lp_exempt else R.string.lp_optimized)
                Text("$status Android may delay background work during sleep. " +
                    "An exemption can use more battery and won’t guarantee every event." +
                    if (unavailable) "\n\nOpen Android Settings and search for battery optimization." else "")
            },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    } catch (_: ActivityNotFoundException) {
                        unavailable = true
                    }
                }) { Text("Open settings") }
            },
            dismissButton = { TextButton(onClick = close) { Text("Close") } }
        )
    }
    private var cameraPercent by mutableIntStateOf(DEFAULT_CAMERA_PERCENT)
    private var margin by mutableIntStateOf(5)
    private var selected by mutableStateOf(Inputs())
    private val mediaPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        app.status.value = Status(if (it.isNotEmpty() && false !in it.values)
            "Permissions granted · Tap Start" else "Off · Selected permissions required")
    }
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) begin(Inputs()) else app.status.value = Status("Off · Notifications required")
    }

    private fun requestStart() {
        if (app.historyBlocksStart()) return
        if (!hasLock()) {
            app.status.value = Status("Off · Set an Android screen lock to protect Stop")
            return
        }
        val unavailable = when {
            selected.lens == Lens.BOTH && !packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_CONCURRENT) ->
                "Dual cameras unsupported. Choose one camera."
            selected.lens == Lens.FRONT && !packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT) ->
                "Front camera unavailable"
            selected.lens == Lens.REAR && !packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA) ->
                "Rear camera unavailable"
            selected.mic && !packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE) ->
                "Microphone unavailable"
            else -> null
        }
        if (unavailable != null) {
            app.status.value = Status("Off · $unavailable")
            return
        }
        val missing = selected.missing(this).toMutableList()
        val needsNotice = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needsNotice && selected.types == 0) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        if (needsNotice) missing.add(Manifest.permission.POST_NOTIFICATIONS)
        if (missing.isEmpty()) begin(selected) else mediaPermissions.launch(missing.toTypedArray())
    }

    private fun begin(inputs: Inputs) {
        if (app.historyBlocksStart()) return
        if (!canNotify()) {
            app.status.value = Status("Off · Enable visible monitoring notifications")
            return
        }
        try {
            // Started from a visible activity. The service promotes itself before
            // touching sensors, after rechecking permissions and the device lock.
            startService(Intent(this, MonitorService::class.java).setAction(MonitorService.START)
                .putExtra("lens", inputs.lens.name).putExtra("mic", inputs.mic).putExtra("margin", margin)
                .putExtra(CAMERA_PERCENT_KEY, cameraPercent))
            selected = Inputs()
        } catch (_: RuntimeException) {
            app.status.value = Status("Off · Android blocked startup. Try again from this screen.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        cameraPercent = validCameraPercent(getPreferences(MODE_PRIVATE).getInt(CAMERA_PERCENT_KEY, DEFAULT_CAMERA_PERCENT))
        margin = validMargin(getPreferences(MODE_PRIVATE).getInt("margin", 5))
        setContent {
            val status by app.status.collectAsStateWithLifecycle()
            val entries by app.entries.collectAsStateWithLifecycle(emptyList())
            LatchpinTheme {
                Surface(Modifier.fillMaxSize()) {
                    var privacy by rememberSaveable { mutableStateOf(false) }
                    var welcome by remember { mutableStateOf(!getPreferences(MODE_PRIVATE).getBoolean("welcome",false)) }
                    if (privacy) {
                        PrivacyPage { privacy = false }
                        return@Surface
                    }
                    if (welcome) {
                        Welcome({ privacy = true }) {
                            getPreferences(MODE_PRIVATE).edit { putBoolean("welcome",true) }
                            welcome = false
                        }
                        return@Surface
                    }
                    var inventory by rememberSaveable { mutableStateOf(false) }
                    var hub by remember { mutableStateOf(false) }
                    if (hub) {
                        HubScreen(app.alerts) { hub = false }
                        return@Surface
                    }
                    if (inventory) {
                        SensorInventory { inventory = false }
                        return@Surface
                    }
                    var expanded by rememberSaveable { mutableStateOf(false) }
                    var settings by remember { mutableStateOf(false) }
                    val format = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM) }
                    LazyColumn(Modifier.safeDrawingPadding(), contentPadding = PaddingValues(20.dp, 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Image(painterResource(R.drawable.ic_launcher_foreground), null,
                                        Modifier.size(32.dp).background(colorResource(R.color.ic_launcher_background), CircleShape))
                                    Spacer(Modifier.width(12.dp))
                                    Image(painterResource(R.drawable.lp_wordmark), stringResource(R.string.app_name),
                                        Modifier.height(20.dp).width(138.dp))
                                    Spacer(Modifier.weight(1f))
                                    if (!status.running) IconButton(onClick = { settings = !settings }) {
                                        Icon(painterResource(R.drawable.ic_more), "Settings")
                                    }
                                }
                                if (settings && !status.running) Panel {
                                    TextButton(onClick = { hub = true; settings = false }) { Text("Notification hub") }
                                    TextButton(onClick = { inventory = true; settings = false }) { Text("Sensor inventory") }
                                    BatteryGuidance()
                                    RetentionMenu(app,this@MainActivity)
                                    TextButton(onClick = { privacy = true; settings = false }) { Text("Privacy policy") }
                                }
                                StatusCard(status, entries.firstOrNull(), !app.failed) {
                                    settings = false
                                    if (status.running) startActivity(Intent(this@MainActivity,
                                        StopActivity::class.java).putExtra("session",app.sessionId))
                                    else requestStart()
                                }
                                val recoverable by app.recovery.collectAsStateWithLifecycle()
                                if (recoverable) RecoveryPanel(app,this@MainActivity)
                                Dashboard(app.live, status)
                                Sensors(status)
                                Panel {
                                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Glyph(R.drawable.ic_lp_event_log)
                                            Text(stringResource(R.string.lp_log), style = MaterialTheme.typography.titleMedium)
                                        }
                                        if (entries.size > 3) TextButton(onClick = { expanded = !expanded }) {
                                            Text(if (expanded) "Show latest" else "See all")
                                        }
                                    }
                                    if (entries.isEmpty()) Detail(stringResource(R.string.lp_empty))
                                    else if (!expanded) for (entry in entries.take(3)) EventRow(entry, format)
                                    else Detail("Latest 200 entries, grouped by session")
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Glyph(R.drawable.ic_lp_cleared)
                                    Text(stringResource(R.string.lp_release), style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        if (expanded) timeline(entries, format)
                    }
                }
            }
        }
    }

    @Composable
    private fun Sensors(status: Status) {
        val active = status.running
        val inputs = if (active) status.inputs else selected
        val missing = inputs.missing(this)
        Panel {
            SensorLine(R.drawable.ic_lp_device_motion, "Device motion", "Accelerometer",
                if (Kind.MOTION in status.unavailable) "Unavailable" else if (active) "On" else "Required")
            HorizontalDivider()
            SensorLine(R.drawable.ic_lp_power, "Power", "Log plug and unplug", if (active) "On" else "Required")
            HorizontalDivider()
            SensorLine(R.drawable.ic_lp_camera_motion, "Camera motion",
                if (Manifest.permission.CAMERA in missing) "Camera permission required" else "Optional",
                inputs.lens.label, active) {
                selected = selected.copy(lens = Lens.entries[(selected.lens.ordinal + 1) % Lens.entries.size])
            }
            HorizontalDivider()
            SensorLine(R.drawable.ic_lp_sound_level, "Sound level",
                if (Manifest.permission.RECORD_AUDIO in missing) "Microphone permission required" else "Optional",
                if (Kind.AUDIO in status.unavailable) "Mic unavailable" else if (inputs.mic) "Mic on" else "Mic off", active) { selected = selected.copy(mic = !selected.mic) }
            HorizontalDivider()
            if (active) {
                Text(status.calibration.ifEmpty { "Learning baseline · Keep the phone still" }, style = compact)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Glyph(R.drawable.ic_lp_alert_margin)
                    Text("Alert margin", style = MaterialTheme.typography.titleMedium)
                }
                Detail("Applies to device motion and sound only. Higher margins require a larger change.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (percent in margins) {
                        FilterChip(selected = margin == percent, onClick = {
                            margin = percent
                            getPreferences(MODE_PRIVATE).edit { putInt("margin", percent) }
                        }, label = { Text("$percent%") })
                    }
                }
                HorizontalDivider()
                Text("Camera threshold · $cameraPercent%", style = MaterialTheme.typography.titleMedium)
                Detail("Minimum share of points that must change in each camera view. Lower values are more sensitive.")
                Slider(
                    modifier = Modifier.fillMaxWidth().semantics {
                        contentDescription = "Camera threshold"
                        stateDescription = "$cameraPercent%"
                    },
                    value = cameraPercent.toFloat(),
                    valueRange = 1f..100f,
                    steps = 98,
                    colors = SliderDefaults.colors(
                        activeTickColor = androidx.compose.ui.graphics.Color.Transparent,
                        inactiveTickColor = androidx.compose.ui.graphics.Color.Transparent,
                        inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant
                    ),
                    onValueChange = { value ->
                        cameraPercent = value.roundToInt()
                        getPreferences(MODE_PRIVATE).edit { putInt(CAMERA_PERCENT_KEY, cameraPercent) }
                    }
                )
                if (selected.types != 0) {
                    Detail(stringResource(R.string.lp_permission))
                }
            }
        }
    }

    @Composable
    private fun SensorLine(icon: Int, name: String, detail: String, value: String, readOnly: Boolean = true, change: (() -> Unit)? = null) {
        FlowRow(Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Glyph(icon)
                Column {
                    Text(name)
                    Detail(detail)
                }
            }
            if (readOnly) Text(value, style = MaterialTheme.typography.titleSmall)
            else TextButton(onClick = change!!) { Text(value) }
        }
    }
}

@Composable
private fun StatusCard(status: Status, latest: Entry?, enabled: Boolean, action: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val active = status.running
    val monitoring = status.text == "Monitoring"
    val clock = android.text.format.DateFormat.getTimeFormat(LocalContext.current)
    Panel {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val label = when {
                monitoring -> R.string.lp_running
                active -> R.string.lp_arming
                else -> R.string.lp_idle
            }
            Surface(shape = CircleShape, color = if (monitoring) colors.primary else colors.surfaceContainer,
                contentColor = if (monitoring) colors.onPrimary else colors.onSurfaceVariant,
                border = BorderStroke(1.dp, if (monitoring) colors.primary else colors.outline)) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        painterResource(if (monitoring) R.drawable.ic_lp_state_on else R.drawable.ic_lp_state_off),
                        contentDescription = null, modifier = Modifier.size(16.dp)
                    )
                    Text(stringResource(label), style = MaterialTheme.typography.labelMedium)
                }
            }
            if (monitoring) {
                val color = colors.onSurfaceVariant.toArgb()
                AndroidView(factory = { context ->
                    android.widget.Chronometer(context).apply {
                        base = status.elapsedBase
                        setTextColor(color)
                        typeface = context.resources.getFont(R.font.jetbrains_mono_regular)
                        textSize = 14f
                        start()
                    }
                })
            }
        }
        val headline = when {
            monitoring -> stringResource(R.string.lp_since, clock.format(Date(status.startedAt)))
            active -> status.text
            else -> stringResource(R.string.lp_title)
        }
        Text(headline, style = MaterialTheme.typography.headlineMedium)
        if (!active && status.text != "Off") {
            Text(status.text, color = if (status.text.contains("unavailable", ignoreCase = true) || status.text.startsWith("No "))
                colors.error else colors.onSurfaceVariant)
        }
        when {
            monitoring -> Detail(stringResource(R.string.lp_running_body))
            active -> Detail("Keep the phone still. Inputs during countdown · ${status.inputs.label}")
            else -> {
                if (latest?.kind == Kind.STOP) Detail(stringResource(R.string.lp_stopped, DateFormat.getDateTimeInstance().format(Date(latest.time))))
                val hub = (LocalContext.current.applicationContext as Latchpin).alerts
                val routes by hub.routes.collectAsStateWithLifecycle()
                if (routes.isNotEmpty()) {
                    Detail("Alerts · " + routes.keys.joinToString { it.label })
                    if (routes.values.any { it.media || it.allows(Kind.PULSE_AUDIO) || it.allows(Kind.PULSE_FRONT) }) Detail("Attachments enabled. Selected cameras may share photos and the mic may share 30 s clips.")
                }
                Detail(stringResource(R.string.lp_idle_body))
                Detail("Monitoring requires a visible notification.")
            }
        }
        Button(onClick = action, enabled = enabled, shape = corners,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Glyph(if (active) R.drawable.ic_lp_stop else R.drawable.ic_lp_start)
            Spacer(Modifier.width(12.dp))
            Text(stringResource(if (active) R.string.lp_stop else R.string.lp_start))
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.timeline(entries: List<Entry>, format: DateFormat) {
    entries.groupBy { it.session }.forEach { (session, rows) ->
        item { Text("Session ${session.take(8)}", style = mono, color = MaterialTheme.colorScheme.primary) }
        items(rows, key = { it.id }) { row -> EventRow(row, format) }
    }
}

@Composable
private fun EventRow(row: Entry, format: DateFormat) {
    val triggered = row.kind in setOf(Kind.MOTION, Kind.CAMERA, Kind.FRONT_CAMERA, Kind.REAR_CAMERA, Kind.AUDIO)
    val accent = colorResource(R.color.lp_event)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(format.format(Date(row.time)), Modifier.weight(1f), style = compact,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.size(8.dp).background(if (triggered) accent else MaterialTheme.colorScheme.onSurfaceVariant, CircleShape))
        }
        val receipts by (LocalContext.current.applicationContext as Latchpin).receipts.collectAsStateWithLifecycle(emptyList())
        for (receipt in receipts.filter { it.entryId == row.id }) {
            Text("${receipt.target.label} · ${receipt.state}", style = compact)
        }
        if (triggered) Text("Threshold reached", style = MaterialTheme.typography.labelMedium, color = accent)
        Text(when (row.kind) {
            Kind.UNKNOWN -> "Event from a newer version"
            Kind.SIGNAL -> "Monitoring continues · ${row.details}"
            Kind.INTERNET_LOST -> "Internet lost"
            Kind.INTERNET_RESTORED -> "Internet restored"
            Kind.PULSE_FRONT -> "Heartbeat · Front camera"
            Kind.PULSE_REAR -> "Heartbeat · Rear camera"
            Kind.PULSE_AUDIO -> "Heartbeat · Microphone"
            Kind.ARMED -> "Monitoring started"
            Kind.HEARTBEAT -> "Monitoring heartbeat"
            Kind.START -> "Arming started"
            Kind.MOTION -> "Accelerometer · Δ %.2f m/s² · threshold %.2f".format(row.delta, row.threshold)
            Kind.POWER_CONNECTED, Kind.POWER_DISCONNECTED -> {
                val change = if (row.kind == Kind.POWER_CONNECTED) "Power connected" else "Power disconnected"
                val battery = row.batteryPercent?.let { "$it%" } ?: "Battery unavailable"
                "$change · $battery"
            }
            Kind.FRONT_CAMERA -> "Front camera motion · %.1f%% changed · threshold %.1f%%".format(row.delta, row.threshold)
            Kind.REAR_CAMERA -> "Rear camera motion · %.1f%% changed · threshold %.1f%%".format(row.delta, row.threshold)
            Kind.CAMERA -> "Camera motion · %.1f%% changed · threshold %.1f%%".format(row.delta, row.threshold)
            Kind.AUDIO -> "Sound · %.1f dBFS · threshold %.1f dBFS".format(row.delta, row.threshold)
            Kind.STOP -> "Stopped"
            Kind.INTERRUPTED -> "Monitoring ended unexpectedly · detected"
            Kind.UNAVAILABLE -> "Stopped · " + (row.details ?: "sensor or notification unavailable")
        }, style = MaterialTheme.typography.bodyMedium)
    }
}
