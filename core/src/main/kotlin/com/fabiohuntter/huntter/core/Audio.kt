package com.fabiohuntter.huntter.core

import java.io.Closeable
import java.util.PriorityQueue
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.abs

/** Formato unico do audio HUNTTER: PCM 16 bits little-endian, 48 kHz, estereo, blocos de 20 ms. */
object AudioFormat48 {
    const val SAMPLE_RATE = 48_000
    const val FRAME_BYTES = 4
    const val BLOCK_FRAMES = 960
    const val BLOCK_BYTES = BLOCK_FRAMES * FRAME_BYTES
    const val BLOCK_US = 20_000L

    fun framesToUs(frames: Long) = frames * 1_000_000 / SAMPLE_RATE
    fun usToFrames(us: Long) = us * SAMPLE_RATE / 1_000_000
}

/** Saida de som do aparelho. */
interface PcmSink : Closeable {
    /** Bloqueia ate caber. */
    fun write(pcm: ByteArray)
    /** Instante (relogio local, us) em que o proximo quadro escrito vai soar. */
    fun nextFrameTimeUs(): Long
}

/**
 * Toca cada bloco no instante marcado. Erros grandes sao corrigidos de uma vez (silencio ou corte);
 * erros pequenos, esticando ou encolhendo o som em ate 0,5%, o que nao se percebe.
 */
class SyncPlayer(private val sink: PcmSink) : Closeable {
    private class Block(val playAtUs: Long, val pcm: ByteArray)

    private val queue = PriorityQueue<Block>(compareBy { it.playAtUs })
    /** Calibracao: toca antes (positivo) ou depois (negativo). A mudanca vale na hora. */
    @Volatile var advanceMs = 0
        set(value) { if (field != value) { field = value; snap = true } }
    /** Acertar de uma vez (inicio ou mudanca de calibracao) em vez de esticar aos poucos. */
    @Volatile private var snap = true
    @Volatile var lateBlocks = 0L; private set
    @Volatile var syncErrorUs = 0; private set
    @Volatile private var running = true
    private var smoothed = 0.0
    private val worker = thread(name = "huntter-player", isDaemon = true) { loop() }

    fun offer(playAtUs: Long, pcm: ByteArray) = synchronized(queue) {
        if (queue.size >= MAX_BLOCKS) queue.poll()
        queue.add(Block(playAtUs, pcm))
        Unit
    }

    fun clear() = synchronized(queue) { queue.clear() }

    private fun loop() {
        try {
            while (running) step()
        } catch (_: Exception) {
            running = false
        } finally { runCatching { sink.close() } }
    }

    private fun step() {
        val block = synchronized(queue) { queue.peek() }
        if (block == null) { sink.write(SILENCE); smoothed = 0.0; snap = true; return }
        val hardUs = if (snap) SNAP_US else HARD_US
        val error = sink.nextFrameTimeUs() - (block.playAtUs - advanceMs * 1000L) // positivo = atrasado
        if (error < -hardUs) {
            val frames = AudioFormat48.usToFrames(-error).coerceAtMost(SILENCE_FRAMES)
            sink.write(ByteArray(frames.toInt() * AudioFormat48.FRAME_BYTES))
            smoothed = 0.0
            return
        }
        synchronized(queue) { queue.remove(block) }
        if (error > hardUs) {
            lateBlocks++
            smoothed = 0.0
            val skip = AudioFormat48.usToFrames(error).toInt() * AudioFormat48.FRAME_BYTES
            if (skip < block.pcm.size) sink.write(block.pcm.copyOfRange(skip, block.pcm.size))
            return
        }
        snap = false
        smoothed += (error - smoothed) * 0.1
        syncErrorUs = smoothed.toInt()
        val frames = block.pcm.size / AudioFormat48.FRAME_BYTES
        val limit = (frames / 200).coerceAtLeast(1)
        val fix = if (abs(smoothed) < DEAD_ZONE_US) 0 else (smoothed * AudioFormat48.SAMPLE_RATE / 1_000_000 / 8).toInt().coerceIn(-limit, limit)
        sink.write(if (fix == 0) block.pcm else Pcm.stretch(block.pcm, frames - fix))
    }

