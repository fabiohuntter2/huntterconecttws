package com.fabiohuntter.huntter.core

/**
 * Calculos do pareamento (secao 6) e da abertura de sessao (secao 7), sem rede.
 * Controller e Node usam as mesmas funcoes; o firmware em C segue os mesmos bytes.
 */
internal class ByteReader(private val data: ByteArray) {
    private var pos = 0
    fun take(n: Int): ByteArray {
        if (pos + n > data.size) throw FrameException(ErrorCode.INVALID_FRAME, "mensagem curta")
        return data.copyOfRange(pos, pos + n).also { pos += n }
    }
    fun name(): String {
        val n = take(1).u8(0)
        if (n > MAX_NAME) throw FrameException(ErrorCode.INVALID_FRAME, "nome longo")
        return String(take(n), Charsets.UTF_8).filter { !it.isISOControl() }
    }
    fun end() { if (pos != data.size) throw FrameException(ErrorCode.INVALID_FRAME, "bytes sobrando") }

    companion object { const val MAX_NAME = 32 }
}

internal fun nameBytes(name: String): ByteArray {
    var n = name
    while (n.toByteArray(Charsets.UTF_8).size > ByteReader.MAX_NAME) n = n.dropLast(1)
    val b = n.toByteArray(Charsets.UTF_8)
    return byteArrayOf(b.size.toByte()) + b
}

/** Apresentacao do Node, em claro, logo depois de conectar: `device_id (16) · flags (1) · nome`. */
data class Hello(val deviceId: String, val pairing: Boolean, val name: String) {
    fun toFrame() = Frame(FrameType.HELLO, deviceId.hexToBytes() + (if (pairing) 1 else 0).toByte() + nameBytes(name))

    companion object {
        fun from(f: Frame): Hello {
            val r = ByteReader(f.body)
            val h = Hello(r.take(16).toHex(), (r.take(1).u8(0) and 1) == 1, r.name())
            r.end()
            return h
        }
    }
}

/** PAIR_REQUEST (com `compromisso`) e PAIR_RESPONSE (com `nonce`): `identidade (32) · efemera (32) · valor · nome`. */
internal class PairHalf(val identity: ByteArray, val ephemeral: ByteArray, val value: ByteArray, val name: String) {
    fun toBody() = identity + ephemeral + value + nameBytes(name)

    companion object {
        fun from(body: ByteArray, valueSize: Int): PairHalf {
            val r = ByteReader(body)
            return PairHalf(r.take(32), r.take(32), r.take(valueSize), r.name()).also { r.end() }
        }
    }
}

internal object Pairing {
    /**
     * O Controller se compromete com o seu nonce antes de ver o do Node. Sem isto, um atacante no meio
     * poderia testar chaves ate achar duas conversas com o mesmo codigo de 6 digitos.
     */
    fun commitment(nonce: ByteArray, identity: ByteArray, ephemeral: ByteArray) =
        Crypto.sha256("HUNTTER v0 commit".toByteArray(), nonce, identity, ephemeral)

    class Secrets(val code: String, val controllerMac: ByteArray, val nodeMac: ByteArray)

    fun secrets(shared: ByteArray, requestBody: ByteArray, responseBody: ByteArray, controllerNonce: ByteArray): Secrets {
        val transcript = Crypto.sha256(Crypto.sha256(requestBody), Crypto.sha256(responseBody), controllerNonce)
        val okm = Crypto.hkdf(shared, transcript, "HUNTTER v0 pair".toByteArray(), 72)
        val number = java.lang.Long.remainderUnsigned(okm.i64(0), 1_000_000L)
        return Secrets(
            "%06d".format(java.util.Locale.ROOT, number),
            Crypto.hmac(okm.copyOfRange(8, 40), transcript),
            Crypto.hmac(okm.copyOfRange(40, 72), transcript),
        )
    }
}

internal object SessionKeys {
    private val INIT = "HUNTTER v0 session init".toByteArray()
    private val ACCEPT = "HUNTTER v0 session accept".toByteArray()

    /** O alvo (device_id do Node) entra na assinatura: um SESSION_INIT gravado nao serve para outro Node. */
    fun initMessage(deviceId: ByteArray, ephemeral: ByteArray, nonce: ByteArray, nodeId: ByteArray) =
        INIT + deviceId + ephemeral + nonce + nodeId

    fun acceptMessage(initBody: ByteArray, ephemeral: ByteArray, nonce: ByteArray, nodeId: ByteArray) =
        ACCEPT + Crypto.sha256(initBody) + ephemeral + nonce + nodeId

    /** Par (Controller para Node, Node para Controller). */
    fun derive(shared: ByteArray, nonceC: ByteArray, nonceN: ByteArray, initBody: ByteArray, acceptBody: ByteArray): Pair<ByteArray, ByteArray> {
        val okm = Crypto.hkdf(shared, nonceC + nonceN, "HUNTTER v0 session".toByteArray() + Crypto.sha256(initBody, acceptBody), 64)
        return okm.copyOf(32) to okm.copyOfRange(32, 64)
    }
}

/**
 * Cifra os quadros da sessao. Corpo = `contador (8) · texto cifrado`; selo no fim do quadro.
 * Cabecalho e contador entram como dado associado. O contador tambem e o nonce, e nunca se repete.
 */
class SecureChannel(private val sendKey: ByteArray, private val receiveKey: ByteArray) {
    private var sendCounter = 0L
    private var lastReceived = -1L

    fun seal(type: FrameType, plain: ByteArray): Frame {
        check(sendCounter < MAX_COUNTER) { "sessao esgotada" }
        val counter = le64(sendCounter++)
        val aad = Frame.header(type, plain.size + 8) + counter
        val sealed = Crypto.seal(sendKey, ByteArray(4) + counter, aad, plain)
        return Frame(type, counter + sealed.copyOf(plain.size), sealed.copyOfRange(plain.size, sealed.size))
    }

    fun open(frame: Frame): ByteArray {
        val tag = frame.tag
        if (tag == null || frame.body.size < 8) throw FrameException(ErrorCode.INVALID_FRAME, "quadro sem selo")
        val counter = frame.body.i64(0)
        if (counter !in 0 until MAX_COUNTER) throw FrameException(ErrorCode.INVALID_FRAME, "contador invalido")
        if (counter <= lastReceived) throw FrameException(ErrorCode.REPLAY, "contador repetido")
        val counterBytes = frame.body.copyOf(8)
        val plain = Crypto.open(receiveKey, ByteArray(4) + counterBytes, frame.header() + counterBytes, frame.body.copyOfRange(8, frame.body.size) + tag)
        lastReceived = counter // so depois de o selo conferir
        return plain
    }

    private companion object { const val MAX_COUNTER = 1L shl 48 }
}
