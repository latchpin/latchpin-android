package app.latchpin.android

import android.security.keystore.KeyGenParameterSpec
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.mockito.Mockito.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.ByteArrayOutputStream
import java.security.KeyStore
import java.util.Base64
import javax.crypto.KeyGenerator
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.HttpsURLConnection

@RunWith(RobolectricTestRunner::class)
class RemoteTest {
    private val app = RuntimeEnvironment.getApplication() as Latchpin
    private val secret = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    private val event = Entry("a", Kind.FRONT_CAMERA, 0)
    private val ntfy = Route(true, server = "https://push.example.org", destination = "desk", token = "tk")
    private val matrix = ntfy.copy(destination = "!room:server.org")
    private val connection = mock(HttpsURLConnection::class.java)
    private val body = ByteArrayOutputStream()
    private val job = Delivery(3, Target.NTFY, "a", Kind.FRONT_CAMERA)

    @Test fun rejectsUnsafeOrIncompleteDestinations() {
        assertNull(ntfy.copy(token = "").problem(Target.NTFY))
        assertNotNull(matrix.problem(Target.MATRIX))
        for (server in listOf("http://host", "https://user@host", "https://host?a", "https://host/#x",
            "https://host/path", "not a url", "https://")) {
            assertNotNull(ntfy.copy(server = server).problem(Target.NTFY))
        }
        assertNotNull(ntfy.copy(destination = "../admin").problem(Target.NTFY))
        assertNotNull(ntfy.copy(token = "bad\nheader").problem(Target.NTFY))
        assertNotNull(matrix.copy(token = "").problem(Target.MATRIX))
        assertNotNull(matrix.copy(destination = "#alias").problem(Target.MATRIX))
        assertNotNull(ntfy.copy(sources = emptySet()).problem(Target.NTFY))
    }

    @Test fun ntfyTimestampedBodyAndNoRedirect() {
        `when`(connection.outputStream).thenReturn(body)
        `when`(connection.responseCode).thenReturn(200)
        val result = publish(ntfy, job, event, null) { assertEquals("https://push.example.org/desk", it); connection }
        assertEquals("Accepted", result)
        verify(connection).requestMethod = "POST"
        verify(connection).instanceFollowRedirects = false
        verify(connection).setRequestProperty("Authorization", "Bearer tk")
        verify(connection).disconnect()
        assertEquals("1970-01-01T00:00:00Z · Front camera", body.toString())
    }

    @Test fun noPlaintextMatrixPathEvenForOldTickets() {
        for (payload in listOf(null, byteArrayOf(1,2,3))) {
            assertThrows(IllegalArgumentException::class.java) {
                publish(matrix, job.copy(target = Target.MATRIX), event, payload) {
                    fail("Matrix reached the plaintext HTTP transport")
                    connection
                }
            }
        }
        assertNotNull(matrix.problem(Target.MATRIX))
    }

    @Test fun transportFailuresAndUnauthenticatedNtfy() {
        `when`(connection.outputStream).thenReturn(body)
        `when`(connection.responseCode).thenReturn(503, 429, 302)
        for (expected in listOf("Retry","Retry","HTTP 302")) {
            assertEquals(expected, publish(ntfy.copy(token = ""), job, event, null) { connection })
        }
        verify(connection, never()).setRequestProperty(eq("Authorization"), anyString())
    }

    @Test fun encryptedSettingsRoundTripAndFailClosed() {
        val hub = AlertHub(app, { secret })
        val matrix = matrix.copy(receiver="@me:server.org", device="ABC", fingerprint="a".repeat(43))
        assertNull(matrix.problem(Target.MATRIX))
        assertNotNull(matrix.copy(device="").problem(Target.MATRIX))
        assertNotNull(matrix.copy(fingerprint="").problem(Target.MATRIX))
        hub.save(mapOf(Target.NTFY to ntfy, Target.MATRIX to matrix))
        val prefs = app.getSharedPreferences("alerts", 0)
        assertFalse(prefs.all.toString().contains("push.example.org"))
        val reopened = AlertHub(app, { secret })
        assertEquals(hub.routes.value, reopened.routes.value)
        assertEquals(2, reopened.plan(Kind.AUDIO).size)
        val broken = AlertHub(app, { error("locked") })
        assertTrue(broken.routes.value.isEmpty())
        assertTrue(broken.problem.value.isNotEmpty())
        assertThrows(IllegalStateException::class.java) { broken.save(mapOf(Target.MATRIX to matrix)) }
        assertTrue(broken.routes.value.isEmpty())
    }

