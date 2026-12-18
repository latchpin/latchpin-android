package app.latchpin.android

import android.content.SharedPreferences
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import javax.crypto.SecretKey
import javax.net.ssl.HttpsURLConnection

const val MATRIX_ORG = "https://matrix-client.matrix.org"
private const val ISSUER = "https://account.matrix.org"
private const val DEVICE_GRANT = "urn:ietf:params:oauth:grant-type:device_code"
internal const val SESSION = "matrix-oauth"

class MatrixLogin(val id: String, val client: String, val secret: String,
                  val code: String, val url: String, val deadline: Long, var interval: Int)

private fun form(vararg fields: Pair<String,String>) =
    fields.joinToString("&") { it.first + "=" + segment(it.second) }

class MatrixAccounts(
    private val prefs: SharedPreferences,
    private val key: () -> SecretKey,
    private val open: (String) -> HttpsURLConnection
) {
    // A draft is usable for verification but only Save commits it with the matching route.
    private var draft: Pair<String,String>? = null

    private fun post(endpoint: String, text: String, renewing: Boolean = false): JSONObject {
        val connection = open("$ISSUER/oauth2/$endpoint")
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 10000
            connection.readTimeout = 15000
            connection.requestMethod = "POST"
            connection.doOutput = true
            val type = if (endpoint == "registration") "application/json" else "application/x-www-form-urlencoded"
            connection.setRequestProperty("Content-Type",type)
            val bytes = text.toByteArray()
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            val status = connection.responseCode
            if (status >= 500) throw IOException()
            val stream = when {
                status == 200 || status == 201 -> connection.inputStream
                status >= 400 -> {
                    if (renewing) return JSONObject().put("error","renewal_denied")
                    connection.errorStream
                }
                else -> throw MatrixIssue("Unexpected response from matrix.org. Check the network.")
            }
            val response = stream.use { JSONObject(String(it.readNBytes(65536))) }
            if (status >= 400 && !response.has("error")) throw MatrixIssue("matrix.org rejected the request.")
            return response
        } finally {
            connection.disconnect()
        }
    }

    fun begin(): MatrixLogin {
        val metadata = JSONObject().put("application_type","native").put("client_name","Latchpin")
            .put("client_uri","https://github.com/latchpin/latchpin-android")
            .put("token_endpoint_auth_method","none")
            .put("response_types",JSONArray()).put("redirect_uris",JSONArray())
            .put("grant_types",JSONArray(listOf(DEVICE_GRANT,"refresh_token")))
        val client = post("registration",metadata.toString()).optString("client_id")
        if (client.isBlank()) throw MatrixIssue("matrix.org declined Latchpin registration.")
        val id = UUID.randomUUID().toString().replace("-","")
        val result = post("device",form("client_id" to client,
            "scope" to "urn:matrix:client:api:* urn:matrix:client:device:$id"))
        val url = result.optString("verification_uri")
        if (!url.startsWith("$ISSUER/")) throw MatrixIssue("Missing or unsafe matrix.org sign-in address.")
        return MatrixLogin(id,client,result.getString("device_code"),result.getString("user_code"),url,
            SystemClock.elapsedRealtime()+result.getLong("expires_in")*1000,result.optInt("interval",5).coerceAtLeast(5))
    }

    private fun tokens(json: JSONObject, client: String, previous: String): JSONObject {
        val refresh = json.optString("refresh_token",previous)
        if (refresh.isBlank() || !json.optString("token_type").equals("Bearer",true))
            throw MatrixIssue("Missing renewable Matrix session. Sign in again.")
        val access = json.getString("access_token")
        require(access.matches(Regex("[!-~]+")))
        return JSONObject().put("access",access).put("refresh",refresh).put("client",client)
            .put("expires",System.currentTimeMillis()+json.getLong("expires_in")*1000)
    }

    fun poll(login: MatrixLogin, route: Route): Route? {
        if (SystemClock.elapsedRealtime() >= login.deadline) throw MatrixIssue("Code expired. Start sign-in again.")
        val result = post("token",form("grant_type" to DEVICE_GRANT,"client_id" to login.client,"device_code" to login.secret))
        when (result.optString("error")) {
            "authorization_pending" -> return null
            "slow_down" -> { login.interval += 5; return null }
            "" -> Unit
            else -> throw MatrixIssue("Sign-in denied or expired. Start again with the sender account.")
        }
        val session = tokens(result,login.client,"")
        val signed = route.copy(server=MATRIX_ORG,token="",oauth=login.id)
        val who = matrixHttps(signed.copy(token=session.getString("access")),open).call("GET","$API/account/whoami",byteArrayOf())
        val user = who.getString("user_id")
        if (who.optString("device_id") != login.id || !user.endsWith(":matrix.org"))
            throw MatrixIssue("Unexpected Matrix account or device. Sign in again.")
        val wrapped = seal(login.id,session.toString(),key)
        synchronized(this) { draft = login.id to wrapped }
        return signed.copy(sender=user)
    }

    @Synchronized fun discard() { draft = null }

    private fun session(id: String): String {
        val candidate = draft
        if (candidate?.first == id) return candidate.second
        return prefs.getString(SESSION,null) ?: throw SessionExpired()
    }

    @Synchronized
    @android.annotation.SuppressLint("UseKtx")
    fun commit(edit: SharedPreferences.Editor, route: Route?) {
        val id = route?.oauth.orEmpty()
        if (id.isNotEmpty()) edit.putString(SESSION,session(id))
        check(edit.commit())
        discard()
    }

    @android.annotation.SuppressLint("UseKtx")
    private fun access(id: String, force: Boolean): String {
        val cached = synchronized(this) { session(id) }
        val saved = JSONObject(unseal(id,cached,key))
        if (!force && saved.getLong("expires") > System.currentTimeMillis()+60000) return saved.getString("access")
        val client = saved.getString("client")
        val previous = saved.getString("refresh")
        val result = post("token",form("client_id" to client,"grant_type" to "refresh_token","refresh_token" to previous),renewing=true)
        synchronized(this) {
            if (session(id) != cached) throw SessionExpired()
            val pending = draft?.first == id
            if (result.has("error")) {
                if (pending) discard() else check(prefs.edit().remove(SESSION).commit())
                throw SessionExpired()
            }
            val renewed = tokens(result,client,previous)
            val encrypted = seal(id,renewed.toString(),key)
            if (pending) draft = id to encrypted else check(prefs.edit().putString(SESSION,encrypted).commit())
            return renewed.getString("access")
        }
    }

    // Matrix requests execute on the hub's single Matrix worker, including key checks and SAS polling.
    fun wire(route: Route): MatrixWire {
        if (route.oauth.isEmpty()) return matrixHttps(route,open)
        require(route.server == MATRIX_ORG)
        return MatrixWire { method,path,data ->
            fun request(token: String) = matrixHttps(route.copy(token=token),open).call(method,path,data)
            val token = access(route.oauth,false)
            try {
                request(token)
            } catch (_: SessionExpired) {
                request(access(route.oauth,true))
            }
        }
    }
}

data class LoginStep(val message: String, val url: String = "", val account: Route? = null)

// Only the short, user-facing code reaches Compose. No authorization redirect or exported activity.
class MatrixSignIn(
    private val accounts: MatrixAccounts,
    private val route: Route,
    private val schedule: (Int,Runnable) -> Unit
) {
    val state = kotlinx.coroutines.flow.MutableStateFlow(LoginStep("Starting sign-in…"))
    @Volatile private var cancelled = false
    private var login: MatrixLogin? = null

    init { schedule(0, Runnable(::advance)) }

    fun cancel() { cancelled = true }

    private fun advance() {
        if (cancelled) return
        try {
            val active = login
            if (active == null) {
                val started = accounts.begin()
                login = started
                state.value = LoginStep(started.code,started.url)
                schedule(started.interval,Runnable(::advance))
            } else {
                val signed = accounts.poll(active,route)
                if (signed == null) schedule(active.interval,Runnable(::advance))
                else state.value = LoginStep("Signed in as ${signed.sender}",account=signed)
            }
        } catch (error: Exception) {
            state.value = LoginStep("Sign-in failed · ${matrixProblem(error)}")
        }
    }
}