    override fun close() { running = false; if (Thread.currentThread() !== worker) worker.join(500) }

    private companion object {
        const val HARD_US = 30_000L
        const val SNAP_US = 3_000L
        const val DEAD_ZONE_US = 500.0
        const val MAX_BLOCKS = 250
        const val SILENCE_FRAMES = 480L
        val SILENCE = ByteArray(SILENCE_FRAMES.toInt() * AudioFormat48.FRAME_BYTES)
    }
}

object Pcm {
    private fun sample(d: ByteArray, i: Int) = ((d[2 * i].toInt() and 0xFF) or (d[2 * i + 1].toInt() shl 8))

    /** Muda o numero de quadros de um bloco estereo por interpolacao linear. */
    fun stretch(pcm: ByteArray, newFrames: Int): ByteArray {
        val frames = pcm.size / 4
        if (frames < 2 || newFrames < 2 || newFrames == frames) return pcm
        val out = ByteArray(newFrames * 4)
        for (n in 0 until newFrames) {
            val pos = n.toDouble() * (frames - 1) / (newFrames - 1)
            val i = pos.toInt().coerceAtMost(frames - 2)
            val f = pos - i
            for (ch in 0..1) {
                val v = (sample(pcm, 2 * i + ch) * (1 - f) + sample(pcm, 2 * i + 2 + ch) * f).toInt()
                out[4 * n + 2 * ch] = v.toByte()
                out[4 * n + 2 * ch + 1] = (v shr 8).toByte()
            }
        }
        return out
    }

    /** Clique curto por segundo, para o usuario acertar a calibracao de ouvido. */
    fun clickBlock(index: Long): ByteArray {
        val out = ByteArray(AudioFormat48.BLOCK_BYTES)
        if (index % 50 != 0L) return out
        for (n in 0 until AudioFormat48.BLOCK_FRAMES / 2) {
            val v = (Math.sin(2 * Math.PI * 1500 * n / AudioFormat48.SAMPLE_RATE) * 16000 * Math.exp(-n / 90.0)).toInt()
            for (ch in 0..1) { out[4 * n + 2 * ch] = v.toByte(); out[4 * n + 2 * ch + 1] = (v shr 8).toByte() }
        }
        return out
    }
}

/** Converte PCM 16 bits de qualquer taxa, mono ou multicanal, em blocos de 20 ms no formato HUNTTER. */
class PcmConverter(private val sampleRate: Int, private val channels: Int) {
    init { require(sampleRate in 4000..384_000 && channels in 1..8) { "formato de audio invalido" } }

    private val step = sampleRate.toDouble() / AudioFormat48.SAMPLE_RATE
    private var position = 0.0
    private var previousL = 0; private var previousR = 0
    private var started = false
    private var partial = ByteArray(0)
    private val block = ByteArray(AudioFormat48.BLOCK_BYTES)
    private var filled = 0

    fun feed(data: ByteArray, emit: (ByteArray) -> Unit) {
        val all = if (partial.isEmpty()) data else partial + data
        val size = 2 * channels
        val frames = all.size / size
        partial = all.copyOfRange(frames * size, all.size)
        for (f in 0 until frames) {
            val l = s16(all, f * size)
            val r = if (channels > 1) s16(all, f * size + 2) else l
            if (!started) { started = true; previousL = l; previousR = r; continue }
            while (position < 1.0) {
                put((previousL + (l - previousL) * position).toInt(), (previousR + (r - previousR) * position).toInt(), emit)
                position += step
            }
            position -= 1.0
            previousL = l; previousR = r
        }
    }

    private fun s16(d: ByteArray, i: Int) = (d[i].toInt() and 0xFF) or (d[i + 1].toInt() shl 8)

    private fun put(l: Int, r: Int, emit: (ByteArray) -> Unit) {
        block[filled] = l.toByte(); block[filled + 1] = (l shr 8).toByte()
        block[filled + 2] = r.toByte(); block[filled + 3] = (r shr 8).toByte()
        filled += 4
        if (filled == block.size) { emit(block.copyOf()); filled = 0 }
    }
}

