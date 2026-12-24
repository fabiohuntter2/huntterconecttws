package com.fabiohuntter.huntter.core

import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Criterios de aceite da secao 10, com Controller e Node conversando por TCP de verdade. */
class LinkTest {
    private class FakeNode(val accept: Boolean = true) : NodeHandler {
        private var led = false; private var volume = 80; private var advance = 0; var code: String? = null
        @Volatile var playing = false
        val audio = CopyOnWriteArrayList<Pair<Long, Int>>()
        override fun info() = DeviceInfo(0, 1, 0, 0, Capability.LED or Capability.AUDIO, "Teste")
        override fun name() = "Caixa da Sala"
        override fun state() = DeviceState(1, led, false, 0)
        override fun setLed(on: Boolean) { led = on }
        override fun confirmPairing(peerName: String, code: String): Boolean { this.code = code; return accept }
        override fun audioStart() { playing = true }
        override fun audioStop() { playing = false }
        override fun audio(playAtUs: Long, pcm: ByteArray) { audio += playAtUs to pcm.size }
        override fun setVolume(percent: Int) { volume = percent }
        override fun setAdvance(ms: Int) { advance = ms }
        override fun audioState() = AudioState(playing, volume, advance, 0, -7, "JBL Ação")
    }

    private val servers = mutableListOf<NodeServer>()
    @AfterTest fun stop() = servers.forEach { it.close() }

    private fun server(node: NodeHandler, store: PeerStore = MemoryPeerStore(), id: Identity = Identity.generate(), clock: Clock = Clock.SYSTEM) =
        NodeServer(id, store, node, clock).also { it.start(0); servers += it }

    private fun error(block: () -> Unit) = assertFailsWith<FrameException> { block() }.error

    @Test fun `pareia com o mesmo codigo dos dois lados e executa todos os comandos`() {
        val node = FakeNode(); val store = MemoryPeerStore(); val s = server(node, store)
        val client = NodeClient(Identity.generate(), "Celular do Fábio")
        s.allowPairing()
        assertTrue(client.hello("127.0.0.1", s.port).pairing)
        var shown = ""
        val peer = client.pair("127.0.0.1", s.port) { name, code -> assertEquals("Caixa da Sala", name); shown = code; true }
        assertEquals(6, shown.length); assertEquals(shown, node.code)
        assertEquals("Celular do Fábio", store.all().single().name)
        client.open("127.0.0.1", s.port, peer).use { session ->
            assertEquals("Teste", session.info().model)
            session.setLed(true); assertTrue(session.state().ledOn); assertEquals(1, session.state().pairedCount)
            session.setVolume(33); session.setAdvance(-120)
            assertEquals(AudioState(false, 33, -120, 0, -7, "JBL Ação"), session.audioState())
            assertTrue(session.ping())
        }
        client.open("127.0.0.1", s.port, peer).use { assertTrue(it.ping()) } // reconexao sem novo pareamento
    }

    @Test fun `fora do modo de pareamento, recusado e nao autorizado`() {
        val id = Identity.generate(); val store = MemoryPeerStore()
        val s = server(FakeNode(accept = false), store, id)
        val client = NodeClient(Identity.generate(), "x")
        assertEquals(ErrorCode.NOT_PAIRING, error { client.pair("127.0.0.1", s.port) { _, _ -> true } })
        s.allowPairing()
        assertEquals(ErrorCode.REJECTED, error { client.pair("127.0.0.1", s.port) { _, _ -> true } })
        assertEquals(ErrorCode.NOT_PAIRING, error { client.pair("127.0.0.1", s.port) { _, _ -> true } }) // uma tentativa por abertura
        assertTrue(store.all().isEmpty())
        assertEquals(ErrorCode.NOT_AUTHORIZED, error { client.open("127.0.0.1", s.port, Peer(id.publicKey.toHex(), "n")) })
    }

    @Test fun `usuario do controller recusa e nada e gravado`() {
        val store = MemoryPeerStore(); val s = server(FakeNode(), store)
        s.allowPairing()
        assertEquals(ErrorCode.REJECTED, error { NodeClient(Identity.generate(), "x").pair("127.0.0.1", s.port) { _, _ -> false } })
        Thread.sleep(200)
        assertTrue(store.all().isEmpty())
    }

    @Test fun `modo de pareamento expira em 120 segundos`() {
        var now = 0L
        val s = server(FakeNode(), clock = { now })
        assertEquals(0, s.pairingSecondsLeft)
        s.allowPairing(); assertEquals(120, s.pairingSecondsLeft)
        now = 119_000_000; assertTrue(s.pairingMode)
        now = 120_000_000
        assertEquals(ErrorCode.NOT_PAIRING, error { NodeClient(Identity.generate(), "x").pair("127.0.0.1", s.port) { _, _ -> true } })
    }

    @Test fun `revogar derruba a sessao aberta e impede novas`() {
        val store = MemoryPeerStore(); val s = server(FakeNode(), store)
        val client = NodeClient(Identity.generate(), "x"); s.allowPairing()
        val peer = client.pair("127.0.0.1", s.port) { _, _ -> true }
        client.open("127.0.0.1", s.port, peer).use { session ->
            assertTrue(session.ping())
            store.remove(store.all().single().id)
            assertEquals(ErrorCode.NOT_AUTHORIZED, error { session.ping() })
        }
        assertEquals(ErrorCode.NOT_AUTHORIZED, error { client.open("127.0.0.1", s.port, peer) })
    }

