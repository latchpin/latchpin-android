package app.latchpin.android

import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.mockito.Mockito.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.json.JSONObject
import org.matrix.rustcomponents.sdk.crypto.*
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.HttpsURLConnection
import java.io.ByteArrayOutputStream
import android.content.Context
import android.content.SharedPreferences

@RunWith(RobolectricTestRunner::class)
class MatrixTest {
    private val app = RuntimeEnvironment.getApplication() as Latchpin
    private val secret = SecretKeySpec(ByteArray(32){1},"AES")
    private val pin = "A".repeat(43)
    private val route = Route(true,server="https://matrix.example.org",token="token",destination="!room:test",
        receiver="@bob:test",device="PHONE",fingerprint=pin)
    private val event = Entry("s",Kind.AUDIO)
    private val alice = "@alice:test"
    private val bob = route.receiver
    private var user = alice
    private var algorithm = "m.megolm.v1.aes-sha2"
    private var members = listOf(alice,bob)
    private var remote = pin
    private var own: String? = null
    private var mediaUri = "mxc://test/upload"
    private var ed = pin
    private var curve = "curve"
    private var present = true
    private var first = true
    private var shareType = "m.room.encrypted"
    private var olm = "m.olm.v1.curve25519-aes-sha2"
    private var megolm = algorithm
    private var sent = 0
    private var uploads = 0
    private val sample = "secret clip".toByteArray()
    private val relay = MatrixWire { method,path,data ->
        assertFalse(String(data).contains("secret clip"))
        assertFalse(String(data).contains("Microphone"))
        assertFalse(String(data).contains("Rear camera"))
        when {
            path.endsWith("whoami") -> JSONObject().put("user_id",user).put("device_id","SENDER")
            path.endsWith("m.room.encryption") -> JSONObject().put("algorithm",algorithm)
            path.endsWith("joined_members") -> JSONObject().put("joined",JSONObject(members.associateWith { true }))
            path.endsWith("keys/query") -> {
                val keys = JSONObject().put("ed25519:PHONE",remote).put("curve25519:PHONE","curve")
                val devices = JSONObject().put(bob,JSONObject().put("PHONE",JSONObject().put("keys",keys)))
                own?.let { devices.put(alice,JSONObject().put("SENDER",JSONObject().put("keys",JSONObject().put("ed25519:SENDER",it)))) }
                JSONObject().put("device_keys",devices)
            }
            path.endsWith("keys/claim") || path.endsWith("keys/upload") -> JSONObject()
            path.contains("sendToDevice/m.room.encrypted/") -> {
                val devices = JSONObject(String(data)).getJSONObject("messages").getJSONObject(bob)
                assertEquals(setOf("PHONE"),devices.keys().asSequence().toSet())
                JSONObject()
            }
            path.endsWith("/media/v3/upload") -> {
                uploads++
                assertEquals(sample.size,data.size)
                JSONObject().put("content_uri",mediaUri)
            }
            else -> {
                assertEquals("PUT",method)
                assertEquals("/_matrix/client/v3/rooms/%21room%3Atest/send/m.room.encrypted/ticket",path)
                assertEquals("encrypted",JSONObject(String(data)).getString("ciphertext"))
                sent++
                JSONObject().put("event_id","id")
            }
        }
    }

    private fun runMatrix(entry: Entry? = event, payload: ByteArray? = sample, r: Route = route): String =
        encryptedMatrix(app,{secret},r,relay,entry,"ticket",payload)

    @Test fun unnamedDeviceIsDiscoverable() {
        assertEquals(listOf(Candidate("PHONE","",pin)),discoverDevices(route,relay))
    }

    @Test fun actionableVerificationErrorsNeverExposeCredentials() {
        val authorized = route.copy(sender=alice,oauth="SENDER",token="")
        assertEquals(alice to "SENDER",checkRoom(authorized,relay))
        for (bad in listOf(authorized.copy(sender=bob),authorized.copy(oauth="OTHER"))) {
            val error = assertThrows(SessionExpired::class.java) { checkRoom(bad,relay) }
            assertTrue(matrixProblem(error).contains("Sign in again"))
        }
        assertEquals("Cancelled",matrixProblem(SasIssue("Cancelled")))
        fun failure() = assertThrows(IllegalArgumentException::class.java) { runMatrix() }.message!!
        user = bob
        assertTrue(failure().contains("separate sender"))
        user = alice
        algorithm = "none"
        assertTrue(failure().contains("encrypted room"))
        algorithm = megolm
        members = listOf(alice)
        assertTrue(failure().contains("both accounts"))
        members = listOf(alice,bob)
        engines().use {
            own = "private data"
            val error = failure()
            assertTrue(error.contains("already has encryption keys"))
            assertFalse(error.contains(own!!))
            own = null
            remote = "different"
            assertTrue(failure().contains("fingerprint"))
        }
        assertEquals(0,sent)
        assertEquals(0,uploads)
    }