    @Test fun namedNotificationsRetainDetailsAndNeverChangeTheDestination() {
        val hub = AlertHub(app,{secret}) { url ->
            assertEquals("https://push.example.org/desk",url)
            connection
        }
        hub.save(mapOf(Target.NTFY to ntfy))
        val previous = hub.routes.value
        hub.save(previous,"  Hallway  ")
        val restored = AlertHub(app,{secret})
        assertEquals("Hallway",restored.sensorName)
        assertEquals(previous,restored.routes.value)
        for (bad in listOf("Door\r\nAuthorization: unexpected","a".repeat(33))) {
            assertThrows(IllegalArgumentException::class.java) { hub.save(emptyMap(),bad) }
        }
        assertEquals("Hallway",hub.sensorName)
        assertEquals(previous,hub.routes.value)
        `when`(connection.outputStream).thenReturn(body)
        `when`(connection.responseCode).thenReturn(200)
        val db = androidx.room.Room.inMemoryDatabaseBuilder(app,EventDatabase::class.java).allowMainThreadQueries().build()
        val log = db.timeline()
        for (kind in Kind.entries) {
            val row = event.copy(kind=kind,delta=2f)
            body.reset()
            val planned = log.enqueue(row,mapOf(Target.NTFY to previous.getValue(Target.NTFY).revision)).single()
            hub.activeSession = row.session
            hub.deliver(log,planned)
            if (kind == Kind.UNKNOWN) {
                assertTrue(body.toString().isEmpty())
                assertEquals("Expired", log.delivery(planned.ticket).state)
                assertTrue(row.message().contains("newer version"))
            } else assertEquals("Hallway · " + row.message(),body.toString())
        }
        db.close()
        for (kind in listOf(Kind.FRONT_CAMERA,Kind.REAR_CAMERA,Kind.AUDIO)) {
            val row = event.copy(kind=kind)
            assertEquals("Accepted",publish(ntfy,job,row,byteArrayOf(3),"Hallway"){connection})
            verify(connection).setRequestProperty("X-Message","Hallway - " + row.message().replace(" · "," - "))
        }
        hub.save(previous,"   ")
        assertEquals("",AlertHub(app,{secret}).sensorName)
    }

    @Test fun ntfyAttachmentHeaderIsPrintableAscii() {
        val bytes = byteArrayOf(7)
        `when`(connection.outputStream).thenReturn(body)
        `when`(connection.responseCode).thenReturn(200)
        val row = event.copy(details="Δ 2 m/s²\r\nX-Test: café")
        assertEquals("Accepted", publish(ntfy, job, row, bytes) { connection })
        verify(connection).setRequestProperty("X-Message",
            "1970-01-01T00:00:00Z - Front camera - ? 2 m/s???X-Test: caf?")
        assertArrayEquals(bytes, body.toByteArray())
    }

    @Test fun ntfyCameraUpload() {
        val bytes = byteArrayOf(1,2,3)
        `when`(connection.outputStream).thenReturn(body)
        `when`(connection.responseCode).thenReturn(200)
        assertEquals("Accepted", publish(ntfy, job, event, bytes) { connection })
        assertArrayEquals(bytes, body.toByteArray())
        verify(connection).setRequestProperty("X-Filename", "latchpin.jpg")
        verify(connection).setRequestProperty("Content-Type", "image/jpeg")
        assertEquals("Accepted",publish(ntfy,job,event.copy(kind=Kind.AUDIO),bytes){connection})
        verify(connection).setRequestProperty("X-Filename","latchpin.wav")
        val beat = event.copy(kind=Kind.PULSE_AUDIO,details="Active: Microphone · Battery 85%")
        assertEquals("Accepted",publish(ntfy,job,beat,bytes,"Desk"){connection})
        verify(connection).setRequestProperty("X-Message","Desk - 1970-01-01T00:00:00Z - Heartbeat audio - Active: Microphone - Battery 85%")
        verify(connection,times(2)).setRequestProperty("Content-Type","audio/wav")
    }

    @Test fun temporaryRemoteErrorRetriesAndHeartbeatExpires() {
        val log = androidx.room.Room.inMemoryDatabaseBuilder(app,EventDatabase::class.java).allowMainThreadQueries().build()
        val hub = AlertHub(app, {secret}) { throw java.io.IOException("offline") }
        hub.save(mapOf(Target.NTFY to ntfy))
        val dao = log.timeline()
        val plan = hub.plan(event.kind)
        val job = dao.enqueue(event,plan).single()
        hub.deliver(dao,job)
        assertEquals("Retry",dao.delivery(job.ticket).state)
        hub.deliver(dao,job,2)
        assertEquals("Failed",dao.delivery(job.ticket).state)
        hub.activeSession = event.session
        val pulse = dao.enqueue(event.copy(kind=Kind.HEARTBEAT),plan).single()
        hub.deliver(dao,pulse)
        assertEquals("Expired",dao.delivery(pulse.ticket).state)
        log.close()
    }

