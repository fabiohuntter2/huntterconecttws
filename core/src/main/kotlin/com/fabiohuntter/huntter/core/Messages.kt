package com.fabiohuntter.huntter.core

/**
 * Mensagens de aplicacao do Protocolo HUNTTER v0 (docs/PROTOCOLO_HUNTTER_v0.md, secoes 8.1 a 8.4).
 * Aqui so existe o FORMATO dos bytes; a cifra e o selo ficam em SecureChannel.
 * Inteiros em little-endian.
 */
enum class Operation(val code: Int) {
    GET_INFO(0x0001),
    GET_STATE(0x0002),
    SET_LED(0x0010),
    PING(0x0011),
    FORGET_PAIRING(0x0020),
    AUDIO_START(0x0030),
    AUDIO_STOP(0x0031),
    SET_VOLUME(0x0032),
    SET_DELAY(0x0033),
    TIME_SYNC(0x0034),
    GET_AUDIO(0x0035);

    companion object {
        fun fromCode(code: Int): Operation? = entries.firstOrNull { it.code == code }
    }
}

internal fun ByteArray.u8(i: Int) = this[i].toInt() and 0xFF
internal fun ByteArray.u16(i: Int) = u8(i) or (u8(i + 1) shl 8)
internal fun ByteArray.u32(i: Int) = u16(i).toLong() or (u16(i + 2).toLong() shl 16)
internal fun ByteArray.i64(i: Int): Long = u32(i) or (u32(i + 4) shl 32)
internal fun le16(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())
internal fun le64(v: Long) = ByteArray(8) { (v shr (8 * it)).toByte() }
private fun invalidArgs(msg: String): Nothing = throw FrameException(ErrorCode.INVALID_ARGUMENTS, msg)

/** Corpo (ja decifrado) de COMMAND: `id (2) · operacao (2) · argumentos`. */
class Command private constructor(val id: Int, val operation: Operation, val args: ByteArray) {

    /** Corpo do quadro COMMAND. */
    fun toBody(): ByteArray = byteArrayOf(
        (id and 0xFF).toByte(), ((id shr 8) and 0xFF).toByte(),
        (operation.code and 0xFF).toByte(), ((operation.code shr 8) and 0xFF).toByte()
    ) + args

    override fun equals(other: Any?) =
        other is Command && id == other.id && operation == other.operation && args.contentEquals(other.args)

    override fun hashCode() = 31 * (31 * id + operation.hashCode()) + args.contentHashCode()

