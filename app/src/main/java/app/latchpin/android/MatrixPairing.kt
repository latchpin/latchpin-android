package app.latchpin.android

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import org.matrix.rustcomponents.sdk.crypto.*
import uniffi.matrix_sdk_crypto.DecryptionSettings
import uniffi.matrix_sdk_crypto.TrustRequirement
import javax.crypto.SecretKey

// Only these locally authored messages may be presented. Never echo server text or exceptions.
class MatrixIssue(val detail: String) : IllegalArgumentException(detail)
class SessionExpired : IllegalArgumentException()
class SasIssue(val detail: String) : IllegalStateException(detail)

fun matrixProblem(error: Exception): String = when (error) {
    is MatrixIssue -> error.detail
    is SasIssue -> error.detail
    is SessionExpired -> "Session rejected. Sign in again with the sender account."
    is java.io.IOException -> "Connection failed. Check Network permission and try again."
    else -> "Could not validate Matrix keys or open secure storage. No device trusted."
}

data class Candidate(val id: String, val name: String, val signingKey: String)

internal fun checkRoom(route: Route, wire: MatrixWire): Pair<String,String> {
    val room = "$API/rooms/${segment(route.destination)}"
    val who = wire.call("GET","$API/account/whoami",byteArrayOf())
    val user = who.getString("user_id")
    val sender = who.getString("device_id")
    if (route.oauth.isNotEmpty() && (sender != route.oauth || user != route.sender)) throw SessionExpired()
    if (user == route.receiver) throw MatrixIssue("Use a separate sender account from the recipient.")
    val state = wire.call("GET","$room/state/m.room.encryption",byteArrayOf())
    if (state.optString("algorithm") != "m.megolm.v1.aes-sha2") throw MatrixIssue("Use a Megolm encrypted room.")
    val joined = wire.call("GET","$room/joined_members",byteArrayOf()).getJSONObject("joined")
    if (joined.keys().asSequence().toSet() != setOf(user,route.receiver)) throw MatrixIssue("Join both accounts to the room and remove any other members.")
    return user to sender
}

// Directory results are untrusted hints. No pin is installed by discovery.
fun discoverDevices(route: Route, wire: MatrixWire): List<Candidate> {
    require(route.problem(Target.MATRIX, discovering = true) == null)
    checkRoom(route,wire)
    val query = JSONObject().put("device_keys",JSONObject().put(route.receiver,JSONArray()))
    val devices = wire.post("keys/query",query).getJSONObject("device_keys").getJSONObject(route.receiver)
    val options = mutableListOf<Candidate>()
    for (id in devices.keys()) {
        val record = devices.getJSONObject(id)
        val pin = record.getJSONObject("keys").optString("ed25519:$id")
        if (route.copy(device=id,fingerprint=pin).problem(Target.MATRIX) != null) continue
        val name = record.optJSONObject("unsigned")?.optString("device_display_name").orEmpty()
        options.add(Candidate(id,name.replace(Regex("[\\p{Cc}\\p{Cf}]"),"").take(60),pin))
    }
    return options
}

private const val PREFIX = "m.key.verification."
private val filter = segment("""{"room":{"rooms":[]},"presence":{"types":[]},"account_data":{"types":[]}}""")

// Only carry SAS control events for the exact selected device and transaction.
// Alert data never enters this channel.
internal fun MatrixWire.control(route: Route, flow: String, event: OutgoingVerificationRequest) {
    val request = event as OutgoingVerificationRequest.ToDevice
    require(request.eventType in setOf("request","start","accept","key","mac","done","cancel").map { PREFIX + it })
    val content = JSONObject(request.body).getJSONObject(route.receiver).getJSONObject(route.device)
    require(content.getString("transaction_id") == flow)
    val target = JSONObject().put(route.receiver,JSONObject().put(route.device,content))
    call("PUT","$API/sendToDevice/${request.eventType}/${segment(request.requestId)}",
        JSONObject().put("messages",target).toString().toByteArray())
}

internal fun OlmMachine.pollSas(wire: MatrixWire, route: Route, flow: String, since: String): String {
    val sync = wire.call("GET","$API/sync?set_presence=offline&timeout=2000&filter=$filter$since",byteArrayOf())
    val batch = sync.getString("next_batch")
    val incoming = sync.optJSONObject("to_device")?.optJSONArray("events") ?: JSONArray()
    val accepted = JSONArray()
    for (i in 0 until incoming.length()) {
        val event = incoming.getJSONObject(i)
        if (event.optString("sender") != route.receiver) continue
        if (!event.optString("type").startsWith(PREFIX)) continue
        val body = event.getJSONObject("content")
        if (body.optString("transaction_id") != flow) continue
        require(body.optString("from_device",route.device) == route.device)
        accepted.put(event)
    }
    receiveSyncChanges(JSONObject().put("events",accepted).toString(),DeviceLists(emptyList(),emptyList()),
        emptyMap(),null,batch,DecryptionSettings(TrustRequirement.UNTRUSTED))
    for (r in outgoingRequests().filterIsInstance<Request.ToDevice>()) {
        if (!r.eventType.startsWith(PREFIX)) continue
        wire.control(route,flow,OutgoingVerificationRequest.ToDevice(r.requestId,r.eventType,r.body))
        markRequestAsSent(r.requestId,RequestType.TO_DEVICE,"{}")
    }
    return "&since=" + segment(batch)
}