/** Quem recebe os blocos: outro equipamento ou a saida deste celular. [playAtUs] no relogio local. */
interface AudioTarget : Closeable {
    fun send(playAtUs: Long, pcm: ByteArray)
}

class LocalTarget(private val player: SyncPlayer) : AudioTarget {
    override fun send(playAtUs: Long, pcm: ByteArray) = player.offer(playAtUs, pcm)
    override fun close() = player.close()
}

/** Envia para um equipamento em thread propria: um aparelho lento nao atrasa o outro. Reconecta sozinho. */
class RemoteTarget(
    private val clock: Clock,
    private val onStatus: (connected: Boolean, message: String?) -> Unit = { _, _ -> },
    private val connect: () -> NodeSession,
) : AudioTarget {
    private class Item(val playAtUs: Long, val pcm: ByteArray)

    private val queue = ArrayBlockingQueue<Item>(100)
    private val sync = ClockSync()
    @Volatile private var running = true
    @Volatile private var session: NodeSession? = null
    private val worker = thread(name = "huntter-send", isDaemon = true) { loop() }

    override fun send(playAtUs: Long, pcm: ByteArray) {
        val item = Item(playAtUs, pcm)
        while (running && !queue.offer(item)) queue.poll()
    }

    private fun loop() {
        while (running) {
            try {
                connect().use { s ->
                    session = s
                    if (!running) return
                    repeat(8) { sync.add(s.measureClock(clock)) }
                    s.audioStart()
                    onStatus(true, null)
                    var lastSync = clock.nowUs()
                    while (running) {
                        val item = queue.poll(200, TimeUnit.MILLISECONDS)
                        if (item != null && item.playAtUs > clock.nowUs()) s.sendAudio(item.playAtUs + sync.offsetUs!!, item.pcm)
                        if (clock.nowUs() - lastSync > 1_000_000) { sync.add(s.measureClock(clock)); lastSync = clock.nowUs() }
                    }
                    runCatching { s.audioStop() }
                }
            } catch (e: Exception) {
                if (!running) return
                onStatus(false, e.message)
                try { Thread.sleep(1500) } catch (_: InterruptedException) { return }
            } finally { session = null }
        }
    }

    override fun close() {
        running = false
        if (Thread.currentThread() !== worker) worker.join(400)
        session?.close()
        worker.interrupt()
    }
}

/**
 * Marca cada bloco com o instante em que ele deve soar e entrega a todos os destinos.
 * [leadUs] e a folga para a rede e o Bluetooth (o atraso total do som).
 */
class AudioFanout(private val clock: Clock, private val leadUs: Long = 700_000) : Closeable {
    @Volatile private var targets: List<AudioTarget> = emptyList()
    private var nextPlayUs = 0L

    @Synchronized fun setTargets(new: List<AudioTarget>) { val old = targets; targets = new; (old - new.toSet()).forEach { it.close() } }

    /** Com [live] = false (arquivo), espera a hora certa; com true (captura), quem dita o ritmo e a fonte. */
    fun push(block: ByteArray, live: Boolean) {
        val now = clock.nowUs()
        // Inicio, pausa ou engasgo da fonte: recomeca a contagem.
        if (nextPlayUs < now + leadUs / 2 || nextPlayUs > now + leadUs * 2) nextPlayUs = now + leadUs
        targets.forEach { it.send(nextPlayUs, block) }
        nextPlayUs += AudioFormat48.BLOCK_US
        if (!live) {
            val wait = nextPlayUs - leadUs - clock.nowUs()
            if (wait > 1000) Thread.sleep(wait / 1000)
        }
    }

    /** Espera soar o que ja foi agendado, com folga para caixas atrasadas na calibracao. */
    fun drain() {
        val wait = nextPlayUs + Command.MAX_ADVANCE_MS * 1000L - clock.nowUs()
        if (wait > 0) Thread.sleep(wait / 1000)
    }

    override fun close() = setTargets(emptyList())
}
