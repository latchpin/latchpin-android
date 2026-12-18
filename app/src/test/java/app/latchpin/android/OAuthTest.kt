package app.latchpin.android

import android.content.Context
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.mockito.Mockito.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.HttpsURLConnection

@RunWith(RobolectricTestRunner::class)
class OAuthTest {
    private val app = RuntimeEnvironment.getApplication() as Latchpin
    private val key = SecretKeySpec(ByteArray(32){1},"AES")
    private val prefs = app.getSharedPreferences("alerts",Context.MODE_PRIVATE)
    private val target = Route(true,destination="!room:test",receiver="@bob:test",device="IPHONE",fingerprint="A".repeat(43))
    private val replies = ArrayDeque<Pair<Int,String>>()
    private val urls = mutableListOf<String>()
    private val connections = mutableListOf<HttpsURLConnection>()
    private val bodies = mutableListOf<ByteArrayOutputStream>()
    private fun reply(body:String="{}",status:Int=200) { replies.add(status to body) }
    private fun open(url:String): HttpsURLConnection {
        urls.add(url)
        val con = mock(HttpsURLConnection::class.java)
        val (status,body) = replies.removeFirst()
        connections.add(con)
        val output = ByteArrayOutputStream()
        bodies.add(output)
        `when`(con.outputStream).thenReturn(output)
        `when`(con.responseCode).thenReturn(status)
        `when`(con.inputStream).thenReturn(body.byteInputStream())
        `when`(con.errorStream).thenReturn(body.byteInputStream())
        return con
    }
    private val hub by lazy { AlertHub(app,{key},::open) }
    private val accounts get() = hub.accounts
    private val registration = """{"client_id":"new-client"}"""
    private val code = """{"device_code":"private-code","user_code":"ABCD-EFGH","expires_in":300,"verification_uri":"https://account.matrix.org/link","interval":5}"""
    private val token = """{"token_type":"Bearer","access_token":"access1","refresh_token":"refresh1","expires_in":3600}"""
    private fun start(): MatrixLogin {
        reply(registration,201)
        reply(code)
        return accounts.begin()
    }
    private fun accept(login:MatrixLogin, initial:String=token): Route {
        reply(initial)
        reply("""{"user_id":"@sender:matrix.org","device_id":"${login.id}"}""")
        return accounts.poll(login,target)!!
    }
    @Test fun registrationIsNativeAndDoesNotReuseDeviceOrToken() {
        val first = start()
        assertEquals("ABCD-EFGH",first.code)
        assertEquals("https://account.matrix.org/link",first.url)
        assertEquals("https://account.matrix.org/oauth2/registration",urls[0])
        assertEquals("https://account.matrix.org/oauth2/device",urls[1])
        val json = JSONObject(bodies[0].toString())
        assertEquals("https://github.com/latchpin/latchpin-android",json.getString("client_uri"))
        assertEquals("native",json.getString("application_type"))
        assertEquals("none",json.getString("token_endpoint_auth_method"))
        assertFalse(json.has("client_secret"))
        assertTrue(bodies[1].toString().contains("urn%3Amatrix%3Aclient%3Adevice%3A"+first.id))
        assertNotEquals(first.id,start().id)
        connections.forEach { verify(it).instanceFollowRedirects=false; verify(it).disconnect() }
        assertTrue(prefs.all.isEmpty())
    }
    @Test fun approvalAndAutomaticRenewalKeepRouteAndPin() {
        val login = start()
        reply("""{"error":"authorization_pending"}""",400)
        assertNull(accounts.poll(login,target))
        reply("""{"error":"slow_down"}""",400)
        assertNull(accounts.poll(login,target))
        assertEquals(10,login.interval)
        val route = accept(login)
        assertEquals("",route.token)
        assertEquals("@sender:matrix.org",route.sender)
        assertEquals(login.id,route.oauth)
        assertEquals(target.fingerprint,route.fingerprint)
        assertTrue(prefs.all.isEmpty())
        assertNull(route.problem(Target.MATRIX))
        assertNotNull(route.copy(server="https://evil.invalid").problem(Target.MATRIX))
        assertNotNull(route.copy(token="manual").problem(Target.MATRIX))
        hub.save(mapOf(Target.MATRIX to route))
        assertFalse(prefs.all.toString().contains("refresh1"))
        assertFalse(prefs.all.toString().contains("access1"))
        val reopened = AlertHub(app,{key},::open)
        val saved = reopened.routes.value.getValue(Target.MATRIX)
        assertEquals(route.oauth,saved.oauth)
        reply("{}",401)
        reply(token.replace("1","2"))
        reply()
        reopened.accounts.wire(saved).call("GET","/test",byteArrayOf())
        assertTrue(bodies[bodies.size-2].toString().contains("refresh_token=refresh1"))
        verify(connections.last()).setRequestProperty("Authorization","Bearer access2")
        val restored = AlertHub(app,{key},::open)
        assertEquals(saved,restored.routes.value[Target.MATRIX])
        reply()
        restored.accounts.wire(saved).call("GET","/test",byteArrayOf())
        verify(connections.last()).setRequestProperty("Authorization","Bearer access2")
        restored.save(emptyMap())
        assertTrue(prefs.all.isEmpty())
    }
    @Test fun rejectsUnsafeRedirectsAndIdentitySubstitution() {
        reply(registration); reply(code.replace("account.matrix.org","account.matrix.org.evil.invalid"))
        assertThrows(MatrixIssue::class.java) { accounts.begin() }
        reply("{}",302)
        assertThrows(MatrixIssue::class.java) { accounts.begin() }
        val login = start()
        reply(token); reply("""{"user_id":"@sender:matrix.org","device_id":"another"}""")
        assertThrows(MatrixIssue::class.java) { accounts.poll(login,target) }
        reply("""{"error":"access_denied","error_description":"private-code"}""",400)
        val error = assertThrows(MatrixIssue::class.java) { accounts.poll(login,target) }
        assertFalse(error.message!!.contains("private-code"))
        assertTrue(prefs.all.isEmpty())
    }
    @Test fun refreshFailureNeverFallsBack() {
        val route = accept(start())
        hub.save(mapOf(Target.MATRIX to route))
        val wire = accounts.wire(route)
        reply("{}",401); reply("{}",503)
        assertThrows(IOException::class.java) { wire.call("GET","/test",byteArrayOf()) }
        reply("{}",401); reply("""{"error":"invalid_grant"}""",400)
        assertThrows(SessionExpired::class.java) { wire.call("GET","/test",byteArrayOf()) }
        val count = urls.size
        assertThrows(SessionExpired::class.java) { wire.call("GET","/test",byteArrayOf()) }
        assertEquals(count,urls.size)
        assertFalse(urls.any { it.contains("m.room.message") })
    }

