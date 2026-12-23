package team.sopa.boar.labs.remote

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import team.sopa.boar.engine.desktop.PairLink
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The computers this phone paired with (boar-remote docs/PROTOCOL.md): for each, its key's pin, its addresses and the
 * token it gave. The token is sealed with an AES key that stays in Android Keystore (as PinLock's device key); the rest is
 * in SharedPreferences "desktops", which backups leave out (allowBackup=false). Pairing the same computer again (same pin)
 * replaces it. Every change holds one lock for the whole class: the page, the pairing screen and the chat each make their own.
 */
class DesktopStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("desktops", Context.MODE_PRIVATE)

    /** [label]: the address it was paired at, how BOAR tells two computers apart. */
    data class Desktop(val pin: String, val label: String, val urls: List<String>, val token: String, val tokenId: String, val pairedAt: Long, val expiresAt: Long?)

    fun all(): List<Desktop> = synchronized(LOCK) { read() }.mapNotNull { o ->
        // A token that no longer opens (the Keystore key was lost with a reset) is a pairing to do again.
        val token = runCatching { open(o.s("token")!!) }.getOrNull() ?: return@mapNotNull null
        Desktop(o.s("pin") ?: return@mapNotNull null, o.s("label") ?: "", o["urls"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty(),
            token, o.s("tokenId") ?: "", o.s("pairedAt")?.toLongOrNull() ?: 0L, (o["expiresAt"] as? JsonPrimitive)?.longOrNull)
    }

    fun save(d: Desktop) = synchronized(LOCK) {
        val o = JsonObject(listOfNotNull(
            "pin" to JsonPrimitive(d.pin), "label" to JsonPrimitive(d.label), "urls" to JsonArray(d.urls.map(::JsonPrimitive)),
            "token" to JsonPrimitive(seal(d.token)), "tokenId" to JsonPrimitive(d.tokenId), "pairedAt" to JsonPrimitive(d.pairedAt.toString()),
            d.expiresAt?.let { "expiresAt" to JsonPrimitive(it) },
        ).toMap())
        write(listOf(o) + read().filter { it.s("pin") != d.pin })
    }

    fun forget(pin: String) = synchronized(LOCK) { write(read().filter { it.s("pin") != pin }) }

    /** The computer's addresses now (boar_urls, local https only), [worked] first: a new Wi-Fi needs no new pairing. */
    fun updateUrls(pin: String, worked: String, urls: List<String>) = synchronized(LOCK) {
        if (urls.isEmpty()) return
        val next = JsonArray((listOf(worked) + urls).distinct().take(PairLink.MAX_URLS).map(::JsonPrimitive))
        val list = read()
        if (list.none { it.s("pin") == pin && it["urls"] != next }) return
        write(list.map { if (it.s("pin") == pin) JsonObject(it + ("urls" to next)) else it })
    }

    /** Paired with any computer, without opening the tokens (cheap: read on every look). */
    fun any(): Boolean = read().isNotEmpty()

    fun forgetAll() = synchronized(LOCK) {
        prefs.edit().remove(KEY).commit()
        runCatching { keyStore().deleteEntry(ALIAS) }
    }

    private fun read(): List<JsonObject> = runCatching { Json.parseToJsonElement(prefs.getString(KEY, null) ?: "[]").jsonArray.map { it.jsonObject } }.getOrDefault(emptyList())

    private fun write(list: List<JsonObject>) { prefs.edit().putString(KEY, JsonArray(list).toString()).apply() }

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.content

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(): SecretKey = (keyStore().getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
        init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        generateKey()
    }

    private fun seal(text: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.getEncoder().encodeToString(c.iv + c.doFinal(text.toByteArray(Charsets.UTF_8)))
    }

    private fun open(sealed: String): String {
        val b = Base64.getDecoder().decode(sealed)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)) }
        return c.doFinal(b, 12, b.size - 12).toString(Charsets.UTF_8)
    }

    private companion object {
        const val KEY = "paired"
        val LOCK = Any()
        const val ALIAS = "boar_desktop_tokens"
    }
}
