package com.fabiohuntter.huntter.core

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer

/**
 * Primitivas do Protocolo HUNTTER v0 (secao 9), todas da biblioteca Bouncy Castle.
 * Nada de criptografia propria aqui: sao apenas atalhos, conferidos com os vetores das RFCs.
 */
object Crypto {
    private val random = SecureRandom()

    fun randomBytes(n: Int) = ByteArray(n).also { random.nextBytes(it) }

    fun sha256(vararg parts: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").run { parts.forEach { update(it) }; digest() }

    fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }

    fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray =
        ByteArray(length).also { out ->
            HKDFBytesGenerator(SHA256Digest()).run { init(HKDFParameters(ikm, salt, info)); generateBytes(out, 0, length) }
        }

    fun x25519Public(privateKey: ByteArray): ByteArray = X25519PrivateKeyParameters(privateKey, 0).generatePublicKey().encoded

    /** Recusa chaves publicas degeneradas (segredo compartilhado todo zero). */
    fun x25519(privateKey: ByteArray, publicKey: ByteArray): ByteArray {
        val out = ByteArray(32)
        try {
            X25519Agreement().run { init(X25519PrivateKeyParameters(privateKey, 0)); calculateAgreement(X25519PublicKeyParameters(publicKey, 0), out, 0) }
        } catch (_: IllegalStateException) {
            throw FrameException(ErrorCode.AUTH_FAILED, "chave X25519 invalida")
        }
        return out
    }

    fun ed25519Public(seed: ByteArray): ByteArray = Ed25519PrivateKeyParameters(seed, 0).generatePublicKey().encoded

    fun sign(seed: ByteArray, message: ByteArray): ByteArray =
        Ed25519Signer().run { init(true, Ed25519PrivateKeyParameters(seed, 0)); update(message, 0, message.size); generateSignature() }

    fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean = try {
        Ed25519Signer().run { init(false, Ed25519PublicKeyParameters(publicKey, 0)); update(message, 0, message.size); verifySignature(signature) }
    } catch (_: IllegalArgumentException) { false }

    /** Devolve texto cifrado seguido do selo de 16 bytes. */
    fun seal(key: ByteArray, nonce: ByteArray, aad: ByteArray, plain: ByteArray): ByteArray = aead(true, key, nonce, aad, plain)

    /** Abre o texto cifrado + selo, ou lanca AUTH_FAILED. */
    fun open(key: ByteArray, nonce: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray = try {
        aead(false, key, nonce, aad, sealed)
    } catch (_: InvalidCipherTextException) {
        throw FrameException(ErrorCode.AUTH_FAILED, "selo invalido")
    }

    private fun aead(encrypt: Boolean, key: ByteArray, nonce: ByteArray, aad: ByteArray, input: ByteArray): ByteArray {
        val c = ChaCha20Poly1305()
        c.init(encrypt, AEADParameters(KeyParameter(key), 128, nonce, aad))
        val out = ByteArray(c.getOutputSize(input.size))
        val n = c.processBytes(input, 0, input.size, out, 0)
        c.doFinal(out, n)
        return out
    }
}

/** Identidade do aparelho (secao 3). A semente e secreta: quem usa deve guarda-la cifrada. */
class Identity(val seed: ByteArray) {
    init { require(seed.size == 32) { "semente Ed25519 tem 32 bytes" } }

    val publicKey: ByteArray = Crypto.ed25519Public(seed)
    val deviceId: ByteArray = deviceIdOf(publicKey)

    fun sign(message: ByteArray) = Crypto.sign(seed, message)

    companion object {
        fun generate() = Identity(Crypto.randomBytes(32))
        fun deviceIdOf(publicKey: ByteArray): ByteArray = Crypto.sha256(publicKey).copyOf(16)
    }
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
fun String.hexToBytes(): ByteArray {
    require(length % 2 == 0) { "hex com tamanho impar" }
    return ByteArray(length / 2) { substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}

/** Aparelho pareado: a chave publica e a base da confianca; o nome e so informativo. */
data class Peer(val publicKeyHex: String, val name: String) {
    val publicKey: ByteArray get() = publicKeyHex.hexToBytes()
    val id: String get() = Identity.deviceIdOf(publicKey).toHex()
}

/** Lista de aparelhos autorizados. As implementacoes precisam aceitar acesso de varias threads. */
interface PeerStore {
    fun all(): List<Peer>
    fun add(peer: Peer)
    fun remove(id: String)
    fun find(id: String): Peer? = all().firstOrNull { it.id == id }
}

class MemoryPeerStore : PeerStore {
    private val peers = LinkedHashMap<String, Peer>()
    @Synchronized override fun all() = peers.values.toList()
    @Synchronized override fun add(peer: Peer) { peers[peer.id] = peer }
    @Synchronized override fun remove(id: String) { peers.remove(id) }
}