class EmojiExchange {
    val symbols = MutableStateFlow<List<Int>>(emptyList())
    @Volatile var cancelled = false
    @Volatile private var matched = false
    fun match() {
        check(symbols.value.size == 7)
        matched = true
    }

    internal fun run(machine: OlmMachine, route: Route, wire: MatrixWire) {
        check(!cancelled)
        val invite = checkNotNull(machine.requestVerificationWithDevice(route.receiver,route.device,listOf("m.sas.v1")))
        val request = invite.verification
        val flow = request.flowId()
        wire.control(route,flow,invite.request)
        val deadline = SystemClock.elapsedRealtime() + 120000
        var since = ""
        var sas: Sas? = null
        var confirmed = false
        while (true) {
            if (cancelled || SystemClock.elapsedRealtime() >= deadline) {
                request.cancel()?.let { wire.control(route,flow,it) }
                throw SasIssue(if (cancelled) "Verification cancelled." else "Verification timed out. Open Element X and accept within two minutes.")
            }
            if (request.isCancelled()) throw SasIssue("Matrix cancelled the exchange. Check the receiving device and try again.")
            // Element X can send ready and start together. Follow the SDK's selected flow
            // when both devices start, and never reuse a comparison from another challenge.
            val incoming = machine.getVerification(route.receiver,flow)?.asSas()
            if (incoming?.state() == SasState.Started) {
                check(symbols.value.isEmpty())
                sas = incoming
                wire.control(route,flow,checkNotNull(sas.accept()))
            }
            if (sas == null && request.isReady()) {
                val start = checkNotNull(request.startSasVerification())
                sas = start.sas
                wire.control(route,flow,start.request)
            }
            if (sas != null) {
                if (sas.otherDeviceId() != route.device) throw SasIssue("A different device responded. Select the intended device again.")
                if (symbols.value.isEmpty()) {
                    sas.getEmojiIndices()?.let {
                        check(it.size == 7)
                        symbols.value = it
                    }
                }
                if (matched && !confirmed) {
                    val result = checkNotNull(sas.confirm())
                    for (out in result.requests) wire.control(route,flow,out)
                    confirmed = true
                }
                if (sas.isDone()) {
                    check(confirmed)
                    return
                }
            }
            since = machine.pollSas(wire,route,flow,since)
        }
    }
}

fun pairDevice(context: Context, key: () -> SecretKey, draft: Route, wire: MatrixWire,
               option: Candidate, exchange: EmojiExchange): Route {
    val route = draft.copy(device=option.id,fingerprint=option.signingKey)
    require(route.problem(Target.MATRIX) == null)
    val (user,sender) = checkRoom(route,wire)
    store(context,key,route.server,user,sender).use { machine ->
        machine.checkKeys(route,wire,user,sender)
        exchange.run(machine,route,wire)
        machine.checkKeys(route,wire,user,sender)
    }
    return route
}

data class PairingStep(
    val message: String,
    val options: List<Candidate> = emptyList(),
    val verified: Route? = null,
    val failed: Boolean = false
)

class PairingSession(
    private val executor: java.util.concurrent.Executor,
    lookup: () -> List<Candidate>,
    private val pair: (Candidate, EmojiExchange) -> Route
) {
    val exchange = EmojiExchange()
    val step = MutableStateFlow(PairingStep("Looking up recipient devices…"))

    init {
        executor.execute {
            step.value = try {
                val devices = lookup()
                if (devices.isEmpty()) PairingStep("No eligible devices found.", failed=true)
                else PairingStep("Choose your device. Check its ID in Element X settings. Names alone can be misleading.",devices)
            } catch (error: Exception) {
                PairingStep("Discovery failed · ${matrixProblem(error)}",failed=true)
            }
        }
    }

    fun select(option: Candidate) {
        check(option in step.value.options)
        step.value = PairingStep("Open Element X on ${option.id} and accept the verification request within two minutes.")
        executor.execute {
            step.value = try {
                val verified = pair(option,exchange)
                PairingStep("Verified ${verified.device}. Save changes in the hub to apply this device.",verified=verified)
            } catch (_: LinkageError) {
                PairingStep("Verification blocked. Encryption library unavailable.",failed=true)
            } catch (error: Exception) {
                PairingStep("Verification failed · ${matrixProblem(error)}",failed=true)
            }
        }
    }
}