    @Test fun `equipamento impostor na mesma porta e recusado`() {
        val client = NodeClient(Identity.generate(), "x")
        val real = server(FakeNode()); real.allowPairing()
        val peer = client.pair("127.0.0.1", real.port) { _, _ -> true }
        val fake = server(FakeNode()); fake.allowPairing(); client.pair("127.0.0.1", fake.port) { _, _ -> true }
        assertEquals(ErrorCode.AUTH_FAILED, error { client.open("127.0.0.1", fake.port, peer) })
    }

    @Test fun `quadro adulterado na sessao encerra com 0x04 e lixo nao derruba o servidor`() {
        val s = server(FakeNode()); val id = Identity.generate(); val client = NodeClient(id, "x"); s.allowPairing()
        val peer = client.pair("127.0.0.1", s.port) { _, _ -> true }
        Socket("127.0.0.1", s.port).use { it.getOutputStream().write(ByteArray(500) { 0x55 }) }
        client.open("127.0.0.1", s.port, peer).use { assertTrue(it.ping()) }
        Socket("127.0.0.1", s.port).use { raw ->
            val io = FrameStream(raw.getInputStream(), raw.getOutputStream()); io.read()
            val eph = Crypto.randomBytes(32); val pub = Crypto.x25519Public(eph); val nonce = Crypto.randomBytes(16)
            val init = id.deviceId + pub + nonce + id.sign(SessionKeys.initMessage(id.deviceId, pub, nonce, peer.id.hexToBytes()))
            io.write(Frame(FrameType.SESSION_INIT, init)); io.expect(FrameType.SESSION_ACCEPT)
            io.write(Frame(FrameType.COMMAND, le64(0) + ByteArray(4), ByteArray(16)))
            assertEquals(ErrorCode.AUTH_FAILED, error { io.expect(FrameType.RESPONSE) })
        }
    }

    @Test fun `audio so de quem iniciou e para quando a conexao cai`() {
        val node = FakeNode(); val s = server(node); val client = NodeClient(Identity.generate(), "x"); s.allowPairing()
        val peer = client.pair("127.0.0.1", s.port) { _, _ -> true }
        val a = client.open("127.0.0.1", s.port, peer); val b = client.open("127.0.0.1", s.port, peer)
        a.audioStart(); b.sendAudio(1, ByteArray(3840)); b.ping(); assertTrue(node.audio.isEmpty())
        a.sendAudio(42, ByteArray(3840)); a.ping(); assertEquals(listOf(42L to 3840), node.audio.toList())
        a.close(); b.use { repeat(50) { if (node.playing) Thread.sleep(20) }; assertEquals(false, node.playing) }
    }

    @Test fun `controller nao remove os outros`() {
        val store = MemoryPeerStore(); val s = server(FakeNode(), store); val id = Identity.generate(); val client = NodeClient(id, "x"); s.allowPairing()
        val peer = client.pair("127.0.0.1", s.port) { _, _ -> true }
        client.open("127.0.0.1", s.port, peer).use { it.forgetMe() }
        assertNull(store.find(id.deviceId.toHex()))
    }

    @Test fun `vetores fixos do protocolo para o firmware`() {
        // Entradas fixas: qualquer mudanca de formato quebra este teste e exige mudar o firmware junto.
        val c = Identity(ByteArray(32) { 1 }); val n = Identity(ByteArray(32) { 2 })
        val ec = ByteArray(32) { 3 }; val en = ByteArray(32) { 4 }; val nc = ByteArray(16) { 5 }; val nn = ByteArray(16) { 6 }
        val ecP = Crypto.x25519Public(ec); val enP = Crypto.x25519Public(en)
        val req = PairHalf(c.publicKey, ecP, Pairing.commitment(nc, c.publicKey, ecP), "App").toBody()
        val res = PairHalf(n.publicKey, enP, nn, "Link").toBody()
        val sec = Pairing.secrets(Crypto.x25519(ec, enP), req, res, nc)
        assertEquals(sec.code, Pairing.secrets(Crypto.x25519(en, ecP), req, res, nc).code)
        val init = c.deviceId + ecP + nc + c.sign(SessionKeys.initMessage(c.deviceId, ecP, nc, n.deviceId))
        val acc = enP + nn + n.sign(SessionKeys.acceptMessage(init, enP, nn, n.deviceId))
        val (c2n, n2c) = SessionKeys.derive(Crypto.x25519(ec, enP), nc, nn, init, acc)
        val frame = SecureChannel(c2n, n2c).seal(FrameType.COMMAND, Command.setLed(7, true).toBody()).encode()
        val actual = listOf(sec.code, sec.controllerMac.toHex(), sec.nodeMac.toHex(), c2n.toHex(), n2c.toHex(), frame.toHex())
        val expected = javaClass.getResource("/vetores-v0.txt")!!.readText().trim().lines()
        assertEquals(expected, actual)
    }
}
