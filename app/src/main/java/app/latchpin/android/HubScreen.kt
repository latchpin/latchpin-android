package app.latchpin.android

import androidx.core.net.toUri

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

@Composable
private fun Toggle(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
private fun Field(name: String, text: String, secret: Boolean = false, edit: (String) -> Unit) {
    OutlinedTextField(text, edit, Modifier.fillMaxWidth(), singleLine = true, label = { Text(name) },
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None)
}

@Composable
fun HubScreen(hub: AlertHub, close: () -> Unit) {
    BackHandler(onBack = close)
    DisposableEffect(hub) { onDispose { hub.accounts.discard() } }
    val onSaved by rememberUpdatedState(close)
    var sensorName by remember { mutableStateOf(hub.sensorName) }
    var draft by remember { mutableStateOf(hub.routes.value) }
    var message by remember { mutableStateOf(hub.problem.value) }
    Column(Modifier.safeDrawingPadding().padding(horizontal = 20.dp)) {
        TextButton(onClick = close) { Text("Back") }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Notification hub", style = MaterialTheme.typography.headlineMedium)
            Field("Sensor name", sensorName) { sensorName = it }
            val context = androidx.compose.ui.platform.LocalContext.current
            TextButton(onClick = {
                context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,context.packageName))
            }) {
                Glyph(R.drawable.ic_lp_notification)
                Text("Notification settings")
            }
            Detail("Optional. Shown on this phone and sent with every alert. Use a nickname like Hallway.")
            Detail("Each enabled destination gets start, stop and internet recovery messages, plus the events you choose. The ongoing monitoring notification stays separate.")
            Detail("Matrix requires end-to-end encryption. ntfy servers can read alerts and attachments. Recipients can retain copies.")
            for (target in Target.entries) {
                val route = draft[target] ?: Route()
                fun update(value: Route) { draft = draft + (target to value) }
                Panel {
                    Toggle(if (target == Target.LOCAL) "Android alerts" else target.label, route.enabled) {
                        update(route.copy(enabled = it))
                    }
                    if (route.enabled) {
                        if (target != Target.LOCAL) {
                            val matrix = target == Target.MATRIX
                            if (matrix) {
                                Detail("Matrix · encryption required. Use a dedicated sender and a two-person encrypted room. Never copy another client’s active token.")
                                var login by remember { mutableStateOf<MatrixSignIn?>(null) }
                                TextButton(onClick = { login = hub.signIn(route) }) { Text("Sign in with matrix.org") }
                                login?.let { flow ->
                                    SignInDialog(flow,{ login = null }) { account ->
                                        update(account)
                                        message = "Signed in · verify your recipient and save changes."
                                        login = null
                                    }
                                }
                            } else Detail("Use a private topic with access controls.")
                            if (route.oauth.isEmpty()) {
                                Field("HTTPS server", route.server) { update(route.copy(server = it.trim().trimEnd('/'), token = "")) }
                                Field(if (matrix) "Access token" else "Token (optional)", route.token, true) { update(route.copy(token = it.trim())) }
                            } else {
                                Detail("matrix.org · ${route.sender} · automatic renewal")
                                TextButton(onClick = { update(route.copy(oauth="",sender="",token="")) }) { Text("Use manual token") }
                            }
                            Field(if (matrix) "Room ID" else "Topic", route.destination) { update(route.copy(destination = it.trim())) }
                            if (matrix) {
                                Field("Recipient Matrix ID", route.receiver) { update(route.copy(receiver = it.trim())) }
                                var session by remember { mutableStateOf<PairingSession?>(null) }
                                TextButton(onClick = {
                                    val issue = route.problem(Target.MATRIX, discovering = true)
                                    message = issue.orEmpty()
                                    if (issue == null) session = hub.pairing(route)
                                }) { Text("Discover devices") }
                                session?.let { current ->
                                    PairingDialog(current,route.receiver, { current.exchange.cancelled = true; session = null }) { result ->
                                        update(result)
                                        message = "Emoji verified · save changes to use ${result.device}."
                                        session = null
                                    }
                                }
                                Detail("Device details fill in after verification. For manual entry, verify the signing key independently.")
                                Field("Recipient device ID", route.device) { update(route.copy(device = it.trim())) }
                                Field("Verified Ed25519 fingerprint", route.fingerprint) {
                                    update(route.copy(fingerprint = it.replace(" ", "").trimEnd('=')))
                                }
                                val status by hub.matrixStatus.collectAsState()
                                Detail(if (status.first == route.matrixBinding()) status.second else "Each delivery checks the pinned device.")
                                Detail("Checking keys contacts the server and may register sender keys. It sends no alerts. Save changes separately.")
                                TextButton(onClick = {
                                    val issue = route.problem(Target.MATRIX)
                                    message = issue.orEmpty()
                                    if (issue == null) hub.verifyMatrix(route)
                                }) { Text("Check device keys") }
                            }
                        }
                        for (source in Source.entries) {
                            Toggle(source.label, source in route.sources) {
                                update(route.copy(sources = if (it) route.sources + source else route.sources - source))
                            }
                        }
                        Toggle("Include photos and audio", route.media) { update(route.copy(media = it)) }
                        if (route.media) Detail("With consent only. Selected camera events include a still. Sound events use a 15 s rolling buffer and 15 s after the trigger. Incomplete clips fall back to text. The last 10 attachments stay in memory until replaced or the process ends.")
                        Toggle("Heartbeat", route.heartbeat) { update(route.copy(heartbeat = it)) }
                        if (route.heartbeat) {
                            Field("Minutes (1–1440)", route.minutes.toString()) {
                                update(route.copy(minutes = it.toIntOrNull() ?: 0))
                            }
                            Toggle("Heartbeat photos", route.beatPhotos) { update(route.copy(beatPhotos = it)) }
                            Toggle("Heartbeat audio", route.beatAudio) { update(route.copy(beatAudio = it)) }
                            Detail("With consent only. Sends a fresh photo from each active camera and/or the previous 30 seconds of microphone audio, even without a trigger. Requires the matching Camera or Sound filter and active input.")
                        }
                    }
                }
            }
            TextButton(onClick = {
                hub.retry()
                message = "Retry requested for saved destinations."
            }) { Text("Retry pending alerts") }
            Detail("Save to apply changes. Disabling a destination removes its settings. Requests already in flight may finish.")
        }
        if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodyMedium)
        fun saveSettings() {
            if (!validSensorName(sensorName.trim())) {
                message = "Sensor name · Use up to 32 printable ASCII characters."
                return
            }
            for ((target, route) in draft) {
                if (route.enabled) route.problem(target)?.let {
                    message = "${target.label} · $it"
                    return
                }
            }
            try {
                hub.save(draft,sensorName)
                onSaved()
            } catch (_: Exception) {
                message = "Could not save securely. Check device storage and try again."
            }
        }
        Button(onClick = ::saveSettings, modifier = Modifier.fillMaxWidth(), shape = corners) { Text("Save changes") }
    }
}