    @Test fun invalidRoomOrDeviceNeverGetsAnAlert() {
        assertThrows(IllegalArgumentException::class.java) { runMatrix(r=route.copy(fingerprint="")) }
        user = bob
        assertThrows(IllegalArgumentException::class.java) { runMatrix() }
        user = alice
        algorithm = "none"
        assertThrows(IllegalArgumentException::class.java) { runMatrix() }
        algorithm = megolm
        members = members + "@eve:test"
        assertThrows(IllegalArgumentException::class.java) { runMatrix() }
        assertEquals(0,sent)
        assertEquals(0,uploads)
    }

    private fun engines() = mockConstruction(OlmMachine::class.java) { machine, _ ->
        `when`(machine.identityKeys()).thenReturn(mapOf("ed25519" to "identity"))
        val requests = if(first) listOf(Request.KeysQuery("q",listOf(bob)),Request.KeysUpload("u","{}"))
            else listOf(Request.KeysUpload("u","""{"device_keys":{}}"""))
        `when`(machine.outgoingRequests()).thenReturn(requests)
        val device = Device(bob,"PHONE", mapOf("ed25519:PHONE" to ed,"curve25519:PHONE" to curve),
            emptyList(),null,false,false,false,0uL,false)
        `when`(machine.getDevice(bob,"PHONE",0u)).thenReturn(if(present)device else null)
        if (first) `when`(machine.getMissingSessions(listOf(bob))).thenReturn(Request.KeysClaim("k",emptyMap()))
        val box = """{"$bob":{"PHONE":{"algorithm":"$olm","ciphertext":{"curve":{"body":"key"}}},"OTHER":{}}}"""
        val settings = EncryptionSettings(EventEncryptionAlgorithm.MEGOLM_V1_AES_SHA2,604800uL,100uL,HistoryVisibility.JOINED,true,false)
        `when`(machine.shareRoomKey(route.destination,listOf(bob),settings)).thenReturn(listOf(Request.ToDevice("s",shareType,box)))
        `when`(machine.encrypt(anyString(),anyString(),anyString())).thenReturn("""{"algorithm":"$megolm","ciphertext":"encrypted"}""")
    }

    @Test fun sendsOnlyWithPinnedKeysAndEncryptedContents() {
        engines().use {
            assertTrue(runMatrix(null).startsWith("Verified"))
            assertEquals(0,sent)
            assertEquals("Accepted",runMatrix())
            first = false
            own = "identity"
            assertEquals("Accepted",runMatrix(event.copy(kind=Kind.FRONT_CAMERA)))
            assertEquals("Accepted",runMatrix(event,null))
            assertEquals(3,sent)
            assertEquals(2,uploads)
        }
    }

    @Test fun keySubstitutionOrWrongCipherStopsSending() {
        engines().use {
            fun denied() = assertThrows(IllegalArgumentException::class.java) { runMatrix() }
            own = "other"; denied(); own = null
            remote = "other"; denied(); remote = pin
            present = false; denied(); present = true
            ed = "other"; denied(); ed = pin
            curve = "other"; denied(); curve = "curve"
            shareType = "plain"; denied(); shareType = "m.room.encrypted"
            olm = "plain"; denied(); olm = "m.olm.v1.curve25519-aes-sha2"
            assertEquals(0,uploads)
            mediaUri = "https://bad"; denied(); mediaUri = "mxc://test/media"
            megolm = "plain"; denied()
            assertEquals(0,sent)
        }
    }

    @Test fun oldConfigurationDisabledAndQueuedJobCancelled() {
        val old = route.copy(fingerprint="",revision="old")
        app.getSharedPreferences("alerts",0).edit().putString("MATRIX",old.encode(Target.MATRIX){secret}).commit()
        val hub = AlertHub(app,{secret}) { error("network") }
        assertTrue(hub.routes.value.isEmpty())
        assertTrue(hub.problem.value.contains("disabled"))
        val db = androidx.room.Room.inMemoryDatabaseBuilder(app,EventDatabase::class.java).allowMainThreadQueries().build()
        val dao = db.timeline()
        val job = dao.enqueue(event,mapOf(Target.MATRIX to "old")).single()
        hub.deliver(dao,job)
        assertEquals("Cancelled",dao.delivery(job.ticket).state)
        db.close()
    }