    @Test fun keystoreCreatesThenReusesDeviceKey() {
        val store = mock(KeyStore::class.java)
        val generator = mock(KeyGenerator::class.java)
        `when`(generator.generateKey()).thenReturn(secret)
        `when`(store.getKey("Latchpin.alerts",null)).thenReturn(null,secret)
        mockStatic(KeyStore::class.java).use { ks ->
            ks.`when`<KeyStore> { KeyStore.getInstance("AndroidKeyStore") }.thenReturn(store)
            mockStatic(KeyGenerator::class.java).use { gen ->
                gen.`when`<KeyGenerator> { KeyGenerator.getInstance("AES","AndroidKeyStore") }.thenReturn(generator)
                assertSame(secret,deviceKey())
                assertSame(secret,deviceKey())
                assertThrows(java.security.UnrecoverableKeyException::class.java) { keystoreKey("missing",false) }
            }
        }
    }

    @Test fun connectionAndResponseExceptionsReleaseResources() {
        `when`(connection.outputStream).thenReturn(body)
        `when`(connection.responseCode).thenReturn(100,200)
        assertEquals("HTTP 100",publish(ntfy,job,event,null) { connection })
        `when`(connection.outputStream).thenReturn(object: java.io.OutputStream() {
            override fun write(b:Int) = throw java.io.IOException()
        })
        assertThrows(java.io.IOException::class.java) { publish(ntfy,job,event,null) {connection} }
        verify(connection,times(2)).disconnect()
    }

    @Test fun acceptedTransportAndSimulatedConnectionFactory() {
        val hub = AlertHub(app,{secret}) { connection }
        hub.save(mapOf(Target.NTFY to ntfy))
        assertFalse(hub.wantsMedia(Source.CAMERA))
        val db = androidx.room.Room.inMemoryDatabaseBuilder(app,EventDatabase::class.java).allowMainThreadQueries().build()
        val dao = db.timeline()
        val saved = dao.enqueue(event,hub.plan(event.kind)).single()
        `when`(connection.outputStream).thenReturn(body)
        `when`(connection.responseCode).thenReturn(200)
        hub.deliver(dao,saved)
        assertEquals("Accepted",dao.delivery(saved.ticket).state)
        db.close()
        // Creating a URLConnection is lazy. Never connect or write to a live server.
        val factory = org.robolectric.util.ReflectionHelpers.getField<(String)->HttpsURLConnection>(app.alerts,"open")
        assertEquals("example.invalid",factory("https://example.invalid").url.host)
    }

    @Test fun emergencyAlertHonorsCurrentRouteRevisionAndNeverDowngradesMatrix() {
        val hub = AlertHub(app,{secret}) { url ->
            check(url.startsWith("https://push.example.org/"))
            connection
        }
        val notice=Entry("a",Kind.STOP,0,details="local storage unavailable")
        val secure=matrix.copy(server="https://matrix.example.org",receiver="@me:server.org", device="ABC", fingerprint="a".repeat(43))
        hub.save(mapOf(Target.NTFY to ntfy,Target.MATRIX to secure))
        hub.sendFailure(Target.NTFY,ntfy,notice)
        verifyNoInteractions(connection)
        hub.sendFailure(Target.MATRIX,hub.routes.value.getValue(Target.MATRIX),notice)
        assertTrue(hub.matrixStatus.value.second.startsWith("Matrix blocked"))
        verifyNoInteractions(connection)
        `when`(connection.outputStream).thenReturn(body)
        `when`(connection.responseCode).thenReturn(200)
        val saved=hub.routes.value.getValue(Target.NTFY)
        hub.sendFailure(Target.NTFY,saved,notice)
        assertTrue(body.toString().contains("local storage unavailable"))
        `when`(connection.outputStream).thenThrow(java.io.IOException())
        hub.sendFailure(Target.NTFY,saved,notice)
        verify(connection,times(2)).disconnect()
    }


    @Test fun inFlightFailureDoesNotResurrectSupersededLoss() {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(app,EventDatabase::class.java).allowMainThreadQueries().build()
        val log = db.timeline()
        val signal = event.copy(kind = Kind.SIGNAL, details = "Front camera unavailable")
        val hub = AlertHub(app,{secret}) {
            log.enqueue(signal.copy(details="Front camera restored"),emptyMap())
            throw java.io.IOException("offline")
        }
        hub.save(mapOf(Target.NTFY to ntfy))
        hub.activeSession = event.session
        val queued = log.enqueue(signal, hub.plan(event.kind)).single()
        hub.deliver(log,queued)
        assertEquals("Expired",log.delivery(queued.ticket).state)
        assertTrue(log.pending().isEmpty())
        db.close()
    }
}
