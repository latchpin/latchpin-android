package app.latchpin.android

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp


@Composable
private fun Page(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)) {
        androidx.compose.foundation.Image(painterResource(R.drawable.lp_wordmark),"Latchpin",Modifier.height(24.dp))
        content()
    }
}

@Composable
fun Welcome(policy: () -> Unit, next: () -> Unit) = Page {
    Text("Welcome to Latchpin",style=MaterialTheme.typography.headlineMedium)
    Text("See when this phone moves, gets unplugged or goes offline.")
    Panel {
        Text("You’re in control",style=MaterialTheme.typography.titleMedium)
        Text("Monitoring stays off until you tap Start monitoring. A notification shows you when it’s running.")
        Detail("When you tap Stop, Android asks you to verify your identity with a fingerprint, PIN, pattern or password.")
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Camera, microphone and alerts",style=MaterialTheme.typography.titleMedium)
        Detail("Recording is optional. Before deploying this sensor, review and comply with all applicable recording and surveillance laws, including any notice and consent requirements.")
        Detail("Choose where to send alerts in Notification hub.")
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Your privacy",style=MaterialTheme.typography.titleMedium)
        Detail("We never collect your data. Your encrypted log stays on this phone indefinitely unless you set a time limit in Settings.")
    }
    TextButton(onClick=policy) { Text("Read privacy policy") }
    Button(onClick=next,modifier=Modifier.fillMaxWidth(),shape=corners) { Text("Continue") }
}

@Composable
fun PrivacyPage(back: () -> Unit) {
    var licenses by remember { mutableStateOf(false) }
    if (licenses) {
        LicensePage { licenses = false }
        return
    }
    Page {
        BackHandler(onBack=back)
        TextButton(onClick=back) { Text("Back") }
        Text("Privacy policy",style=MaterialTheme.typography.headlineMedium)
        Text("We collect no data from the Latchpin app. We never will. No analytics, ads, automatic crash reporting or developer callbacks.")
        Text("Local monitoring uses Android’s network status without contacting a test server. Events and delivery records are encrypted on this phone. History stays until automatic expiry, if selected. Active sessions are kept until they end. Pending and failed alerts can keep their events indefinitely. Uninstalling, clearing storage or losing keys can make history unrecoverable.")
        Text("Matrix sign-in, verification and alerts contact the services you select. Messages can include your sensor name, times and device status. Matrix encrypts content end to end, but servers see metadata. Your ntfy server can read messages and attachments.")
        Text("Optional alerts can include photos and 30 seconds of audio. Heartbeats can share media without a trigger. Stop ends capture. Completed media may remain in memory, notifications and recipients’ copies.")
        TextButton(onClick={ licenses = true }) { Text("Open-source licenses") }
    }
}

@Composable
private fun LicensePage(back: () -> Unit) = Page {
    BackHandler(onBack=back)
    TextButton(onClick=back) { Text("Back") }
    Text("Open-source licenses",style=MaterialTheme.typography.headlineMedium)
    Detail("Latchpin · GPLv3. SQLCipher Community Edition and Android bindings · Zetetic. Matrix Rust SDK, AndroidX, Kotlin and JNA · Apache 2.0. Space Grotesk and JetBrains Mono · SIL OFL.")
    val assets = androidx.compose.ui.platform.LocalContext.current.assets
    val files = remember { assets.list("licenses")!!.sorted() }
    var selected by remember { mutableStateOf("SQLCipher.txt") }
    for (file in files) {
        TextButton(onClick={ selected=file }) { Text(file) }
    }
    val blocks = remember(selected) {
        java.io.InputStreamReader(assets.open("licenses/$selected"),Charsets.UTF_8).readLines().chunked(32)
    }
    key(selected) {
        androidx.compose.foundation.lazy.LazyColumn(Modifier.height(360.dp)) {
            items(blocks.size) { index ->
                Text(blocks[index].joinToString("\n"), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
fun RetentionMenu(app: Latchpin, activity: Activity) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick={ open = true }) { Text("Event retention") }
    val earlier by app.earlier.collectAsState()
    for (file in earlier) key(file) { EarlierHistory(app,activity,file) }
    if (!open) return
    val challenge = remember { Challenge(activity) }
    DisposableEffect(challenge) { onDispose { challenge.cancel() } }
    var days by remember { mutableIntStateOf(app.retention.getInt("days",0)) }
    var error by remember { mutableStateOf(false) }
    val close = { open = false }
    AlertDialog(onDismissRequest=close,
        title={ Text("Keep event history") },
        text={
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val pending by app.pendingAlerts.collectAsState(initial=0)
                val paused by app.clockPaused.collectAsState()
                if (paused) Detail("Expiry paused after a clock change. Check the date and save again to resume.")
                Detail("Pending alerts · $pending")
                Detail("Shortening retention permanently expires older events. Active sessions are kept until they end. Pending and failed alerts can keep events indefinitely. Use Retry pending alerts in Notification hub. Sent copies cannot be recalled.")
                for ((value,label) in listOf(0 to "Keep forever",1 to "24 hours",7 to "7 days",
                    30 to "30 days",90 to "90 days",365 to "1 year")) {
                    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).selectable(days==value,role=Role.RadioButton,
                        onClick={ days=value }),verticalAlignment=Alignment.CenterVertically) {
                        RadioButton(selected=days==value,onClick=null)
                        Text(label,Modifier.padding(start=12.dp))
                    }
                }
                if (error) Detail("Retention unchanged. Check storage and authenticate again.")
            }
        },
        confirmButton={ TextButton(onClick={
            val selected = days
            challenge.request("Change event retention") { approved ->
                if (approved) {
                    app.saveRetention(selected) { saved ->
                        if (saved) open=false else error=true
                    }
                } else error=true
            }
        }) { Text("Authenticate and save") } },
        dismissButton={ TextButton(onClick=close) { Text("Cancel") } })
}

@Composable
fun RecoveryPanel(app: Latchpin, activity: Activity) {
    var confirm by remember { mutableStateOf(false) }
    TextButton(onClick={ confirm=true }) { Text("Start new encrypted history") }
    if (!confirm) return
    val challenge = remember { Challenge(activity) }
    DisposableEffect(challenge) { onDispose { challenge.cancel() } }
    var error by remember { mutableStateOf(false) }
    val dismiss = { confirm=false }
    AlertDialog(
        onDismissRequest=dismiss,
        title={ Text("Start a separate history?") },
        text={ Column {
            Text("Existing files will be kept. Old events and pending alerts stay separate. If an earlier log becomes readable, you can select it in Settings. Without the original key it cannot be recovered. Monitoring stays off.")
            if (error) Detail("History unchanged. Authenticate with your screen lock or biometrics.")
        } },
        dismissButton={ TextButton(onClick=dismiss) { Text("Cancel") } },
        confirmButton={ TextButton(onClick={
            challenge.request("Start new encrypted history") { approved ->
                if (approved) app.startFresh() else error=true
            }
        }) { Text("Authenticate and start new history") } })
}

@Composable
private fun EarlierHistory(app: Latchpin,activity: Activity,file:String) {
    val challenge = remember { Challenge(activity) }
    DisposableEffect(challenge) { onDispose { challenge.cancel() } }
    val choose = remember {
        {
            challenge.request("Use earlier history after restarting Latchpin") { approved ->
                if (approved) app.requestReturn(file)
            }
        }
    }
    TextButton(onClick=choose) { Text("Use earlier history on restart · ${file.take(16)}") }
}
