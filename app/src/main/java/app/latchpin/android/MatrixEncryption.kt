package app.latchpin.android

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.matrix.rustcomponents.sdk.crypto.*
import uniffi.matrix_sdk_crypto.LocalTrust
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

private const val MEGOLM = "m.megolm.v1.aes-sha2"
private const val OLM = "m.olm.v1.curve25519-aes-sha2"
internal const val API = "/_matrix/client/v3"
internal fun segment(value: String) = URLEncoder.encode(value, "UTF-8")
private fun bytes(size: Int) = ByteArray(size).also { SecureRandom().nextBytes(it) }
private fun digest(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data)
private fun b64(data: ByteArray) = Base64.getEncoder().withoutPadding().encodeToString(data)
private fun url64(data: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(data)

fun interface MatrixWire {
    fun call(method: String, path: String, data: ByteArray): JSONObject
}

internal fun MatrixWire.post(path: String, json: JSONObject) =
    call("POST", "$API/$path", json.toString().toByteArray())

// Matrix encrypted attachment v2. Only the encrypted event carries file metadata and the single-use key.
private fun MatrixWire.content(entry: Entry, media: ByteArray?, sensorName: String): String {
    val content = JSONObject().put("body", entry.message().withSensorName(sensorName)).put("msgtype", "m.text")
    if (media != null) {
        val key = bytes(32)
        val iv = bytes(8) + ByteArray(8)
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key,"AES"), IvParameterSpec(iv))
        val encrypted = cipher.doFinal(media)
        val uri = call("POST","/_matrix/media/v3/upload", encrypted).getString("content_uri")
        require(uri.startsWith("mxc://"))
        val jwk = JSONObject().put("kty","oct").put("alg","A256CTR").put("ext",true)
            .put("key_ops",JSONArray(listOf("encrypt","decrypt"))).put("k",url64(key))
        val file = JSONObject().put("v","v2").put("url",uri).put("iv",b64(iv)).put("key",jwk)
            .put("hashes",JSONObject().put("sha256",b64(digest(encrypted))))
        val audio = entry.kind == Kind.AUDIO
        content.put("msgtype",if (audio) "m.audio" else "m.image").put("file",file)
            .put("filename",if (audio) "latchpin.wav" else "latchpin.jpg")
            .put("info",JSONObject().put("size",media.size).put("mimetype",if (audio) "audio/wav" else "image/jpeg"))
    }
    return content.toString()
}

// Bind the status to connection details without retaining unsaved credentials in the hub.
fun Route.matrixBinding() = url64(digest(
    JSONArray(listOf(server,destination,token,oauth,receiver,device,fingerprint)).toString().toByteArray()
))

@android.annotation.SuppressLint("UseKtx") // The store must not open if its wrapped password failed to commit.
internal fun store(context: Context, key: () -> SecretKey, server: String, user: String, device: String): OlmMachine {
    val name = "matrix-" + url64(digest(JSONArray(listOf(server,user,device)).toString().toByteArray()))
    val prefs = context.getSharedPreferences("matrix-stores", 0)
    val wrapped = prefs.getString(name,null)
    val password = if (wrapped == null) {
        val fresh = b64(bytes(32))
        check(prefs.edit().putString(name,seal(name,fresh,key)).commit())
        fresh
    } else unseal(name,wrapped,key)
    return OlmMachine(user,device,context.noBackupFilesDir.resolve(name).absolutePath,password)
}

// Fetch a fresh device list for every attempt. Match the pinned signing key and the SDK-validated
// Curve25519 key before sharing a new room key. Never forward arbitrary SDK requests to the network.
internal fun OlmMachine.checkKeys(route: Route, wire: MatrixWire, user: String, sender: String): String {
    val peer = route.receiver
    val query = JSONObject().put("device_keys",JSONObject().put(peer,JSONArray()).put(user,JSONArray()))
    val response = wire.post("keys/query",query)
    val devices = response.getJSONObject("device_keys")
    val own = devices.optJSONObject(user)?.optJSONObject(sender)
    val identity = identityKeys().getValue("ed25519")
    if (own != null && own.getJSONObject("keys").getString("ed25519:$sender") != identity)
        throw MatrixIssue("That sender session already has encryption keys. Sign in with matrix.org to create a new device.")
    val remote = devices.getJSONObject(peer).getJSONObject(route.device).getJSONObject("keys")
    if (remote.getString("ed25519:${route.device}") != route.fingerprint)
        throw MatrixIssue("Recipient fingerprint changed. Rediscover the device and compare emoji again.")
    val curve = remote.getString("curve25519:${route.device}")
    updateTrackedUsers(listOf(peer))
    val outgoing = outgoingRequests()
    val queryId = outgoing.filterIsInstance<Request.KeysQuery>().firstOrNull()?.requestId ?: UUID.randomUUID().toString()
    markRequestAsSent(queryId, RequestType.KEYS_QUERY, response.toString())
    val pinned = requireNotNull(getDevice(peer,route.device,0u))
    require(pinned.keys.getValue("ed25519:${route.device}") == route.fingerprint)
    require(pinned.keys.getValue("curve25519:${route.device}") == curve)
    for (upload in outgoing.filterIsInstance<Request.KeysUpload>()) {
        val body = JSONObject(upload.body)
        if (body.isNull("device_keys")) body.remove("device_keys")
        markRequestAsSent(upload.requestId, RequestType.KEYS_UPLOAD, wire.post("keys/upload",body).toString())
    }
    return curve
}

