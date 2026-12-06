package com.fabiohuntter.huntter.core

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FrameTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test
    fun `quadro sem selo tem o layout da especificacao`() {
        // versao 0, tipo HELLO (0x01), comprimento 3 em little-endian (03 00), corpo AA BB CC
        val encoded = Frame(FrameType.HELLO, bytes(0xAA, 0xBB, 0xCC)).encode()
        assertContentEquals(bytes(0x00, 0x01, 0x03, 0x00, 0xAA, 0xBB, 0xCC), encoded)
    }

    @Test
    fun `comprimento usa little-endian com dois bytes`() {
        // 0x0102 = 258 bytes: os bytes do comprimento devem ser 02 01
        val encoded = Frame(FrameType.PAIR_REQUEST, ByteArray(258)).encode()
        assertEquals(0x02, encoded[2].toInt())
        assertEquals(0x01, encoded[3].toInt())
    }

    @Test
    fun `quadro da sessao segura leva selo de 16 bytes no fim`() {
        val tag = ByteArray(16) { (0xF0 + it).toByte() }
        val encoded = Frame(FrameType.COMMAND, bytes(1, 2), tag).encode()
        assertEquals(4 + 2 + 16, encoded.size)
        assertContentEquals(tag, encoded.copyOfRange(6, 22))
    }

    @Test
    fun `codifica e decodifica ida e volta para todos os tipos`() {
        for (type in FrameType.entries) {
            val tag = if (type.hasTag) ByteArray(16) { it.toByte() } else null
            val original = Frame(type, ByteArray(40) { (it * 3).toByte() }, tag)
            val (decoded, used) = assertNotNull(Frame.decode(original.encode()))
            assertEquals(original, decoded, "tipo $type")
            assertEquals(original.encode().size, used)
        }
    }

    @Test
    fun `corpo vazio e corpo no limite maximo sao aceitos`() {
        assertNotNull(Frame.decode(Frame(FrameType.HELLO, ByteArray(0)).encode()))
        val max = Frame(FrameType.HELLO, ByteArray(Protocol.MAX_BODY))
        assertEquals(Protocol.MAX_BODY, assertNotNull(Frame.decode(max.encode())).first.body.size)
    }

    @Test
    fun `versao desconhecida e recusada com erro 0x01`() {
        val e = assertFailsWith<FrameException> { Frame.decode(bytes(0x01, 0x01, 0x00, 0x00)) }
        assertEquals(ErrorCode.UNSUPPORTED_VERSION, e.error)
    }

    @Test
    fun `tipo invalido e recusado com erro 0x02`() {
        val e = assertFailsWith<FrameException> { Frame.decode(bytes(0x00, 0x99, 0x00, 0x00)) }
        assertEquals(ErrorCode.INVALID_FRAME, e.error)
    }

    @Test
    fun `comprimento acima do limite e recusado sem esperar o corpo`() {
        // 0x0401 = 1025 bytes, so o cabecalho chegou
        val e = assertFailsWith<FrameException> { Frame.decode(bytes(0x00, 0x01, 0x01, 0x04)) }
        assertEquals(ErrorCode.INVALID_FRAME, e.error)
    }

    @Test
    fun `quadro incompleto devolve null e nao lanca erro`() {
        assertNull(Frame.decode(bytes(0x00, 0x01)))
        assertNull(Frame.decode(bytes(0x00, 0x01, 0x05, 0x00, 0x01, 0x02)))
        // COMMAND com corpo completo mas sem o selo ainda
        assertNull(Frame.decode(bytes(0x00, 0x20, 0x01, 0x00, 0x07)))
    }

    @Test
    fun `selo obrigatorio em COMMAND e proibido em HELLO`() {
        assertFailsWith<IllegalArgumentException> { Frame(FrameType.COMMAND, ByteArray(0)) }
        assertFailsWith<IllegalArgumentException> { Frame(FrameType.COMMAND, ByteArray(0), ByteArray(15)) }
        assertFailsWith<IllegalArgumentException> { Frame(FrameType.HELLO, ByteArray(0), ByteArray(16)) }
    }

    @Test
    fun `corpo acima de 1024 bytes nao pode ser criado`() {
        assertFailsWith<IllegalArgumentException> { Frame(FrameType.HELLO, ByteArray(Protocol.MAX_BODY + 1)) }
    }

    @Test
    fun `cabecalho e o dado associado da sessao segura`() {
        val frame = Frame(FrameType.RESPONSE, ByteArray(5), ByteArray(16))
        assertContentEquals(bytes(0x00, 0x21, 0x05, 0x00), frame.header())
    }

    @Test
    fun `remontador junta um quadro recebido em pacotes de 20 bytes`() {
        val original = Frame(FrameType.EVENT, ByteArray(100) { it.toByte() }, ByteArray(16) { 9 })
        val assembler = FrameAssembler()
        val received = mutableListOf<Frame>()
        original.encode().toList().chunked(20).forEach { received += assembler.feed(it.toByteArray()) }
        assertEquals(listOf(original), received)
    }

    @Test
    fun `remontador separa dois quadros que chegam juntos`() {
        val a = Frame(FrameType.HELLO, bytes(1))
        val b = Frame(FrameType.PAIR_RESULT, bytes(2, 3))
        val frames = FrameAssembler().feed(a.encode() + b.encode())
        assertEquals(listOf(a, b), frames)
    }

    @Test
    fun `remontador entrega quadro quando o ultimo byte chega`() {
        val encoded = Frame(FrameType.HELLO, bytes(1, 2, 3)).encode()
        val assembler = FrameAssembler()
        assertTrue(assembler.feed(encoded.copyOfRange(0, encoded.size - 1)).isEmpty())
        assertEquals(1, assembler.feed(encoded.copyOfRange(encoded.size - 1, encoded.size)).size)
    }

    @Test
    fun `remontador descarta tudo e lanca erro diante de quadro invalido`() {
        val assembler = FrameAssembler()
        assertFailsWith<FrameException> { assembler.feed(bytes(0x00, 0x99, 0x00, 0x00)) }
        // depois do erro, o remontador esta limpo e aceita um quadro valido
        assertEquals(1, assembler.feed(Frame(FrameType.HELLO, ByteArray(0)).encode()).size)
    }

    @Test
    fun `codigos de erro e de tipo seguem a especificacao`() {
        assertEquals(0x04, ErrorCode.AUTH_FAILED.code)
        assertEquals(0x05, ErrorCode.REPLAY.code)
        assertEquals(ErrorCode.NOT_AUTHORIZED, ErrorCode.fromCode(0x03))
        assertNull(ErrorCode.fromCode(0x7E))
        assertEquals(FrameType.ERROR, FrameType.fromCode(0x7F))
    }
}