    companion object {
        private fun checkId(id: Int) = require(id in 0..0xFFFF) { "id fora de 0..65535" }

        fun getInfo(id: Int) = make(id, Operation.GET_INFO, ByteArray(0))
        fun getState(id: Int) = make(id, Operation.GET_STATE, ByteArray(0))
        fun setLed(id: Int, on: Boolean) = make(id, Operation.SET_LED, byteArrayOf(if (on) 1 else 0))
        fun ping(id: Int, echo: ByteArray): Command {
            require(echo.size == 4) { "o eco do PING tem 4 bytes" }
            return make(id, Operation.PING, echo.copyOf())
        }
        fun forgetPairing(id: Int, deviceId: ByteArray): Command {
            require(deviceId.size == 16) { "device_id tem 16 bytes" }
            return make(id, Operation.FORGET_PAIRING, deviceId.copyOf())
        }

        fun audioStart(id: Int) = make(id, Operation.AUDIO_START, ByteArray(0))
        fun audioStop(id: Int) = make(id, Operation.AUDIO_STOP, ByteArray(0))
        fun getAudio(id: Int) = make(id, Operation.GET_AUDIO, ByteArray(0))
        fun timeSync(id: Int) = make(id, Operation.TIME_SYNC, ByteArray(0))
        fun setVolume(id: Int, percent: Int): Command {
            require(percent in 0..100) { "volume fora de 0..100" }
            return make(id, Operation.SET_VOLUME, byteArrayOf(percent.toByte()))
        }
        /** Calibracao: quantos ms este aparelho deve tocar ANTES (positivo) ou depois (negativo). */
        fun setDelay(id: Int, advanceMs: Int): Command {
            require(advanceMs in -MAX_ADVANCE_MS..MAX_ADVANCE_MS) { "calibracao fora do limite" }
            return make(id, Operation.SET_DELAY, le16(advanceMs))
        }

        const val MAX_ADVANCE_MS = 500

        private fun make(id: Int, op: Operation, args: ByteArray): Command { checkId(id); return Command(id, op, args) }

        /** Le o corpo de um COMMAND. Erro 0x06 para operacao desconhecida e 0x07 para argumentos invalidos. */
        fun fromBody(body: ByteArray): Command {
            if (body.size < 4) invalidArgs("corpo de COMMAND com menos de 4 bytes")
            val id = body.u16(0)
            val code = body.u16(2)
            val op = Operation.fromCode(code) ?: throw FrameException(ErrorCode.UNKNOWN_OPERATION, "operacao 0x%04X desconhecida".format(code))
            val args = body.copyOfRange(4, body.size)
            when (op) {
                Operation.GET_INFO, Operation.GET_STATE, Operation.AUDIO_START, Operation.AUDIO_STOP,
                Operation.TIME_SYNC, Operation.GET_AUDIO -> if (args.isNotEmpty()) invalidArgs("$op nao tem argumentos")
                Operation.SET_LED -> if (args.size != 1 || args.u8(0) > 1) invalidArgs("SET_LED exige 1 byte com valor 0 ou 1")
                Operation.PING -> if (args.size != 4) invalidArgs("PING exige 4 bytes")
                Operation.FORGET_PAIRING -> if (args.size != 16) invalidArgs("FORGET_PAIRING exige 16 bytes")
                Operation.SET_VOLUME -> if (args.size != 1 || args.u8(0) > 100) invalidArgs("SET_VOLUME exige 1 byte de 0 a 100")
                Operation.SET_DELAY -> if (args.size != 2 || args.u16(0).toShort() !in -MAX_ADVANCE_MS..MAX_ADVANCE_MS) invalidArgs("SET_DELAY exige 2 bytes de -500 a 500")
            }
            return Command(id, op, args)
        }
    }
}

/** Informacoes do equipamento (resposta de GET_INFO). */
data class DeviceInfo(
    val protocolVersion: Int,
    val firmwareMajor: Int,
    val firmwareMinor: Int,
    val firmwarePatch: Int,
    val capabilities: Long,
    val model: String,
) {
    fun toBytes(): ByteArray {
        val m = model.toByteArray(Charsets.UTF_8)
        require(m.size <= 32) { "modelo com mais de 32 bytes" }
        require(capabilities in 0..0xFFFFFFFFL) { "capacidades fora de 32 bits" }
        return byteArrayOf(
            protocolVersion.toByte(), firmwareMajor.toByte(), firmwareMinor.toByte(), firmwarePatch.toByte(),
            (capabilities and 0xFF).toByte(), ((capabilities shr 8) and 0xFF).toByte(),
            ((capabilities shr 16) and 0xFF).toByte(), ((capabilities shr 24) and 0xFF).toByte(),
            m.size.toByte()
        ) + m
    }

    companion object {
        fun fromBytes(data: ByteArray): DeviceInfo {
            if (data.size < 9) invalidArgs("GET_INFO com menos de 9 bytes")
            val len = data.u8(8)
            if (len > 32 || data.size != 9 + len) invalidArgs("tamanho do modelo inconsistente")
            return DeviceInfo(
                data.u8(0), data.u8(1), data.u8(2), data.u8(3), data.u32(4),
                String(data, 9, len, Charsets.UTF_8)
            )
        }
    }
}

/** Estado do equipamento (resposta de GET_STATE). */
data class DeviceState(val uptimeSeconds: Long, val ledOn: Boolean, val pairingMode: Boolean, val pairedCount: Int) {
    fun toBytes(): ByteArray {
        require(uptimeSeconds in 0..0xFFFFFFFFL) { "uptime fora de 32 bits" }
        require(pairedCount in 0..255) { "paired_count fora de 0..255" }
        return byteArrayOf(
            (uptimeSeconds and 0xFF).toByte(), ((uptimeSeconds shr 8) and 0xFF).toByte(),
            ((uptimeSeconds shr 16) and 0xFF).toByte(), ((uptimeSeconds shr 24) and 0xFF).toByte(),
            if (ledOn) 1 else 0, if (pairingMode) 1 else 0, pairedCount.toByte()
        )
    }

