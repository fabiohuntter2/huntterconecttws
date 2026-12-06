package com.fabiohuntter.huntter.core

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MessagesTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private fun assertError(expected: ErrorCode, block: () -> Unit) {
        assertEquals(expected, assertFailsWith<FrameException> { block() }.error)
    }

    // ───── COMMAND: layout exato ─────

    @Test
    fun `GET_INFO tem id operacao e nenhum argumento`() {
        assertContentEquals(bytes(0x34, 0x12, 0x01, 0x00), Command.getInfo(0x1234).toBody())
    }

    @Test
    fun `SET_LED liga e desliga com 1 byte`() {
        assertContentEquals(bytes(0x01, 0x00, 0x10, 0x00, 0x01), Command.setLed(1, true).toBody())
        assertContentEquals(bytes(0x01, 0x00, 0x10, 0x00, 0x00), Command.setLed(1, false).toBody())
    }

    @Test
    fun `PING leva 4 bytes de eco e FORGET_PAIRING leva 16`() {
        assertContentEquals(bytes(0x02, 0x00, 0x11, 0x00, 1, 2, 3, 4), Command.ping(2, bytes(1, 2, 3, 4)).toBody())
        val deviceId = ByteArray(16) { (it + 1).toByte() }
        val body = Command.forgetPairing(3, deviceId).toBody()
        assertEquals(4 + 16, body.size)
        assertEquals(0x20, body[2].toInt())
    }

    @Test
    fun `ida e volta de todos os comandos`() {
        val all = listOf(
            Command.getInfo(0), Command.getState(65535), Command.setLed(7, true),
            Command.ping(8, bytes(9, 8, 7, 6)), Command.forgetPairing(9, ByteArray(16) { 5 })
        )
        for (c in all) assertEquals(c, Command.fromBody(c.toBody()), "operacao ${c.operation}")
    }

    @Test
    fun `comando com id fora do intervalo nao pode ser criado`() {
        assertFailsWith<IllegalArgumentException> { Command.getInfo(-1) }
        assertFailsWith<IllegalArgumentException> { Command.getInfo(65536) }
        assertFailsWith<IllegalArgumentException> { Command.ping(1, ByteArray(3)) }
        assertFailsWith<IllegalArgumentException> { Command.forgetPairing(1, ByteArray(15)) }
    }

    // ───── COMMAND: entradas invalidas recebidas pela rede ─────

    @Test
    fun `operacao desconhecida gera erro 0x06`() {
        assertError(ErrorCode.UNKNOWN_OPERATION) { Command.fromBody(bytes(0, 0, 0x99, 0x00)) }
    }

    @Test
    fun `corpo curto gera erro 0x07`() {
        assertError(ErrorCode.INVALID_ARGUMENTS) { Command.fromBody(bytes(0, 0, 1)) }
    }

    @Test
    fun `argumentos fora do esperado geram erro 0x07`() {
        assertError(ErrorCode.INVALID_ARGUMENTS) { Command.fromBody(bytes(0, 0, 0x01, 0x00, 0xFF)) } // GET_INFO com argumento
        assertError(ErrorCode.INVALID_ARGUMENTS) { Command.fromBody(bytes(0, 0, 0x10, 0x00)) }       // SET_LED sem argumento
        assertError(ErrorCode.INVALID_ARGUMENTS) { Command.fromBody(bytes(0, 0, 0x10, 0x00, 2)) }    // SET_LED com valor 2
        assertError(ErrorCode.INVALID_ARGUMENTS) { Command.fromBody(bytes(0, 0, 0x11, 0x00, 1, 2, 3)) } // PING com 3 bytes
        assertError(ErrorCode.INVALID_ARGUMENTS) { Command.fromBody(bytes(0, 0, 0x20, 0x00) + ByteArray(15)) }
    }

    // ───── RESPONSE ─────

    @Test
    fun `resposta de sucesso tem status zero e dados`() {
        val r = Response.ok(0x0102, Operation.PING, bytes(1, 2, 3, 4))
        assertContentEquals(bytes(0x02, 0x01, 0x11, 0x00, 0x00, 1, 2, 3, 4), r.toBody())
        assertTrue(r.isOk)
        assertNull(r.error)
    }

    @Test
    fun `resposta de erro leva o codigo e nenhum dado`() {
        val r = Response.failure(5, Operation.SET_LED, ErrorCode.NOT_AUTHORIZED)
        assertContentEquals(bytes(0x05, 0x00, 0x10, 0x00, 0x03), r.toBody())
        assertFalse(r.isOk)
        assertEquals(ErrorCode.NOT_AUTHORIZED, r.error)
    }

    @Test
    fun `ida e volta de respostas`() {
        for (r in listOf(Response.ok(1, Operation.SET_LED), Response.failure(2, Operation.PING, ErrorCode.REPLAY))) {
            assertEquals(r, Response.fromBody(r.toBody()))
        }
    }

    @Test
    fun `resposta de erro com dados e recusada`() {
        assertError(ErrorCode.INVALID_ARGUMENTS) { Response.fromBody(bytes(0, 0, 0x10, 0x00, 0x03, 0xAA)) }
    }

    @Test
    fun `resposta curta ou de operacao desconhecida e recusada`() {
        assertError(ErrorCode.INVALID_ARGUMENTS) { Response.fromBody(bytes(0, 0, 0x10, 0x00)) }
        assertError(ErrorCode.UNKNOWN_OPERATION) { Response.fromBody(bytes(0, 0, 0x99, 0x00, 0x00)) }
    }

    // ───── dados de GET_INFO e GET_STATE ─────

    @Test
    fun `GET_INFO tem o layout da secao 8-4`() {
        val info = DeviceInfo(0, 1, 2, 3, 0x04030201L, "Link")
        // protocolo, fw 1.2.3, capacidades LE (01 02 03 04), tamanho 4, "Link"
        assertContentEquals(bytes(0, 1, 2, 3, 1, 2, 3, 4, 4, 'L'.code, 'i'.code, 'n'.code, 'k'.code), info.toBytes())
        assertEquals(info, DeviceInfo.fromBytes(info.toBytes()))
    }

    @Test
    fun `modelo com acento usa UTF-8 e respeita o limite de 32 bytes`() {
        val info = DeviceInfo(0, 0, 1, 0, 0xFFFFFFFFL, "Conexão")
        assertEquals(info, DeviceInfo.fromBytes(info.toBytes()))
        assertFailsWith<IllegalArgumentException> { DeviceInfo(0, 0, 0, 0, 0, "x".repeat(33)).toBytes() }
    }

    @Test
    fun `GET_INFO com tamanho inconsistente e recusado`() {
        assertError(ErrorCode.INVALID_ARGUMENTS) { DeviceInfo.fromBytes(bytes(0, 1, 2, 3, 0, 0, 0, 0)) }          // curto
        assertError(ErrorCode.INVALID_ARGUMENTS) { DeviceInfo.fromBytes(bytes(0, 1, 2, 3, 0, 0, 0, 0, 5, 65)) }    // diz 5, tem 1
        assertError(ErrorCode.INVALID_ARGUMENTS) { DeviceInfo.fromBytes(bytes(0, 1, 2, 3, 0, 0, 0, 0, 33) + ByteArray(33)) }
    }

    @Test
    fun `GET_STATE tem 7 bytes e ida e volta`() {
        val state = DeviceState(0x01020304L, ledOn = true, pairingMode = false, pairedCount = 3)
        assertContentEquals(bytes(4, 3, 2, 1, 1, 0, 3), state.toBytes())
        assertEquals(state, DeviceState.fromBytes(state.toBytes()))
    }

    @Test
    fun `GET_STATE invalido e recusado`() {
        assertError(ErrorCode.INVALID_ARGUMENTS) { DeviceState.fromBytes(ByteArray(6)) }
        assertError(ErrorCode.INVALID_ARGUMENTS) { DeviceState.fromBytes(bytes(0, 0, 0, 0, 2, 0, 0)) }
        assertFailsWith<IllegalArgumentException> { DeviceState(-1, false, false, 0).toBytes() }
    }

    // ───── integracao com o quadro ─────

    @Test
    fun `comando passa pelo quadro COMMAND com selo e volta igual`() {
        val tag = ByteArray(16) { 0x5A }
        val command = Command.setLed(42, true)
        val encoded = Frame(FrameType.COMMAND, command.toBody(), tag).encode()
        val frames = FrameAssembler().feed(encoded)
        assertEquals(1, frames.size)
        assertEquals(command, Command.fromBody(frames[0].body))
    }
}