    @Test fun wireSendsAuthenticatedRequestsWithoutRedirectsOrFileNames() {
        val connection = mock(HttpsURLConnection::class.java)
        val output = ByteArrayOutputStream()
        `when`(connection.outputStream).thenReturn(output)
        `when`(connection.inputStream).thenReturn("{}".byteInputStream(),"{}".byteInputStream())
        `when`(connection.responseCode).thenReturn(200,200,302,429,503,100,200,200)
        val wire = matrixHttps(route) { assertTrue(it.startsWith(route.server+"/_matrix/")); connection }
        wire.call("POST","/_matrix/media/v3/upload",sample)
        verify(connection).setRequestProperty("Content-Type","application/octet-stream")
        verify(connection).setRequestProperty("Authorization","Bearer token")
        verify(connection).instanceFollowRedirects = false
        assertArrayEquals(sample,output.toByteArray())
        wire.call("PUT","/_matrix/client/v3/send","{}".toByteArray())
        verify(connection).setRequestProperty("Content-Type","application/json")
        assertThrows(IllegalArgumentException::class.java) { wire.call("GET","/_matrix/state",byteArrayOf()) }
        repeat(2) { assertThrows(java.io.IOException::class.java) { wire.call("GET","/_matrix/state",byteArrayOf()) } }
        assertThrows(IllegalArgumentException::class.java) { wire.call("GET","/_matrix/state",byteArrayOf()) }
        `when`(connection.inputStream).thenReturn(object: java.io.InputStream() {
            override fun read(): Int = throw java.io.IOException()
        })
        assertThrows(java.io.IOException::class.java) { wire.call("GET","/_matrix/state",byteArrayOf()) }
        `when`(connection.outputStream).thenReturn(object: java.io.OutputStream() {
            override fun write(b: Int) = throw java.io.IOException()
        })
        assertThrows(java.io.IOException::class.java) { wire.call("POST","/_matrix/keys",sample) }
        verify(connection,times(8)).disconnect()
    }

    @Test fun matrixWorkerRejectsInsecureRoomAndSurfacesStatus() {
        val connection = mock(HttpsURLConnection::class.java)
        `when`(connection.responseCode).thenReturn(200)
        `when`(connection.inputStream).thenAnswer { """{"user_id":"$alice","device_id":"SENDER","algorithm":"plain"}""".byteInputStream() }
        val hub = AlertHub(app,{secret}) { connection }
        hub.save(mapOf(Target.MATRIX to route))
        val db = androidx.room.Room.inMemoryDatabaseBuilder(app,EventDatabase::class.java).allowMainThreadQueries().build()
        val dao = db.timeline()
        val job = dao.enqueue(event,hub.plan(event.kind)).single()
        hub.deliver(dao,job,2)
        assertEquals("Failed",dao.delivery(job.ticket).state)
        verify(connection,never()).outputStream
        assertTrue(hub.matrixStatus.value.second.contains("blocked"))
        hub.verifyMatrix(route)

        repeat(100) {
            if (!hub.matrixStatus.value.second.contains("blocked")) Thread.sleep(10)
        }
        assertTrue(hub.matrixStatus.value.second.contains("blocked"))
        db.close()
    }

    @Test fun supportsModernRoomIdsAndNoRawCredentialsInStatus() {
        assertNull(route.copy(destination="!"+"a".repeat(43)).problem(Target.MATRIX))
        val hub = AlertHub(app,{secret}) { throw UnsatisfiedLinkError() }
        hub.verifyMatrix(route)
        repeat(100) { if (!hub.matrixStatus.value.second.contains("library")) Thread.sleep(10) }
        assertTrue(hub.matrixStatus.value.second.contains("library"))
        assertFalse(hub.matrixStatus.value.toString().contains("token"))
    }

    @Test fun storeWriteFailureDoesNotCreateUnrecoverableIdentity() {
        val context = mock(Context::class.java)
        val prefs = mock(SharedPreferences::class.java)
        val edit = mock(SharedPreferences.Editor::class.java)
        `when`(context.getSharedPreferences("matrix-stores",0)).thenReturn(prefs)
        `when`(prefs.edit()).thenReturn(edit)
        `when`(edit.putString(anyString(),anyString())).thenReturn(edit)
        assertThrows(IllegalStateException::class.java) {
            encryptedMatrix(context,{secret},route,relay,event,"ticket",null)
        }
        assertEquals(0,sent)
    }

    @Test fun successfulWorkerAndPreflight() {
        val hub = AlertHub(app,{secret}) { url ->
            val con = mock(HttpsURLConnection::class.java)
            val out = ByteArrayOutputStream()
            `when`(con.responseCode).thenReturn(200)
            `when`(con.outputStream).thenReturn(out)
            var method = "GET"
            doAnswer { method = it.getArgument(0); null }.`when`(con).requestMethod = anyString()
            `when`(con.inputStream).thenAnswer {
                relay.call(method,url.removePrefix(route.server),out.toByteArray()).toString().byteInputStream()
            }
            con
        }
        engines().use {
            assertTrue(hub.matrix(route,null,"",null).contains("Verified"))
            assertEquals("Accepted",hub.matrix(route,event.copy(kind=Kind.REAR_CAMERA),"ticket",sample))
            assertTrue(hub.matrixStatus.value.second.contains("encrypted"))
        }
    }
}
