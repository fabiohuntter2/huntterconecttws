package com.fabiohuntter.huntterconnect.link

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import com.fabiohuntter.huntter.core.AudioFormat48
import com.fabiohuntter.huntter.core.PcmSink
import kotlin.math.abs

/** Saida de som do Android: caixa Bluetooth, cabo ou alto-falante, o que estiver ativo no sistema. */
class AndroidSink : PcmSink {
    private val track: AudioTrack
    private var written = 0L
    private val stamp = AudioTimestamp()
    /** Instante (us) em que o quadro zero soou, segundo o Android. */
    private var origin: Double? = null
    private var calls = 0

    init {
        val min = AudioTrack.getMinBufferSize(AudioFormat48.SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(AudioFormat48.SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(min, AudioFormat48.BLOCK_BYTES * 5))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track.play()
    }

    /** Escala quadratica: mais natural para o ouvido que a linear. */
    fun setVolume(percent: Int) { val v = percent / 100f; track.setVolume(v * v) }

    val outputName: String get() = runCatching { track.routedDevice?.productName?.toString() }.getOrNull().orEmpty()

    override fun write(pcm: ByteArray) {
        var off = 0
        while (off < pcm.size) {
            val n = track.write(pcm, off, pcm.size - off)
            check(n > 0) { "saida de audio encerrada ($n)" }
            off += n
        }
        written += pcm.size / AudioFormat48.FRAME_BYTES
    }

    override fun nextFrameTimeUs(): Long {
        if (calls++ % 10 == 0 && track.getTimestamp(stamp) && stamp.framePosition > 0) {
            val now = stamp.nanoTime / 1000.0 - stamp.framePosition * 1e6 / AudioFormat48.SAMPLE_RATE
            val old = origin
            // O carimbo do Bluetooth oscila alguns ms: suaviza, mas aceita saltos reais (troca de caixa, engasgo).
            origin = if (old == null || abs(now - old) > 20_000) now else old + (now - old) * 0.1
        }
        origin?.let { return (it + written * 1e6 / AudioFormat48.SAMPLE_RATE).toLong() }
        val head = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
        return System.nanoTime() / 1000 + AudioFormat48.framesToUs((written - head).coerceAtLeast(0))
    }

    override fun close() { runCatching { track.pause(); track.flush() }; track.release() }
}