    @Test fun automaticPollingRespectsServerAndStopsAfterCancel() {
        val jobs = ArrayDeque<Runnable>()
        val delays = mutableListOf<Int>()
        fun flow() = MatrixSignIn(accounts,target) { seconds,task -> delays.add(seconds); jobs.add(task) }
        reply(registration); reply(code)
        val login = flow()
        jobs.removeFirst().run()
        assertEquals("ABCD-EFGH",login.state.value.message)
        reply("""{"error":"slow_down"}""",400)
        jobs.removeFirst().run()
        assertEquals(listOf(0,5,10),delays)
        val device = bodies[1].toString().substringAfterLast("%3A")
        reply(token); reply("""{"device_id":"$device","user_id":"@sender:matrix.org"}""")
        jobs.removeFirst().run()
        assertEquals(device,login.state.value.account!!.oauth)
        val cancelled = flow()
        cancelled.cancel()
        jobs.removeFirst().run()
        assertTrue(jobs.isEmpty())
        reply("{}",503)
        val failed = flow()
        jobs.removeFirst().run()
        assertTrue(failed.state.value.message.contains("Connection failed"))
    }
    @Test fun invalidRepliesAndExpiry() {
        reply()
        assertThrows(MatrixIssue::class.java) { accounts.begin() }
        reply("{}",400)
        assertThrows(MatrixIssue::class.java) { accounts.begin() }
        val login = start()
        for (bad in listOf(token.replace("refresh1",""),token.replace("Bearer","Basic"),token.replace("access1","two words"))) {
            reply(bad)
            assertThrows(IllegalArgumentException::class.java) { accounts.poll(login,target) }
        }
        reply(token); reply("""{"user_id":"@sender:evil.invalid","device_id":"${login.id}"}""")
        assertThrows(MatrixIssue::class.java) { accounts.poll(login,target) }
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(6))
        assertThrows(MatrixIssue::class.java) { accounts.poll(login,target) }
        for (status in listOf(403,404)) {
            reply("{}",status)
            assertThrows(MatrixIssue::class.java) { accounts.wire(target.copy(server=MATRIX_ORG,token="abc")).call("GET","/test",byteArrayOf()) }
        }
    }

    @Test fun renewDraftBeforeExpiryAndRejectEmptyDenial() {
        val route = accept(start(),token.replace("3600","30"))
        assertThrows(IllegalArgumentException::class.java) { accounts.wire(route.copy(server="https://evil.invalid")) }
        val wire = accounts.wire(route)
        reply(token.replace("access1","next"))
        reply()
        wire.call("GET","/test",byteArrayOf())
        verify(connections.last()).setRequestProperty("Authorization","Bearer next")
        assertTrue(prefs.all.isEmpty())
        reply("{}",401); reply("",401)
        assertThrows(SessionExpired::class.java) { wire.call("GET","/test",byteArrayOf()) }
        assertThrows(SessionExpired::class.java) { hub.save(mapOf(Target.MATRIX to route)) }
    }

    @Test fun renewalMustNotOverwriteReplacedSessionOrIgnoreDiskErrors() {
        val route = accept(start(),token.replace("3600","20"))
        hub.save(mapOf(Target.MATRIX to route))
        val cached = prefs.getString(SESSION,null)!!
        val storage = mock(android.content.SharedPreferences::class.java)
        val edit = mock(android.content.SharedPreferences.Editor::class.java,RETURNS_SELF)
        `when`(storage.edit()).thenReturn(edit)
        `when`(storage.getString(SESSION,null)).thenReturn(cached)
        val wire = MatrixAccounts(storage,{key},::open).wire(route)
        for (status in listOf(200,400)) {
            reply(if (status==200) token else """{"error":"invalid_grant"}""",status)
            assertThrows(IllegalStateException::class.java) { wire.call("GET","/test",byteArrayOf()) }
        }
        val racing = MatrixAccounts(prefs,{key}) {
            prefs.edit().putString(SESSION,"different").apply()
            open(it)
        }
        reply(token)
        assertThrows(SessionExpired::class.java) { racing.wire(route).call("GET","/test",byteArrayOf()) }
        assertEquals("different",prefs.getString(SESSION,null))
    }

    @Test fun brokenStreamsAreClosed() {
        for (writing in listOf(true,false)) {
            val connection = mock(HttpsURLConnection::class.java)
            val out = object : java.io.OutputStream() {
                override fun write(b:Int) { if (writing) throw IOException() }
            }
            `when`(connection.outputStream).thenReturn(out)
            `when`(connection.responseCode).thenReturn(200)
            `when`(connection.inputStream).thenReturn(object : java.io.InputStream() {
                override fun read():Int = throw IOException()
            })
            assertThrows(IOException::class.java) { MatrixAccounts(prefs,{key}) { connection }.begin() }
            verify(connection).disconnect()
        }
    }
}