// Matrix SAS table, in protocol order. https://spec.matrix.org/latest/client-server-api/#sas-method-emoji
private val symbols = listOf(
    "🐶 Dog", "🐱 Cat", "🦁 Lion", "🐎 Horse",
    "🦄 Unicorn", "🐷 Pig", "🐘 Elephant", "🐰 Rabbit",
    "🐼 Panda", "🐓 Rooster", "🐧 Penguin", "🐢 Turtle",
    "🐟 Fish", "🐙 Octopus", "🦋 Butterfly", "🌷 Flower",
    "🌳 Tree", "🌵 Cactus", "🍄 Mushroom", "🌏 Globe",
    "🌙 Moon", "☁️ Cloud", "🔥 Fire", "🍌 Banana",
    "🍎 Apple", "🍓 Strawberry", "🌽 Corn", "🍕 Pizza",
    "🎂 Cake", "❤️ Heart", "😀 Smiley", "🤖 Robot",
    "🎩 Hat", "👓 Glasses", "🔧 Spanner", "🎅 Santa",
    "👍 Thumbs Up", "☂️ Umbrella", "⌛ Hourglass", "⏰ Clock",
    "🎁 Gift", "💡 Light Bulb", "📕 Book", "✏️ Pencil",
    "📎 Paperclip", "✂️ Scissors", "🔒 Lock", "🔑 Key",
    "🔨 Hammer", "☎️ Telephone", "🏁 Flag", "🚂 Train",
    "🚲 Bicycle", "✈️ Aeroplane", "🚀 Rocket", "🏆 Trophy",
    "⚽ Ball", "🎸 Guitar", "🎺 Trumpet", "🔔 Bell",
    "⚓ Anchor", "🎧 Headphones", "📁 Folder", "📌 Pin",
)

@Composable
private fun PairingDialog(session: PairingSession, recipient: String, close: () -> Unit, apply: (Route) -> Unit) {
    val state by session.step.collectAsState()
    val code by session.exchange.symbols.collectAsState()
    var confirmed by remember { mutableStateOf(false) }
    DisposableEffect(session) { onDispose { session.exchange.cancelled = true } }
    androidx.compose.ui.window.Dialog(onDismissRequest = close) {
        Panel {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Verify $recipient",style = MaterialTheme.typography.titleMedium)
                val verified = state.verified
                when {
                    verified != null -> {
                        Detail(state.message)
                        Button(onClick = { apply(verified) }) { Text("Use verified device") }
                    }
                    state.failed -> Detail(state.message)
                    confirmed -> Detail("Waiting for the other device to confirm…")
                    code.isNotEmpty() -> {
                        Detail("Compare all seven emoji in order on both screens. Confirm only if every symbol matches.")
                        for ((index,value) in code.withIndex()) Text("${index + 1}   ${symbols[value]}")
                        Button(onClick = { session.exchange.match(); confirmed = true }) { Text("All seven match") }
                    }
                    else -> {
                        Detail(state.message)
                        for (device in state.options) {
                            TextButton(onClick = { session.select(device) }) {
                                Text("${device.name.ifBlank { "Device" }} · ${device.id}")
                            }
                        }
                    }
                }
                TextButton(onClick = close) { Text(if (code.isEmpty()) "Close" else "Cancel verification") }
            }
        }
    }
}

@Composable
private fun SignInDialog(flow: MatrixSignIn, close: () -> Unit, apply: (Route) -> Unit) {
    val step by flow.state.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    var missingBrowser by remember { mutableStateOf(false) }
    DisposableEffect(flow) { onDispose { flow.cancel() } }
    androidx.compose.ui.window.Dialog(onDismissRequest = close) {
        Panel {
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text("Sign in with matrix.org",style=MaterialTheme.typography.titleMedium)
                Text(step.message,style=mono)
                if (step.url.isNotEmpty()) {
                    Detail("Only enter this code at ${step.url}. Authorize Latchpin with the dedicated sender account, then return here. Matrix grants full account access. Never share the code.")
                    Button(onClick = {
                        try {
                            context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,step.url.toUri()))
                        } catch (_: android.content.ActivityNotFoundException) {
                            missingBrowser = true
                        }
                    }) { Text("Open matrix.org") }
                    if (missingBrowser) Detail("No browser available. Open the address on another trusted device.")
                }
                step.account?.let { account ->
                    Button(onClick = { apply(account) }) { Text("Use this account") }
                }
                TextButton(onClick = close) { Text("Cancel sign-in") }
            }
        }
    }
}
