package com.fabiohuntter.huntter.core

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Vetores oficiais das RFCs (secao 9 da especificacao). */
class CryptoTest {
    @Test fun `X25519 RFC 7748 secao 6_1`() {
        val a = "77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a".hexToBytes()
        val b = "5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb".hexToBytes()
        assertEquals("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a", Crypto.x25519Public(a).toHex())
        assertEquals("4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742", Crypto.x25519(a, Crypto.x25519Public(b)).toHex())
    }

    @Test fun `X25519 recusa chave publica degenerada`() {
        assertEquals(ErrorCode.AUTH_FAILED, assertFailsWith<FrameException> { Crypto.x25519(Crypto.randomBytes(32), ByteArray(32)) }.error)
    }

    @Test fun `Ed25519 RFC 8032 teste 2`() {
        val seed = "4ccd089b28ff96da9db6c346ec114e0f5b8a319f35aba624da8cf6ed4fb8a6fb".hexToBytes()
        assertEquals("3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c", Crypto.ed25519Public(seed).toHex())
        val sig = Crypto.sign(seed, byteArrayOf(0x72))
        assertEquals("92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00", sig.toHex())
        assertTrue(Crypto.verify(Crypto.ed25519Public(seed), byteArrayOf(0x72), sig))
        assertFalse(Crypto.verify(Crypto.ed25519Public(seed), byteArrayOf(0x73), sig))
    }

    @Test fun `HKDF RFC 5869 teste 1`() {
        assertEquals(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865",
            Crypto.hkdf(ByteArray(22) { 0x0b }, "000102030405060708090a0b0c".hexToBytes(), "f0f1f2f3f4f5f6f7f8f9".hexToBytes(), 42).toHex(),
        )
    }

    @Test fun `ChaCha20-Poly1305 RFC 8439 secao 2_8_2`() {
        val key = ByteArray(32) { (0x80 + it).toByte() }
        val nonce = "070000004041424344454647".hexToBytes()
        val aad = "50515253c0c1c2c3c4c5c6c7".hexToBytes()
        val plain = "Ladies and Gentlemen of the class of '99: If I could offer you only one tip for the future, sunscreen would be it.".toByteArray()
        val sealed = Crypto.seal(key, nonce, aad, plain)
        assertEquals("d31a8d34648e60db7b86afbc53ef7ec2", sealed.copyOf(16).toHex())
        assertEquals("1ae10b594f09e26a7e902ecbd0600691", sealed.copyOfRange(plain.size, sealed.size).toHex())
        assertContentEquals(plain, Crypto.open(key, nonce, aad, sealed))
    }

    @Test fun `cada bit trocado no quadro e recusado e repeticao da 0x05`() {
        val k1 = Crypto.randomBytes(32); val k2 = Crypto.randomBytes(32)
        val a = SecureChannel(k1, k2); val b = SecureChannel(k2, k1)
        val frame = a.seal(FrameType.COMMAND, Command.setLed(1, true).toBody())
        val bytes = frame.encode()
        for (i in 32 until bytes.size * 8) { // depois do cabecalho
            val bad = bytes.copyOf().also { it[i / 8] = (it[i / 8].toInt() xor (1 shl (i % 8))).toByte() }
            assertFailsWith<FrameException> { b.open(Frame.decode(bad)!!.first) }
        }
        assertFailsWith<FrameException> { b.open(Frame(FrameType.RESPONSE, frame.body, frame.tag)) } // tipo trocado
        assertEquals(Command.setLed(1, true), Command.fromBody(b.open(frame)))
        assertEquals(ErrorCode.REPLAY, assertFailsWith<FrameException> { b.open(frame) }.error)
    }
}
