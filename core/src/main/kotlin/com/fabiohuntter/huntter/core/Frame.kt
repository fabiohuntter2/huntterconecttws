package com.fabiohuntter.huntter.core

/**
 * Quadro (frame) do Protocolo HUNTTER v0, conforme docs/PROTOCOLO_HUNTTER_v0.md, secao 5.
 *
 *   offset  tamanho  campo
 *   0       1        versao do protocolo (0x00 = v0)
 *   1       1        tipo
 *   2       2        comprimento do corpo N (little-endian), maximo 1024
 *   4       N        corpo
 *   4+N     0 ou 16  selo de autenticacao (somente nos tipos da sessao segura)
 */
object Protocol {
    const val VERSION = 0
    const val HEADER_SIZE = 4
    const val MAX_BODY = 1024
    /** Somente o quadro AUDIO pode ser maior (20 ms de PCM 48 kHz estereo + cabecalhos). */
    const val MAX_AUDIO_BODY = 4096
    const val TAG_SIZE = 16

    fun maxBody(type: FrameType) = if (type == FrameType.AUDIO) MAX_AUDIO_BODY else MAX_BODY
}

/** Tipos de quadro (secao 5.1). */
enum class FrameType(val code: Int) {
    HELLO(0x01),
    PAIR_REQUEST(0x02),
    PAIR_RESPONSE(0x03),
    PAIR_CONFIRM(0x04),
    PAIR_RESULT(0x05),
    PAIR_REVEAL(0x06),
    SESSION_INIT(0x10),
    SESSION_ACCEPT(0x11),
    COMMAND(0x20),
    RESPONSE(0x21),
    EVENT(0x22),
    AUDIO(0x30),
    ERROR(0x7F);

    /** Somente as mensagens da sessao segura levam o selo de 16 bytes no fim. */
    val hasTag: Boolean get() = this == COMMAND || this == RESPONSE || this == EVENT || this == AUDIO

    companion object {
        fun fromCode(code: Int): FrameType? = entries.firstOrNull { it.code == code }
    }
}

/** Codigos de erro (secao 8.3). */
enum class ErrorCode(val code: Int) {
    UNSUPPORTED_VERSION(0x01),
    INVALID_FRAME(0x02),
    NOT_AUTHORIZED(0x03),
    AUTH_FAILED(0x04),
    REPLAY(0x05),
    UNKNOWN_OPERATION(0x06),
    INVALID_ARGUMENTS(0x07),
    NOT_PAIRING(0x08),
    PAIRED_LIMIT(0x09),
    REJECTED(0x0A);

    companion object {
        fun fromCode(code: Int): ErrorCode? = entries.firstOrNull { it.code == code }
    }
}

/** Quadro invalido: quem recebe descarta o quadro e pode fechar a conexao. */
class FrameException(val error: ErrorCode, message: String) : Exception(message)

class Frame(val type: FrameType, val body: ByteArray, val tag: ByteArray? = null) {
    init {
        require(body.size <= Protocol.maxBody(type)) { "corpo maior que ${Protocol.maxBody(type)} bytes" }
        if (type.hasTag) require(tag != null && tag.size == Protocol.TAG_SIZE) { "$type exige selo de ${Protocol.TAG_SIZE} bytes" }
        else require(tag == null) { "$type nao leva selo" }
    }

    /** Cabecalho de 4 bytes. Na sessao segura ele entra como dado associado (autenticado, nao cifrado). */
    fun header(): ByteArray = header(type, body.size)

    fun encode(): ByteArray {
        val out = ByteArray(Protocol.HEADER_SIZE + body.size + (tag?.size ?: 0))
        header().copyInto(out)
        body.copyInto(out, Protocol.HEADER_SIZE)
        tag?.copyInto(out, Protocol.HEADER_SIZE + body.size)
        return out
    }

    override fun equals(other: Any?) =
        other is Frame && type == other.type && body.contentEquals(other.body) && (tag?.toList() == other.tag?.toList())

    override fun hashCode() = 31 * (31 * type.hashCode() + body.contentHashCode()) + (tag?.contentHashCode() ?: 0)

    companion object {
        fun header(type: FrameType, bodySize: Int) = byteArrayOf(
            Protocol.VERSION.toByte(), type.code.toByte(),
            (bodySize and 0xFF).toByte(), ((bodySize shr 8) and 0xFF).toByte()
        )

        /**
         * Le um quadro no inicio de [data]. Devolve o quadro e quantos bytes consumiu,
         * ou null se ainda faltam bytes. Lanca [FrameException] se o quadro e invalido.
         */
        fun decode(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Pair<Frame, Int>? {
            if (length < Protocol.HEADER_SIZE) return null
            val version = data[offset].toInt() and 0xFF
            if (version != Protocol.VERSION) throw FrameException(ErrorCode.UNSUPPORTED_VERSION, "versao $version nao suportada")
            val typeCode = data[offset + 1].toInt() and 0xFF
            val type = FrameType.fromCode(typeCode) ?: throw FrameException(ErrorCode.INVALID_FRAME, "tipo 0x%02X invalido".format(typeCode))
            val bodySize = (data[offset + 2].toInt() and 0xFF) or ((data[offset + 3].toInt() and 0xFF) shl 8)
            if (bodySize > Protocol.maxBody(type)) throw FrameException(ErrorCode.INVALID_FRAME, "corpo de $bodySize bytes excede o limite")
            val tagSize = if (type.hasTag) Protocol.TAG_SIZE else 0
            val total = Protocol.HEADER_SIZE + bodySize + tagSize
            if (length < total) return null
            val bodyStart = offset + Protocol.HEADER_SIZE
            val body = data.copyOfRange(bodyStart, bodyStart + bodySize)
            val tag = if (type.hasTag) data.copyOfRange(bodyStart + bodySize, bodyStart + bodySize + tagSize) else null
            return Frame(type, body, tag) to total
        }
    }
}

/**
 * Remonta quadros a partir de pacotes pequenos (BLE entrega o quadro em pedacos do tamanho do MTU).
 * Se chegar um quadro invalido, o remontador descarta o que acumulou e relanca a excecao:
 * quem usa deve fechar a conexao.
 */
class FrameAssembler {
    private var buffer = ByteArray(0)

    fun feed(chunk: ByteArray): List<Frame> {
        buffer += chunk
        val frames = mutableListOf<Frame>()
        try {
            while (true) {
                val (frame, used) = Frame.decode(buffer) ?: break
                frames += frame
                buffer = buffer.copyOfRange(used, buffer.size)
            }
        } catch (e: FrameException) {
            buffer = ByteArray(0)
            throw e
        }
        return frames
    }

    fun reset() { buffer = ByteArray(0) }
}