private fun OlmMachine.share(route: Route, wire: MatrixWire, curve: String) {
    val users = listOf(route.receiver)
    val claim = getMissingSessions(users) as Request.KeysClaim?
    if (claim != null) {
        val response = wire.post("keys/claim",JSONObject().put("one_time_keys",JSONObject(claim.oneTimeKeys)))
        markRequestAsSent(claim.requestId, RequestType.KEYS_CLAIM, response.toString())
    }
    // Rotate per attempt so a previous recipient can never decrypt a later delivery.
    discardRoomKey(route.destination)
    val settings = EncryptionSettings(EventEncryptionAlgorithm.MEGOLM_V1_AES_SHA2,604800uL,100uL,
        HistoryVisibility.JOINED,true,false)
    val share = shareRoomKey(route.destination,users,settings).single() as Request.ToDevice
    require(share.eventType == "m.room.encrypted")
    val box = JSONObject(share.body).getJSONObject(route.receiver).getJSONObject(route.device)
    require(box.getString("algorithm") == OLM)
    box.getJSONObject("ciphertext").getJSONObject(curve).getString("body")
    val messages = JSONObject().put(route.receiver,JSONObject().put(route.device,box))
    val result = wire.call("PUT","$API/sendToDevice/m.room.encrypted/${segment(share.requestId)}",
        JSONObject().put("messages",messages).toString().toByteArray())
    markRequestAsSent(share.requestId, RequestType.TO_DEVICE, result.toString())
}

fun encryptedMatrix(context: Context, key: () -> SecretKey, route: Route, wire: MatrixWire,
                    entry: Entry?, ticket: String, media: ByteArray?, sensorName: String = ""): String {
    require(route.problem(Target.MATRIX) == null)
    val room = "$API/rooms/${segment(route.destination)}"
    val (user,sender) = checkRoom(route,wire)
    store(context,key,route.server,user,sender).use { machine ->
        val curve = machine.checkKeys(route,wire,user,sender)
        machine.setLocalTrust(route.receiver,route.device,LocalTrust.VERIFIED)
        if (entry == null) return "Verified · $sender · ${machine.identityKeys().getValue("ed25519")}"
        machine.share(route,wire,curve)
        val encrypted = JSONObject(machine.encrypt(route.destination,"m.room.message",wire.content(entry,media,sensorName)))
        require(encrypted.getString("algorithm") == MEGOLM)
        encrypted.getString("ciphertext")
        wire.call("PUT","$room/send/m.room.encrypted/${segment(ticket)}",encrypted.toString().toByteArray()).getString("event_id")
        return "Accepted"
    }
}

fun matrixHttps(route: Route, open: (String) -> javax.net.ssl.HttpsURLConnection) = MatrixWire { method, path, data ->
    val connection = open(route.server + path)
    try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 10000
        connection.readTimeout = 15000
        connection.requestMethod = method
        connection.setRequestProperty("Authorization","Bearer ${route.token}")
        if (method != "GET") {
            val type = if (path == "/_matrix/media/v3/upload") "application/octet-stream" else "application/json"
            connection.setRequestProperty("Content-Type",type)
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(data.size)
            connection.outputStream.use { it.write(data) }
        }
        val status = connection.responseCode
        if (status == 429 || status >= 500) throw java.io.IOException("Matrix temporarily unavailable")
        when (status) {
            401 -> throw SessionExpired()
            403 -> throw MatrixIssue("Access denied. Check sender membership and room permissions.")
            404 -> throw MatrixIssue("Room or endpoint unavailable. Check the room ID and encryption.")
            in 200..299 -> Unit
            else -> throw MatrixIssue("Matrix request rejected (HTTP $status).")
        }
        connection.inputStream.use { JSONObject(String(it.readNBytes(4 * 1024 * 1024))) }
    } finally {
        connection.disconnect()
    }
}
