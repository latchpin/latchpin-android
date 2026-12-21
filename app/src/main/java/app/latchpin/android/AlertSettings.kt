package app.latchpin.android

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONObject
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal const val ALIAS = "Latchpin.alerts"

fun deviceKey(): SecretKey = keystoreKey(ALIAS, true)

@Synchronized
internal fun keystoreKey(alias: String, create: Boolean): SecretKey {
    val store = KeyStore.getInstance("AndroidKeyStore")
    store.load(null)
    val existing = store.getKey(alias, null)
    if (existing != null) return existing as SecretKey
    if (!create) throw HistoryKeyLost()
    val generator = KeyGenerator.getInstance("AES", "AndroidKeyStore")
    generator.init(KeyGenParameterSpec.Builder(alias,
        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes("GCM").setEncryptionPaddings("NoPadding").setKeySize(256).build())
    return generator.generateKey()
}

// Encrypt destination settings on this device. This does not encrypt messages for recipients.
fun Route.encode(target: Target, key: () -> SecretKey): String {
    val json = JSONObject().put("rev", revision).put("server", server).put("destination", destination)
        .put("token", token).put("media", media).put("heartbeat", heartbeat).put("minutes", minutes)
        .put("beatPhotos",beatPhotos).put("beatAudio",beatAudio)
        .put("oauth",oauth).put("sender",sender)
        .put("receiver", receiver).put("device", device).put("fingerprint", fingerprint)
        .put("sources", sources.joinToString(",") { it.name }).toString()
    if (target == Target.LOCAL) return json
    return seal(target.name, json, key)
}

fun seal(domain: String, json: String, key: () -> SecretKey): String {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, key())
    cipher.updateAAD(domain.toByteArray())
    return Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(json.toByteArray()))
}

fun decodeRoute(target: Target, text: String, key: () -> SecretKey): Route {
    val json = if (target == Target.LOCAL) JSONObject(text) else {
        JSONObject(unseal(target.name, text, key))
    }
    return Route(true, json.getString("sources").split(",").map { Source.valueOf(it) }.toSet(),
        json.getString("server"), json.getString("destination"), json.getString("token"),
        json.getString("rev"), json.getBoolean("media"), json.getBoolean("heartbeat"), json.getInt("minutes"),
        json.optString("receiver"), json.optString("device"), json.optString("fingerprint"),
        json.optString("oauth"),json.optString("sender"),json.optBoolean("beatPhotos"),json.optBoolean("beatAudio"))
}

fun unseal(domain: String, text: String, key: () -> SecretKey): String {
    val bytes = Base64.getDecoder().decode(text)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
    cipher.updateAAD(domain.toByteArray())
    return String(cipher.doFinal(bytes, 12, bytes.size - 12))
}
