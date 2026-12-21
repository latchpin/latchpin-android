package app.latchpin.android

import androidx.test.platform.app.InstrumentationRegistry
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import org.matrix.rustcomponents.sdk.crypto.*
import uniffi.matrix_sdk_crypto.DecryptionSettings
import uniffi.matrix_sdk_crypto.TrustRequirement
import java.util.UUID
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Two real Rust crypto stores with a local, network-free Matrix relay. */
class MatrixRoundTripTest {
    @Test fun encryptedDeviceAndMediaRoundTrip() = roundTrip(false)
    @Test fun elementStylePeerStartsSasAfterAccepting() = roundTrip(true)
    private fun roundTrip(peerStarts: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val alice = "@sender:test"
        val bob = "@receiver:test"
        val room = "!alerts:test"
        val id = UUID.randomUUID().toString()
        val trust = DecryptionSettings(TrustRequirement.UNTRUSTED)
        val directory = context.cacheDir.resolve(id)
        OlmMachine(bob, "PHONE", directory.absolutePath, id).use { receiver ->
            val upload = receiver.outgoingRequests().filterIsInstance<Request.KeysUpload>().single()
            val keys = JSONObject(upload.body)
            val devices = JSONObject().put(bob, JSONObject().put("PHONE",keys.getJSONObject("device_keys")))
            val counts = """{"one_time_key_counts":{"signed_curve25519":50}}"""
            receiver.markRequestAsSent(upload.requestId,RequestType.KEYS_UPLOAD,counts)
            val route = Route(true,server="https://test.invalid",token="test",destination=room,receiver=bob,
                device="PHONE",fingerprint=receiver.identityKeys().getValue("ed25519"))
            val kinds = listOf(Kind.MOTION,Kind.AUDIO,Kind.REAR_CAMERA,Kind.FRONT_CAMERA,Kind.ARMED,
                Kind.POWER_DISCONNECTED,Kind.POWER_CONNECTED,Kind.HEARTBEAT,Kind.STOP,
                Kind.PULSE_FRONT,Kind.PULSE_REAR,Kind.PULSE_AUDIO,Kind.INTERNET_RESTORED)
            fun outgoing(kind: Kind) = Entry("test",kind,0,delta=1f,details="Private sensor status")
            fun media(kind: Kind) = kind in setOf(Kind.AUDIO,Kind.REAR_CAMERA,Kind.FRONT_CAMERA,
                Kind.PULSE_FRONT,Kind.PULSE_REAR,Kind.PULSE_AUDIO)
            var sent = 0
            var loseFirstKeyRequest = true
            var exchanges = 0
            var binary = byteArrayOf()
            val sample = "synthetic-private-media".toByteArray()
            val replies = mutableListOf<JSONObject>()
            var comparisons = 0
            var flow = ""
            val exchange = EmojiExchange()
            fun reply(request: OutgoingVerificationRequest?) {
                if (request == null) return
                val r = request as OutgoingVerificationRequest.ToDevice
                replies.add(JSONObject().put("sender",bob).put("type",r.eventType)
                    .put("content",JSONObject(r.body).getJSONObject(alice).getJSONObject(id)))
            }
            val trace = mutableListOf<String>()
            var polls = 0
            val relay = MatrixWire { _,path,data ->
                assertFalse(String(data).contains("synthetic-private-media"))
                assertFalse(String(data).contains("1970-01-01"))
                assertFalse(String(data).contains("Private Hallway"))
                assertFalse(String(data).contains("Private sensor status"))
                when {
                    path.endsWith("whoami") -> JSONObject().put("user_id",alice).put("device_id",id)
                    path.endsWith("m.room.encryption") -> JSONObject().put("algorithm","m.megolm.v1.aes-sha2")
                    path.endsWith("joined_members") -> JSONObject().put("joined",JSONObject().put(alice,JSONObject()).put(bob,JSONObject()))
                    path.endsWith("keys/upload") -> {
                        val sender = JSONObject(String(data)).optJSONObject("device_keys")
                        if (sender != null) devices.put(alice, JSONObject().put(id,sender))
                        JSONObject(counts)
                    }
                    path.endsWith("keys/query") -> JSONObject().put("device_keys",devices)
                    path.endsWith("keys/claim") -> {
                        exchanges++
                        val otk = keys.getJSONObject("one_time_keys")
                        val name = otk.keys().next()
                        val key = JSONObject().put(name,otk.remove(name))
                        JSONObject().put("one_time_keys",JSONObject().put(bob,JSONObject().put("PHONE",key)))
                    }
                    path.contains("sendToDevice/m.key.verification.") -> {
                        val type = path.substringAfter("sendToDevice/").substringBefore("/")
                        trace.add("out $type")
                        val content = JSONObject(String(data)).getJSONObject("messages").getJSONObject(bob).getJSONObject("PHONE")
                        flow = content.getString("transaction_id")
                        if (type.endsWith(".request")) {
                            receiver.updateTrackedUsers(listOf(alice))
                            receiver.markRequestAsSent("fresh", RequestType.KEYS_QUERY,JSONObject().put("device_keys",devices).toString())
                        }
                        val event = JSONObject().put("sender",alice).put("type",type).put("content",content)
                        receiver.receiveSyncChanges(JSONObject().put("events",JSONArray().put(event)).toString(),
                            DeviceLists(emptyList(),emptyList()),emptyMap(),null,UUID.randomUUID().toString(),trust)
                        if (type.endsWith(".request")) {
                            val verification = receiver.getVerificationRequest(alice,flow)!!
                            reply(verification.accept(listOf("m.sas.v1")))
                            if (peerStarts) reply(verification.startSasVerification()!!.request)
                        }
                        if (type.endsWith(".start")) reply(receiver.getVerification(alice,flow)!!.asSas()!!.accept())
                        JSONObject()
                    }
                    path.contains("/sync?") -> {
                        assertTrue("SAS exchange stalled $trace", ++polls < 20)
                        val code = exchange.symbols.value
                        if (code.isNotEmpty() && comparisons == 0) {
                            val other = receiver.getVerification(alice,flow)!!.asSas()!!
                            assertEquals(other.getEmojiIndices(),code)
                            assertEquals(7,code.size)
                            comparisons++
                            exchange.match()
                            other.confirm()!!.requests.forEach(::reply)
                        }
                        for (r in receiver.outgoingRequests().filterIsInstance<Request.ToDevice>()) {
                            reply(OutgoingVerificationRequest.ToDevice(r.requestId,r.eventType,r.body))
                            receiver.markRequestAsSent(r.requestId,RequestType.TO_DEVICE,"{}")
                        }
                        trace.addAll(replies.map { "in " + it.optString("type") })
                        val events = JSONArray(replies.toList())
                        replies.clear()
                        JSONObject().put("to_device",JSONObject().put("events",events)).put("next_batch",UUID.randomUUID().toString())
                    }
                    path.contains("sendToDevice/m.room.encrypted/") -> {
                        if (loseFirstKeyRequest) {
                            loseFirstKeyRequest = false
                            throw java.io.IOException("simulated connection loss")
                        }
                        val content = JSONObject(String(data)).getJSONObject("messages").getJSONObject(bob).getJSONObject("PHONE")
                        val event = JSONObject().put("sender",alice).put("type","m.room.encrypted").put("content",content)
                        receiver.receiveSyncChanges(JSONObject().put("events",JSONArray().put(event)).toString(),
                            DeviceLists(emptyList(),emptyList()),emptyMap(),null,"next",trust)
                        JSONObject()
                    }
                    path.endsWith("media/v3/upload") -> {
                        binary = data
                        JSONObject().put("content_uri","mxc://test/file")
                    }
                    path.contains("/send/m.room.encrypted/") -> {
                        val event = JSONObject().put("sender",alice).put("type","m.room.encrypted")
                            .put("event_id","\$event$sent").put("origin_server_ts",1000).put("content",JSONObject(String(data)))
                        val plain = receiver.decryptRoomEvent(event.toString(),room,false,false,trust)
                        val content = JSONObject(plain.clearEvent).getJSONObject("content")
                        assertTrue(content.getString("body").contains("1970-01-01"))
                        assertTrue(path.endsWith("/tx$sent"))
                        assertEquals((if (peerStarts) "Private Hallway · " else "") + outgoing(kinds[sent]).message(),content.getString("body"))
                        if (media(kinds[sent])) {
                            val sound = kinds[sent] in setOf(Kind.AUDIO,Kind.PULSE_AUDIO)
                            assertEquals(if (sound) "m.audio" else "m.image",content.getString("msgtype"))
                            assertFalse(content.has("url"))
                            val file = content.getJSONObject("file")
                            val hash = java.security.MessageDigest.getInstance("SHA-256").digest(binary)
                            assertArrayEquals(hash,Base64.getDecoder().decode(file.getJSONObject("hashes").getString("sha256")))
                            val key = Base64.getUrlDecoder().decode(file.getJSONObject("key").getString("k"))
                            val iv = Base64.getDecoder().decode(file.getString("iv"))
                            val cipher = Cipher.getInstance("AES/CTR/NoPadding")
                            cipher.init(Cipher.DECRYPT_MODE,SecretKeySpec(key,"AES"),IvParameterSpec(iv))
                            assertArrayEquals(sample,cipher.doFinal(binary))
                        }
                        sent++
                        JSONObject().put("event_id","\$sent")
                    }
                    else -> error("Unexpected endpoint $path")
                }
            }
            assertThrows(IllegalArgumentException::class.java) {
                encryptedMatrix(context,::deviceKey,route.copy(fingerprint="A".repeat(43)),relay,null,"",null)
            }
            val incomplete = route.copy(device="",fingerprint="")
            val option = discoverDevices(incomplete,relay).single()
            assertEquals("PHONE",option.id)
            val verified = pairDevice(context,::deviceKey,incomplete,relay,option,exchange)
            assertEquals(route,verified)
            assertEquals(1,comparisons)
            assertTrue(receiver.getVerification(alice,flow)!!.asSas()!!.isDone())
            val identity = encryptedMatrix(context,::deviceKey,route,relay,null,"",null)
            assertTrue(identity.startsWith("Verified"))
            assertEquals(0,sent)
            assertThrows(java.io.IOException::class.java) {
                encryptedMatrix(context,::deviceKey,route,relay,Entry("test",Kind.MOTION),"tx0",null)
            }
            for ((index,kind) in kinds.withIndex()) {
                val entry = outgoing(kind)
                val result = encryptedMatrix(context,::deviceKey,route,relay,entry,"tx$index",if(media(kind))sample else null,if (peerStarts) "Private Hallway" else "")
                assertEquals("Accepted",result)
            }
            assertEquals(identity,encryptedMatrix(context,::deviceKey,route,relay,null,"",null))
            assertEquals(kinds.size,sent)
            assertEquals(1,exchanges)
        }
    }
}