    companion object {
        fun fromBytes(data: ByteArray): DeviceState {
            if (data.size != 7) invalidArgs("GET_STATE exige 7 bytes")
            if (data.u8(4) > 1 || data.u8(5) > 1) invalidArgs("flags de estado devem ser 0 ou 1")
            return DeviceState(data.u32(0), data.u8(4) == 1, data.u8(5) == 1, data.u8(6))
        }
    }
}

/** Bits de capacidade anunciados em GET_INFO. */
object Capability {
    const val LED = 1L
    const val AUDIO = 2L
    /** O Node mostra o codigo de 6 digitos na propria tela. */
    const val DISPLAY = 4L
}

/** Estado do audio (resposta de GET_AUDIO): `tocando (1) · volume (1) · calibracao (2) · atrasados (4) · erro de sincronia em us (4) · saida (1 + N)`. */
data class AudioState(
    val playing: Boolean, val volume: Int, val advanceMs: Int,
    val lateBlocks: Long, val syncErrorUs: Int, val output: String,
) {
    fun toBytes(): ByteArray {
        var name = output
        while (name.toByteArray(Charsets.UTF_8).size > 32) name = name.dropLast(1)
        val n = name.toByteArray(Charsets.UTF_8)
        return byteArrayOf(if (playing) 1 else 0, volume.toByte()) + le16(advanceMs) +
            le64(lateBlocks).copyOf(4) + le64(syncErrorUs.toLong()).copyOf(4) + n.size.toByte() + n
    }

    companion object {
        fun fromBytes(d: ByteArray): AudioState {
            if (d.size < 13 || d.u8(0) > 1 || d.u8(1) > 100 || d.size != 13 + d.u8(12)) invalidArgs("GET_AUDIO invalido")
            return AudioState(d.u8(0) == 1, d.u8(1), d.u16(2).toShort().toInt(), d.u32(4), d.u32(8).toInt(), String(d, 13, d.u8(12), Charsets.UTF_8))
        }
    }
}

/** Corpo (ja decifrado) de RESPONSE: `id (2) · operacao (2) · status (1) · dados`. */
class Response private constructor(val id: Int, val operation: Operation, val status: Int, val data: ByteArray) {
    val isOk: Boolean get() = status == 0

    /** Codigo de erro, quando [status] nao e 0 e e conhecido. */
    val error: ErrorCode? get() = if (isOk) null else ErrorCode.fromCode(status)

    fun toBody(): ByteArray = byteArrayOf(
        (id and 0xFF).toByte(), ((id shr 8) and 0xFF).toByte(),
        (operation.code and 0xFF).toByte(), ((operation.code shr 8) and 0xFF).toByte(),
        status.toByte()
    ) + data

    override fun equals(other: Any?) =
        other is Response && id == other.id && operation == other.operation && status == other.status && data.contentEquals(other.data)

    override fun hashCode() = 31 * (31 * (31 * id + operation.hashCode()) + status) + data.contentHashCode()

    companion object {
        /** Resposta de sucesso; os dados dependem da operacao (secao 8.4). */
        fun ok(id: Int, operation: Operation, data: ByteArray = ByteArray(0)): Response {
            require(id in 0..0xFFFF) { "id fora de 0..65535" }
            return Response(id, operation, 0, data)
        }

        /** Resposta de erro: sempre sem dados. */
        fun failure(id: Int, operation: Operation, error: ErrorCode): Response {
            require(id in 0..0xFFFF) { "id fora de 0..65535" }
            return Response(id, operation, error.code, ByteArray(0))
        }

        fun fromBody(body: ByteArray): Response {
            if (body.size < 5) invalidArgs("corpo de RESPONSE com menos de 5 bytes")
            val code = body.u16(2)
            val op = Operation.fromCode(code) ?: throw FrameException(ErrorCode.UNKNOWN_OPERATION, "operacao 0x%04X desconhecida".format(code))
            val status = body.u8(4)
            val data = body.copyOfRange(5, body.size)
            if (status != 0 && data.isNotEmpty()) invalidArgs("resposta de erro nao leva dados")
            return Response(body.u16(0), op, status, data)
        }
    }
}
