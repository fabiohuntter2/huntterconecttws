package com.fabiohuntter.huntter.core

import java.io.Closeable
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Relogio monotonico em microssegundos. */
fun interface Clock {
    fun nowUs(): Long

    companion object { val SYSTEM = Clock { System.nanoTime() / 1000 } }
}

/** Le e escreve quadros num fluxo de bytes (TCP hoje; outros transportes podem reaproveitar). */
class FrameStream(private val input: InputStream, private val output: OutputStream) {
    fun write(frame: Frame) { output.write(frame.encode()); output.flush() }

    fun read(): Frame {
        val header = readFully(Protocol.HEADER_SIZE)
        // decode valida versao, tipo e tamanho antes de lermos o corpo.
        Frame.decode(header)?.let { return it.first }
        val type = FrameType.fromCode(header.u8(1))!!
        return Frame.decode(header + readFully(header.u16(2) + if (type.hasTag) Protocol.TAG_SIZE else 0))!!.first
    }

    fun expect(type: FrameType): Frame {
        val f = read()
        if (f.type == type) return f
        if (f.type == FrameType.ERROR || f.type == FrameType.PAIR_RESULT) {
            val code = f.body.firstOrNull()?.let { ErrorCode.fromCode(it.toInt() and 0xFF) }
            if (code != null) throw FrameException(code, "o equipamento respondeu $code")
        }
        throw FrameException(ErrorCode.INVALID_FRAME, "esperava $type e veio ${f.type}")
    }

    private fun readFully(n: Int): ByteArray {
        val out = ByteArray(n)
        var got = 0
        while (got < n) {
            val r = input.read(out, got, n - got)
            if (r < 0) throw EOFException("conexao encerrada")
            got += r
        }
        return out
    }
}

/** O que o equipamento (Node) sabe fazer. As chamadas vem de threads da rede. */
interface NodeHandler {
    fun info(): DeviceInfo
    fun name(): String
    fun state(): DeviceState
    fun setLed(on: Boolean)
    /** Mostra o codigo e espera o usuario; true = confirmado. Deve desistir sozinho no fim do prazo. */
    fun confirmPairing(peerName: String, code: String): Boolean
    fun peersChanged() {}
    fun audioStart()
    fun audioStop()
    fun audio(playAtUs: Long, pcm: ByteArray)
    fun setVolume(percent: Int)
    fun setAdvance(ms: Int)
    fun audioState(): AudioState
}

