package com.fabiohuntter.huntter.core

import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AudioTest {
    /**
     * Alto-falante simulado: relogio de audio proprio (com desvio em ppm) e atraso fixo.
     * Anota em que instante real cada clique soou.
     */
    private class FakeSpeaker(private val clock: Clock, private val latencyUs: Long, ppm: Int = 0) : PcmSink {
        private val rate = AudioFormat48.SAMPLE_RATE * (1 + ppm / 1e6)
        private val start = System.nanoTime() / 1000
        private val localStart = clock.nowUs()
        private var written = 0L
        private var quiet = 0
        val clicks = CopyOnWriteArrayList<Long>()
        override fun write(pcm: ByteArray) {
            for (f in 0 until pcm.size / 4) {
                val v = abs((pcm[4 * f].toInt() and 0xFF) or (pcm[4 * f + 1].toInt() shl 8))
                if (v > 1500 && quiet > 24_000) clicks += start + ((written + f) * 1e6 / rate).toLong() + latencyUs
                if (v > 1500) quiet = 0 else quiet++
            }
            written += pcm.size / 4
            val ahead = (written * 1e6 / rate).toLong() - (System.nanoTime() / 1000 - start) - 60_000
            if (ahead > 0) Thread.sleep(ahead / 1000)
        }
        override fun nextFrameTimeUs() = localStart + (written * 1e6 / rate).toLong() + latencyUs
        override fun close() {}
    }

    private class SpeakerNode(clock: Clock, latencyUs: Long, ppm: Int) : NodeHandler {
        val speaker = FakeSpeaker(clock, latencyUs, ppm); val player = SyncPlayer(speaker)
        override fun info() = DeviceInfo(0, 1, 0, 0, Capability.AUDIO, "Sim")
        override fun name() = "Sim"
        override fun state() = DeviceState(0, false, false, 0)
        override fun setLed(on: Boolean) {}
        override fun confirmPairing(peerName: String, code: String) = true
        override fun audioStart() {}
        override fun audioStop() = player.clear()
        override fun audio(playAtUs: Long, pcm: ByteArray) = player.offer(playAtUs, pcm)
        override fun setVolume(percent: Int) {}
        override fun setAdvance(ms: Int) { player.advanceMs = ms }
        override fun audioState() = AudioState(true, 100, 0, player.lateBlocks, player.syncErrorUs, "Sim")
    }

    /** Dois equipamentos com relogios, atrasos e cristais diferentes tocam o mesmo clique juntos. */
    @Test fun `duas caixas diferentes tocam sincronizadas pela rede`() {
        val clockA = Clock { System.nanoTime() / 1000 + 987_654_321 }
        val clockB = Clock { System.nanoTime() / 1000 - 5_000_000_000 }
        val a = SpeakerNode(clockA, 30_000, +200); val b = SpeakerNode(clockB, 180_000, -200)
        val id = Identity.generate(); val client = NodeClient(id, "app")
        val servers = listOf(a to clockA, b to clockB).map { (n, c) -> NodeServer(Identity.generate(), MemoryPeerStore(), n, c).also { it.start(0); it.allowPairing() } }
        val targets = servers.map { s ->
            val peer = client.pair("127.0.0.1", s.port) { _, _ -> true }
            RemoteTarget(Clock.SYSTEM) { client.open("127.0.0.1", s.port, peer) }
        }
        val fanout = AudioFanout(Clock.SYSTEM, leadUs = 500_000).apply { setTargets(targets) }
        for (i in 0 until 400L) fanout.push(Pcm.clickBlock(i), live = false) // 8 s
        Thread.sleep(700)
        fanout.close(); servers.forEach { it.close() }
        val pairs = a.speaker.clicks.mapNotNull { t -> b.speaker.clicks.minByOrNull { abs(it - t) }?.let { it - t } }.filter { abs(it) < 400_000 }
        println("cliques=${pairs.size} diferencas(us)=$pairs atrasos=${a.player.lateBlocks}/${b.player.lateBlocks}")
        assertTrue(pairs.size >= 5, "poucos cliques: $pairs")
        assertTrue(pairs.drop(1).all { abs(it) < 10_000 }, "fora de sincronia: $pairs")
    }

    @Test fun `calibracao adianta o som na medida pedida`() {
        val speaker = FakeSpeaker(Clock.SYSTEM, 0); val player = SyncPlayer(speaker).apply { advanceMs = 100 }
        val t0 = Clock.SYSTEM.nowUs() + 900_000
        player.offer(t0, Pcm.clickBlock(0))
        Thread.sleep(1300); player.close()
        assertTrue(abs(speaker.clicks.single() - (t0 - 100_000)) < 6_000)
    }

    @Test fun `drain espera o ultimo bloco soar`() {
        var last = 0L
        val target = object : AudioTarget { override fun send(playAtUs: Long, pcm: ByteArray) { last = playAtUs }; override fun close() {} }
        val fanout = AudioFanout(Clock.SYSTEM, leadUs = 300_000).apply { setTargets(listOf(target)) }
        repeat(3) { fanout.push(ByteArray(AudioFormat48.BLOCK_BYTES), live = false) }
        assertTrue(Clock.SYSTEM.nowUs() < last)
        fanout.drain()
        assertTrue(Clock.SYSTEM.nowUs() >= last + AudioFormat48.BLOCK_US)
    }

    @Test fun `conversor muda taxa e canais sem perder o tom`() {
        val rate = 44_100; val mono = ByteArray(rate * 2)
        for (i in 0 until rate) { val v = (sin(2 * PI * 440 * i / rate) * 12000).toInt(); mono[2 * i] = v.toByte(); mono[2 * i + 1] = (v shr 8).toByte() }
        val out = mutableListOf<ByteArray>(); val c = PcmConverter(rate, 1)
        mono.toList().chunked(1001).forEach { c.feed(it.toByteArray()) { b -> out += b } } // pedacos impares
        assertTrue(out.size in 49..50); assertTrue(out.all { it.size == AudioFormat48.BLOCK_BYTES })
        val left = out.flatMap { b -> (0 until 960).map { (b[4 * it].toInt() and 0xFF) or (b[4 * it + 1].toInt() shl 8) } }
        val crossings = left.zipWithNext().count { (x, y) -> x < 0 && y >= 0 }
        assertTrue(abs(crossings - 440 * out.size / 50) <= 2, "$crossings")
    }

    @Test fun `esticar mantem o tamanho pedido`() = assertEquals(956 * 4, Pcm.stretch(ByteArray(3840), 956).size)
}
