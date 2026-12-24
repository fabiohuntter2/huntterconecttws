package com.fabiohuntter.huntterconnect.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import com.fabiohuntter.huntter.core.Identity
import com.fabiohuntter.huntter.core.Peer
import com.fabiohuntter.huntter.core.PeerStore
import com.fabiohuntter.huntter.core.Rule
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

/** Cifra dados com uma chave AES presa ao Android Keystore (nao sai do aparelho). */
interface Vault {
    fun encrypt(data: ByteArray): String
    fun decrypt(text: String): ByteArray
}

class KeystoreVault : Vault {
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
            generateKey()
        }
    }

    override fun encrypt(data: ByteArray): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(data), Base64.NO_WRAP)
    }

    override fun decrypt(text: String): ByteArray {
        val raw = Base64.decode(text, Base64.NO_WRAP)
        return Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12)); doFinal(raw, 12, raw.size - 12) }
    }

    private companion object { const val ALIAS = "huntter-identidade" }
}

/** Lista de aparelhos pareados. Celular como app e celular como Link usam listas separadas. */
class SavedPeers(private val prefs: SharedPreferences, private val key: String) : PeerStore {
    private var peers: List<Peer> = runCatching {
        val a = JSONArray(prefs.getString(key, "[]"))
        List(a.length()) { a.getJSONObject(it).run { Peer(getString("key"), getString("name")) } }
    }.getOrDefault(emptyList())

    @Synchronized override fun all() = peers
    @Synchronized override fun add(peer: Peer) = save(peers.filter { it.id != peer.id } + peer)
    @Synchronized override fun remove(id: String) = save(peers.filter { it.id != id })

    private fun save(new: List<Peer>) {
        peers = new
        // commit: a autorizacao precisa estar gravada antes de confirmarmos ao outro aparelho.
        prefs.edit(commit = true) { putString(key, JSONArray(new.map { JSONObject().put("key", it.publicKeyHex).put("name", it.name) }).toString()) }
    }
}

data class ObsConfig(val host: String = "", val port: Int = 4455, val password: String = "")

class Store(context: Context, private val vault: Vault) {
    private val prefs = context.getSharedPreferences("huntter", Context.MODE_PRIVATE)

    val identity: Identity by lazy {
        val saved = prefs.getString("identity", null)?.let { runCatching { Identity(vault.decrypt(it)) }.getOrNull() }
        saved ?: Identity.generate().also { new -> prefs.edit(commit = true) { putString("identity", vault.encrypt(new.seed)) } }
    }

    /** Equipamentos que este celular controla. */
    val links = SavedPeers(prefs, "links")
    /** Celulares que podem controlar este aparelho no Modo Link. */
    val controllers = SavedPeers(prefs, "controllers")

    var deviceName: String
        get() = prefs.getString("name", null) ?: Build.MODEL ?: "Android"
        set(v) = prefs.edit { putString("name", v.trim().take(24).ifBlank { null }) }

    var obs: ObsConfig
        get() = ObsConfig(
            prefs.getString("obsHost", "")!!, prefs.getInt("obsPort", 4455),
            prefs.getString("obsPassword", null)?.let { runCatching { String(vault.decrypt(it)) }.getOrNull() } ?: "",
        )
        set(v) = prefs.edit { putString("obsHost", v.host); putInt("obsPort", v.port); putString("obsPassword", if (v.password.isEmpty()) null else vault.encrypt(v.password.toByteArray())) }

    var rules: List<Rule>
        get() = Rule.decode(prefs.getString("rules", "[]")!!)
        set(v) = prefs.edit { putString("rules", Rule.encode(v)) }

    var selectedOutputs: Set<String>
        get() = prefs.getStringSet("outputs", null)?.toSet() ?: setOf(LOCAL)
        set(v) = prefs.edit { putStringSet("outputs", v) }

    fun volume(id: String) = prefs.getInt("vol-$id", 100)
    fun saveVolume(id: String, v: Int) = prefs.edit { putInt("vol-$id", v) }
    /** A calibracao vale para a caixa ligada ao aparelho, entao fica guardada por aparelho. */
    fun advance(id: String) = prefs.getInt("adv-$id", 0)
    fun saveAdvance(id: String, v: Int) = prefs.edit { putInt("adv-$id", v) }
    fun address(id: String): Pair<String, Int>? = prefs.getString("addr-$id", null)?.let { it.substringBeforeLast(':') to it.substringAfterLast(':').toInt() }
    fun saveAddress(id: String, host: String, port: Int) = prefs.edit { putString("addr-$id", "$host:$port") }

    companion object { const val LOCAL = "local" }
}