/** Servidor do equipamento: aceita conexoes TCP, pareia e executa comandos autenticados. */
class NodeServer(
    private val identity: Identity,
    private val peers: PeerStore,
    private val handler: NodeHandler,
    private val clock: Clock = Clock.SYSTEM,
) : Closeable {
    private val connections = ConcurrentHashMap.newKeySet<Socket>()
    private val active = AtomicInteger()
    private val pairingLock = Any()
    @Volatile private var pairingUntilUs = Long.MIN_VALUE
    @Volatile private var server: ServerSocket? = null
    /** Quem esta transmitindo agora: so uma sessao de cada vez entrega audio. */
    private val audioLock = Any()
    private var audioOwner: Any? = null

    val port: Int get() = server?.localPort ?: -1
    val pairingMode: Boolean get() = clock.nowUs() < pairingUntilUs
    val pairingSecondsLeft: Int get() = if (pairingMode) ((pairingUntilUs - clock.nowUs() + 999_999) / 1_000_000).toInt() else 0

    fun allowPairing(seconds: Int = PAIRING_SECONDS) { pairingUntilUs = clock.nowUs() + seconds * 1_000_000L }
    fun stopPairing() { pairingUntilUs = Long.MIN_VALUE }

    fun start(port: Int = DEFAULT_PORT) {
        val s = ServerSocket()
        s.reuseAddress = true
        try { s.bind(InetSocketAddress(port)) } catch (e: Exception) {
            if (port == 0) { s.close(); throw e }
            s.bind(InetSocketAddress(0)) // porta padrao ocupada: usa uma livre; o mDNS informa qual
        }
        server = s
        thread(name = "huntter-accept", isDaemon = true) {
            while (!s.isClosed) {
                val c = try { s.accept() } catch (_: Exception) { break }
                if (active.get() >= MAX_CONNECTIONS) { c.close(); continue }
                active.incrementAndGet()
                connections += c
                thread(name = "huntter-node", isDaemon = true) {
                    try { c.use { serve(it) } } catch (_: Exception) { } finally { connections -= c; active.decrementAndGet() }
                }
            }
        }
    }

    private fun serve(socket: Socket) {
        socket.tcpNoDelay = true
        socket.soTimeout = HANDSHAKE_TIMEOUT_MS
        val io = FrameStream(socket.getInputStream(), socket.getOutputStream())
        try {
            io.write(Hello(identity.deviceId.toHex(), pairingMode, handler.name()).toFrame())
            val first = io.read()
            when (first.type) {
                FrameType.PAIR_REQUEST -> pair(io, first)
                FrameType.SESSION_INIT -> session(socket, io, first)
                else -> throw FrameException(ErrorCode.NOT_AUTHORIZED, "sessao nao aberta")
            }
        } catch (e: FrameException) {
            runCatching { io.write(Frame(FrameType.ERROR, byteArrayOf(e.error.code.toByte()))) }
        }
    }

    private fun pair(io: FrameStream, request: Frame) = synchronized(pairingLock) {
        if (!pairingMode) throw FrameException(ErrorCode.NOT_PAIRING, "fora do modo de pareamento")
        val c = PairHalf.from(request.body, 32)
        val peer = Peer(c.identity.toHex(), c.name)
        fun checkLimit() {
            if (peers.find(peer.id) == null && peers.all().size >= MAX_PEERS) throw FrameException(ErrorCode.PAIRED_LIMIT, "lista cheia")
        }
        checkLimit()
        val eph = Crypto.randomBytes(32)
        val response = PairHalf(identity.publicKey, Crypto.x25519Public(eph), Crypto.randomBytes(16), handler.name()).toBody()
        io.write(Frame(FrameType.PAIR_RESPONSE, response))

        val nonce = io.expect(FrameType.PAIR_REVEAL).body
        if (nonce.size != 16 || !MessageDigest.isEqual(c.value, Pairing.commitment(nonce, c.identity, c.ephemeral)))
            throw FrameException(ErrorCode.AUTH_FAILED, "compromisso nao confere")
        val secrets = Pairing.secrets(Crypto.x25519(eph, c.ephemeral), request.body, response, nonce)

        // Uma tentativa por abertura do modo de pareamento: impede ficar tentando codigos.
        val deadline = pairingUntilUs
        stopPairing()
        val accepted = handler.confirmPairing(c.name, secrets.code) && clock.nowUs() < deadline
        if (!accepted) {
            io.write(Frame(FrameType.PAIR_RESULT, byteArrayOf(ErrorCode.REJECTED.code.toByte())))
            return@synchronized
        }
        // O usuario do outro lado pode demorar um pouco mais para confirmar.
        val confirm = io.expect(FrameType.PAIR_CONFIRM).body
        if (!MessageDigest.isEqual(confirm, secrets.controllerMac)) throw FrameException(ErrorCode.AUTH_FAILED, "confirmacao nao confere")
        checkLimit()
        peers.add(peer)
        io.write(Frame(FrameType.PAIR_CONFIRM, secrets.nodeMac))
        io.write(Frame(FrameType.PAIR_RESULT, byteArrayOf(0)))
        handler.peersChanged()
    }

    private fun session(socket: Socket, io: FrameStream, init: Frame) {
        val r = ByteReader(init.body)
        val id = r.take(16); val ephC = r.take(32); val nonceC = r.take(16); val signature = r.take(64); r.end()
        val peer = peers.find(id.toHex()) ?: throw FrameException(ErrorCode.NOT_AUTHORIZED, "nao pareado")
        if (!Crypto.verify(peer.publicKey, SessionKeys.initMessage(id, ephC, nonceC, identity.deviceId), signature))
            throw FrameException(ErrorCode.AUTH_FAILED, "assinatura invalida")
        val eph = Crypto.randomBytes(32)
        val ephN = Crypto.x25519Public(eph)
        val nonceN = Crypto.randomBytes(16)
        val accept = ephN + nonceN + identity.sign(SessionKeys.acceptMessage(init.body, ephN, nonceN, identity.deviceId))
        val (c2n, n2c) = SessionKeys.derive(Crypto.x25519(eph, ephC), nonceC, nonceN, init.body, accept)
        val channel = SecureChannel(sendKey = n2c, receiveKey = c2n)
        io.write(Frame(FrameType.SESSION_ACCEPT, accept))
        socket.soTimeout = SESSION_TIMEOUT_MS

        val token = Any()
        try {
            while (true) {
                val frame = io.read()
                val receivedUs = clock.nowUs()
                val plain = channel.open(frame)
                // Revogar vale na hora, inclusive para sessoes ja abertas.
                if (peers.find(peer.id) == null) throw FrameException(ErrorCode.NOT_AUTHORIZED, "revogado")
                when (frame.type) {
                    FrameType.AUDIO -> if (plain.size > 8 && (plain.size - 8) % 4 == 0)
                        synchronized(audioLock) { if (audioOwner === token) handler.audio(plain.i64(0), plain.copyOfRange(8, plain.size)) }
                    FrameType.COMMAND -> io.write(channel.seal(FrameType.RESPONSE, execute(plain, peer, token, receivedUs)))
                    else -> throw FrameException(ErrorCode.INVALID_FRAME, "tipo inesperado na sessao")
                }
            }
        } finally {
            synchronized(audioLock) { if (audioOwner === token) { audioOwner = null; handler.audioStop() } }
        }
    }

    private fun execute(body: ByteArray, peer: Peer, token: Any, receivedUs: Long): ByteArray {
        val cmd = try { Command.fromBody(body) } catch (e: FrameException) {
            if (body.size < 4) throw e
            // Repete id e operacao recebidos, mesmo quando a operacao nao existe.
            return body.copyOf(4) + e.error.code.toByte()
        }
        val data: ByteArray = when (cmd.operation) {
            Operation.GET_INFO -> handler.info().toBytes()
            Operation.GET_STATE -> handler.state().copy(pairingMode = pairingMode, pairedCount = peers.all().size).toBytes()
            Operation.SET_LED -> { handler.setLed(cmd.args.u8(0) == 1); ByteArray(0) }
            Operation.PING -> cmd.args
            Operation.FORGET_PAIRING -> {
                // Cada Controller so pode remover a si mesmo; remover os outros e feito no proprio equipamento.
                if (cmd.args.toHex() != peer.id) return Response.failure(cmd.id, cmd.operation, ErrorCode.NOT_AUTHORIZED).toBody()
                peers.remove(peer.id); handler.peersChanged(); ByteArray(0)
            }
            Operation.AUDIO_START -> { synchronized(audioLock) { audioOwner = token; handler.audioStart() }; ByteArray(0) }
            Operation.AUDIO_STOP -> { synchronized(audioLock) { if (audioOwner === token) { audioOwner = null; handler.audioStop() } }; ByteArray(0) }
            Operation.SET_VOLUME -> { handler.setVolume(cmd.args.u8(0)); ByteArray(0) }
            Operation.SET_DELAY -> { handler.setAdvance(cmd.args.u16(0).toShort().toInt()); ByteArray(0) }
            Operation.TIME_SYNC -> le64(receivedUs) + le64(clock.nowUs())
            Operation.GET_AUDIO -> handler.audioState().toBytes()
        }
        return Response.ok(cmd.id, cmd.operation, data).toBody()
    }

    override fun close() {
        runCatching { server?.close() }
        connections.forEach { runCatching { it.close() } }
    }

    companion object {
        const val DEFAULT_PORT = 47800
        const val SERVICE_TYPE = "_huntter._tcp"
        const val PAIRING_SECONDS = 120
        const val MAX_PEERS = 8
        private const val MAX_CONNECTIONS = 20
        private const val HANDSHAKE_TIMEOUT_MS = PAIRING_SECONDS * 1000
        private const val SESSION_TIMEOUT_MS = 30_000
    }
}

