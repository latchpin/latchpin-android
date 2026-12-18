package app.latchpin.android

import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.mockito.Mockito.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.matrix.rustcomponents.sdk.crypto.*
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class PairingTest {
    private val phone = Candidate("PHONE","My iPhone","A".repeat(43))
    private val draft = Route(true,server="https://test.invalid",token="dummy",receiver="@bob:test",destination="!room:test")
    private val pinned = draft.copy(device=phone.id,fingerprint=phone.signingKey)
    private val app = RuntimeEnvironment.getApplication() as Latchpin
    private val sdk = mock(OlmMachine::class.java)
    private val request = mock(VerificationRequest::class.java)
    private val sas = mock(Sas::class.java)
    private val exchange = EmojiExchange()
    private val emojis = listOf(0,1,2,3,4,5,63)
    private val events = mutableListOf<String>()
    private val body = """{"@bob:test":{"PHONE":{"transaction_id":"flow"}}}"""
    private fun out(type:String) = OutgoingVerificationRequest.ToDevice("id","m.key.verification.$type",body)
    private var onPoll = {}
    private var sync = JSONObject().put("next_batch","new")
    private val relay = MatrixWire { _,path,data ->
        when {
            path.endsWith("whoami") -> JSONObject().put("user_id","@sender:test").put("device_id","SENDER")
            path.endsWith("m.room.encryption") -> JSONObject().put("algorithm","m.megolm.v1.aes-sha2")
            path.endsWith("joined_members") -> JSONObject().put("joined",JSONObject().put("@sender:test",true).put(draft.receiver,true))
            path.endsWith("keys/query") -> {
                val keys = JSONObject().put("ed25519:PHONE",phone.signingKey)
                val device = JSONObject().put("keys",keys).put("unsigned",JSONObject().put("device_display_name","My iPhone\u202e"))
                val devices = JSONObject().put("PHONE",device).put("OLD",JSONObject().put("keys",JSONObject()))
                JSONObject().put("device_keys",JSONObject().put(draft.receiver,devices))
            }
            path.contains("/sync?") -> { onPoll(); sync }
            else -> {
                assertTrue(path.contains("/sendToDevice/m.key.verification."))
                assertFalse(String(data).contains("dummy"))
                events.add(path.substringAfter("verification.").substringBefore("/"))
                JSONObject()
            }
        }
    }
    @Before fun setup() {
        `when`(sdk.requestVerificationWithDevice(draft.receiver,"PHONE",listOf("m.sas.v1")))
            .thenReturn(RequestVerificationResult(request,out("request")))
        `when`(request.flowId()).thenReturn("flow")
        `when`(request.isReady()).thenReturn(true)
        `when`(request.startSasVerification()).thenReturn(StartSasResult(sas,out("start")))
        `when`(sas.otherDeviceId()).thenReturn("PHONE")
        `when`(sas.getEmojiIndices()).thenReturn(emojis)
        `when`(sas.confirm()).thenReturn(ConfirmVerificationResult(listOf(out("mac")),null))
    }
    @Test fun discoveryDoesNotGrantTrust() {
        assertEquals(listOf(phone),discoverDevices(draft,relay))
        assertTrue(events.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { discoverDevices(draft.copy(token=""),relay) }
        assertThrows(IllegalArgumentException::class.java) { pairDevice(app,::deviceKey,draft,relay,phone.copy(id=""),exchange) }
        assertThrows(IllegalStateException::class.java) { exchange.match() }
    }
    @Test fun pairPersistsOnlyTheKeyWhoseCodeWasCompared() {
        var lookups = 0
        val engine = mockConstruction(OlmMachine::class.java) { machine, _ ->
            `when`(machine.identityKeys()).thenReturn(mapOf("ed25519" to "identity"))
            val keys = mapOf("ed25519:PHONE" to phone.signingKey,"curve25519:PHONE" to "curve")
            val device = Device(draft.receiver,"PHONE",keys,emptyList(),null,false,false,false,0uL,false)
            `when`(machine.getDevice(draft.receiver,"PHONE",0u)).thenReturn(device)
            `when`(machine.requestVerificationWithDevice(draft.receiver,"PHONE",listOf("m.sas.v1")))
                .thenReturn(RequestVerificationResult(request,out("request")))
            val verification = mock(Verification::class.java)
            `when`(verification.asSas()).thenReturn(sas)
            `when`(machine.getVerification(draft.receiver,"flow")).thenReturn(verification)
        }
        `when`(sas.state()).thenReturn(SasState.Started,SasState.Accepted)
        `when`(sas.accept()).thenReturn(out("accept"))
        `when`(sas.isDone()).thenReturn(false,true)
        val wire = MatrixWire { method,path,bytes ->
            val response = relay.call(method,path,bytes)
            if (path.endsWith("keys/query")) {
                lookups++
                response.getJSONObject("device_keys").getJSONObject(draft.receiver)
                    .getJSONObject("PHONE").getJSONObject("keys").put("curve25519:PHONE","curve")
            }
            response
        }
        engine.use {
            val hub = AlertHub(app,{javax.crypto.spec.SecretKeySpec(ByteArray(32),"AES")}) { url ->
                val con = mock(javax.net.ssl.HttpsURLConnection::class.java)
                val bytes = java.io.ByteArrayOutputStream()
                `when`(con.outputStream).thenReturn(bytes)
                `when`(con.responseCode).thenReturn(200)
                `when`(con.inputStream).thenAnswer {
                    wire.call("GET",url.removePrefix(draft.server),bytes.toByteArray()).toString().byteInputStream()
                }
                con
            }
            // Keep the native constructor mock and the serial worker on the same JVM test thread.
            val worker = mock(java.util.concurrent.ScheduledExecutorService::class.java)
            doAnswer { call -> call.getArgument<Runnable>(0).run(); null }.`when`(worker).execute(any())
            org.robolectric.util.ReflectionHelpers.setField(hub,"workers",mapOf(Target.MATRIX to worker))
            val wizard = hub.pairing(draft)
            onPoll = { wizard.exchange.match() }
            wizard.select(wizard.step.value.options.single())
            assertEquals(pinned,wizard.step.value.verified)
            assertTrue(hub.routes.value.isEmpty())
            assertEquals(3,lookups)
            verify(it.constructed().single(),never()).setLocalTrust(draft.receiver,"PHONE",uniffi.matrix_sdk_crypto.LocalTrust.VERIFIED)
        }
    }

    @Test fun challengeCannotChangeAfterDisplay() {
        val verification = mock(Verification::class.java)
        `when`(verification.asSas()).thenReturn(sas)
        `when`(sdk.getVerification(draft.receiver,"flow")).thenReturn(verification)
        `when`(sas.state()).thenReturn(SasState.Started)
        assertThrows(IllegalStateException::class.java) { exchange.run(sdk,pinned,relay) }
        `when`(sas.state()).thenReturn(SasState.Created,SasState.Started)
        assertThrows(IllegalStateException::class.java) { EmojiExchange().run(sdk,pinned,relay) }
    }

    @Test fun lookupAndSelectionFailuresDoNotOfferAKey() {
        val immediate = java.util.concurrent.Executor { it.run() }
        val empty = PairingSession(immediate,{ emptyList() },{_,_->error("unreachable")})
        assertTrue(empty.step.value.failed)
        assertThrows(IllegalStateException::class.java) { empty.select(phone) }
        val unavailable = PairingSession(immediate,{listOf(phone)},{_,_->throw UnsatisfiedLinkError()})
        unavailable.select(phone)
        assertTrue(unavailable.step.value.failed)
        val hub = AlertHub(app,{error("locked")}) { path ->
            val connection = mock(javax.net.ssl.HttpsURLConnection::class.java)
            `when`(connection.responseCode).thenReturn(200)
            `when`(connection.outputStream).thenReturn(java.io.ByteArrayOutputStream())
            `when`(connection.inputStream).thenReturn(relay.call("GET",path,byteArrayOf()).toString().byteInputStream())
            connection
        }
        val live = hub.pairing(draft)
        repeat(100) { if (live.step.value.options.isEmpty()) Thread.sleep(10) }
        live.select(phone)
        repeat(100) { if (!live.step.value.failed) Thread.sleep(10) }
        assertTrue(live.step.value.failed)
        assertNull(live.step.value.verified)
    }

    @Test fun confirmsOnlyAfterComparisonAndPeerDone() {
        `when`(request.isReady()).thenReturn(false,true)
        `when`(sas.getEmojiIndices()).thenReturn(null,emojis)
        `when`(sas.isDone()).thenReturn(false,false,false,true)
        onPoll = { if (exchange.symbols.value.isNotEmpty()) exchange.match() }
        exchange.run(sdk,pinned,relay)
        assertEquals(listOf("request","start","mac"),events)
        verify(sas,times(1)).confirm()
    }
    @Test fun mismatchCancelsWithoutConfirmation() {
        `when`(request.cancel()).thenReturn(out("cancel"))
        onPoll = { exchange.cancelled = true }
        assertThrows(IllegalStateException::class.java) { exchange.run(sdk,pinned,relay) }
        assertEquals("cancel",events.last())
        assertTrue(exchange.cancelled)
        verify(sas,never()).confirm()
        assertThrows(IllegalStateException::class.java) { exchange.run(sdk,pinned,relay) }
    }
    @Test fun timeoutAndRemoteCancelFailClosed() {
        onPoll = { org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMinutes(3)) }
        assertThrows(IllegalStateException::class.java) { exchange.run(sdk,pinned,relay) }
        `when`(request.isCancelled()).thenReturn(true)
        assertThrows(IllegalStateException::class.java) { EmojiExchange().run(sdk,pinned,relay) }
    }
    @Test fun rejectsBadFlowDeviceCodeAndPrematureSuccess() {
        fun rejected() = assertThrows(IllegalStateException::class.java) { EmojiExchange().run(sdk,pinned,relay) }
        `when`(sas.otherDeviceId()).thenReturn("OTHER","PHONE")
        rejected()
        `when`(sas.getEmojiIndices()).thenReturn(listOf(0),emojis)
        rejected()
        `when`(sas.isDone()).thenReturn(true)
        rejected()
        `when`(sas.isDone()).thenReturn(false)
        `when`(sas.confirm()).thenReturn(null)
        onPoll = { exchange.match() }
        assertThrows(IllegalStateException::class.java) { exchange.run(sdk,pinned,relay) }
        `when`(request.startSasVerification()).thenReturn(null)
        rejected()
        `when`(sdk.requestVerificationWithDevice(draft.receiver,"PHONE",listOf("m.sas.v1"))).thenReturn(null)
        rejected()
        assertThrows(IllegalArgumentException::class.java) { relay.control(pinned,"other",out("key")) }
        assertThrows(IllegalArgumentException::class.java) { relay.control(pinned,"flow",out("message")) }
    }
    @Test fun filtersOtherEventsAndRefusesDeviceSubstitution() {
        val event = JSONObject().put("sender",draft.receiver).put("type","m.key.verification.ready")
            .put("content",JSONObject().put("transaction_id","flow"))
        val list = JSONArray().put(JSONObject()).put(JSONObject().put("sender",draft.receiver))
            .put(JSONObject(event.toString()).put("content",JSONObject())).put(event)
        sync.put("to_device",JSONObject().put("events",list))
        `when`(sdk.outgoingRequests()).thenReturn(listOf(Request.ToDevice("skip","m.room.encrypted","{}"),
            Request.ToDevice("key","m.key.verification.key",body)))
        assertEquals("&since=new",sdk.pollSas(relay,pinned,"flow",""))
        assertEquals(listOf("key"),events)
        event.getJSONObject("content").put("from_device","OTHER")
        assertThrows(IllegalArgumentException::class.java) { sdk.pollSas(relay,pinned,"flow","") }
    }
}