/** Lado do app (Controller). Todas as chamadas bloqueiam: use fora da thread da tela. */
class NodeClient(private val identity: Identity, private val name: String) {

    private fun <T> connected(host: String, port: Int, keepOpen: Boolean = false, block: (Socket, FrameStream, Hello) -> T): T {
        val socket = Socket()
        var ok = false
        try {
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(host, port), 4000)
            socket.soTimeout = 6000
            val io = FrameStream(socket.getInputStream(), socket.getOutputStream())
            return block(socket, io, Hello.from(io.expect(FrameType.HELLO))).also { ok = true }
        } finally {
            if (!ok || !keepOpen) runCatching { socket.close() }
        }
    }

    fun hello(host: String, port: Int): Hello = connected(host, port) { _, _, h -> h }

    /** [confirm] mostra o codigo e devolve true se o usuario disse que e igual nos dois aparelhos. */
    fun pair(host: String, port: Int, confirm: (nodeName: String, code: String) -> Boolean): Peer = connected(host, port) { socket, io, hello ->
        val eph = Crypto.randomBytes(32)
        val ephPub = Crypto.x25519Public(eph)
        val nonce = Crypto.randomBytes(16)
        val request = PairHalf(identity.publicKey, ephPub, Pairing.commitment(nonce, identity.publicKey, ephPub), name).toBody()
        io.write(Frame(FrameType.PAIR_REQUEST, request))
        val response = io.expect(FrameType.PAIR_RESPONSE).body
        val n = PairHalf.from(response, 16)
        val peer = Peer(n.identity.toHex(), n.name)
        if (peer.id != hello.deviceId) throw FrameException(ErrorCode.AUTH_FAILED, "identidade nao confere")
        io.write(Frame(FrameType.PAIR_REVEAL, nonce))
        val secrets = Pairing.secrets(Crypto.x25519(eph, n.ephemeral), request, response, nonce)
        if (!confirm(n.name, secrets.code)) throw FrameException(ErrorCode.REJECTED, "recusado neste aparelho")
        socket.soTimeout = NodeServer.PAIRING_SECONDS * 1000
        io.write(Frame(FrameType.PAIR_CONFIRM, secrets.controllerMac))
        if (!MessageDigest.isEqual(io.expect(FrameType.PAIR_CONFIRM).body, secrets.nodeMac))
            throw FrameException(ErrorCode.AUTH_FAILED, "confirmacao nao confere")
        peer
    }

    fun open(host: String, port: Int, peer: Peer): NodeSession = connected(host, port, keepOpen = true) { socket, io, _ ->
        val eph = Crypto.randomBytes(32)
        val ephC = Crypto.x25519Public(eph)
        val nonceC = Crypto.randomBytes(16)
        val nodeId = peer.id.hexToBytes()
        val init = identity.deviceId + ephC + nonceC + identity.sign(SessionKeys.initMessage(identity.deviceId, ephC, nonceC, nodeId))
        io.write(Frame(FrameType.SESSION_INIT, init))
        val accept = io.expect(FrameType.SESSION_ACCEPT).body
        val r = ByteReader(accept)
        val ephN = r.take(32); val nonceN = r.take(16); val signature = r.take(64); r.end()
        if (!Crypto.verify(peer.publicKey, SessionKeys.acceptMessage(init, ephN, nonceN, nodeId), signature))
            throw FrameException(ErrorCode.AUTH_FAILED, "este nao e o equipamento pareado")
        val (c2n, n2c) = SessionKeys.derive(Crypto.x25519(eph, ephN), nonceC, nonceN, init, accept)
        NodeSession(socket, io, SecureChannel(sendKey = c2n, receiveKey = n2c), identity.deviceId)
    }
}

/** Sessao segura aberta com um equipamento. */
class NodeSession internal constructor(
    private val socket: Socket,
    private val io: FrameStream,
    private val channel: SecureChannel,
    private val ownId: ByteArray,
) : Closeable {
    private var nextId = 0

    @Synchronized
    private fun request(make: (Int) -> Command): Response {
        val cmd = make(nextId)
        nextId = (nextId + 1) and 0xFFFF
        io.write(channel.seal(FrameType.COMMAND, cmd.toBody()))
        val response = Response.fromBody(channel.open(io.expect(FrameType.RESPONSE)))
        if (response.id != cmd.id || response.operation != cmd.operation) throw FrameException(ErrorCode.INVALID_FRAME, "resposta trocada")
        response.error?.let { throw FrameException(it, "o equipamento recusou ${cmd.operation}") }
        if (!response.isOk) throw FrameException(ErrorCode.INVALID_FRAME, "erro ${response.status}")
        return response
    }

    fun info() = DeviceInfo.fromBytes(request { Command.getInfo(it) }.data)
    fun state() = DeviceState.fromBytes(request { Command.getState(it) }.data)
    fun audioState() = AudioState.fromBytes(request { Command.getAudio(it) }.data)
    fun setLed(on: Boolean) { request { Command.setLed(it, on) } }
    fun setVolume(percent: Int) { request { Command.setVolume(it, percent) } }
    fun setAdvance(ms: Int) { request { Command.setDelay(it, ms) } }
    fun audioStart() { request { Command.audioStart(it) } }
    fun audioStop() { request { Command.audioStop(it) } }
    fun forgetMe() { request { Command.forgetPairing(it, ownId) } }
    fun ping(): Boolean = Crypto.randomBytes(4).let { e -> request { Command.ping(it, e) }.data.contentEquals(e) }

    /** Uma medida do relogio do equipamento (metodo do NTP). */
    fun measureClock(clock: Clock): ClockSync.Sample {
        val t0 = clock.nowUs()
        val d = request { Command.timeSync(it) }.data
        val t3 = clock.nowUs()
        if (d.size != 16) throw FrameException(ErrorCode.INVALID_FRAME, "TIME_SYNC invalido")
        val t1 = d.i64(0); val t2 = d.i64(8)
        return ClockSync.Sample(offsetUs = ((t1 - t0) + (t2 - t3)) / 2, roundTripUs = (t3 - t0) - (t2 - t1))
    }

    /** [playAtUs] ja no relogio do equipamento. */
    @Synchronized
    fun sendAudio(playAtUs: Long, pcm: ByteArray) { io.write(channel.seal(FrameType.AUDIO, le64(playAtUs) + pcm)) }

    override fun close() { runCatching { socket.close() } }
}

/** Diferenca entre dois relogios: usa a medida com a menor ida e volta da janela (a menos distorcida pela rede). */
class ClockSync(private val window: Int = 12) {
    data class Sample(val offsetUs: Long, val roundTripUs: Long)

    private val samples = ArrayDeque<Sample>()

    @Synchronized fun add(s: Sample) { samples.addLast(s); if (samples.size > window) samples.removeFirst() }
    @get:Synchronized val offsetUs: Long? get() = samples.minByOrNull { it.roundTripUs }?.offsetUs
    @get:Synchronized val bestRoundTripUs: Long? get() = samples.minOfOrNull { it.roundTripUs }
}
