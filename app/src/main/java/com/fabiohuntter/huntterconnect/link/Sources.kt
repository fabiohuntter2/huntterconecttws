package com.fabiohuntter.huntterconnect.link

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import com.fabiohuntter.huntter.core.AudioFanout
import com.fabiohuntter.huntter.core.AudioFormat48
import com.fabiohuntter.huntter.core.Pcm
import com.fabiohuntter.huntter.core.PcmConverter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/** Origem do som: roda em thread propria e entrega blocos de 20 ms ao [AudioFanout]. */
abstract class AudioSource(name: String) {
    @Volatile protected var running = true
    @Volatile var paused = false
    /** Chamado uma vez, com a mensagem de erro ou null se terminou normalmente. Nao e chamado depois de [stop]. */
    var onEnd: (String?) -> Unit = {}
    private val threadName = name
    private var worker: Thread? = null

    protected abstract fun run(out: AudioFanout)

    fun start(out: AudioFanout) {
        worker = thread(name = threadName, isDaemon = true) {
            val error = try { run(out); if (running) out.drain(); null } catch (e: Exception) { e.message ?: e.javaClass.simpleName }
            if (running) onEnd(error)
        }
    }

    open fun stop() { running = false; worker?.interrupt() }
}

/** Clique por segundo para calibrar as caixas de ouvido. */
class ClickSource : AudioSource("huntter-click") {
    override fun run(out: AudioFanout) {
        var i = 0L
        while (running) out.push(Pcm.clickBlock(i++), live = false)
    }
}

/** Toca arquivos de audio escolhidos pelo usuario. */
class FileSource(private val context: Context, private val files: List<Uri>, private val onTrack: (Int) -> Unit) : AudioSource("huntter-file") {
    @Volatile private var skip = false
    fun next() { skip = true }

    override fun run(out: AudioFanout) {
        var failures = 0
        var lastError: String? = null
        files.forEachIndexed { i, uri ->
            if (!running) return
            skip = false
            onTrack(i)
            try { decode(uri, out) } catch (e: InterruptedException) { return } catch (e: Exception) { failures++; lastError = e.message }
        }
        if (running && failures == files.size) error("Não foi possível tocar: ${lastError ?: "formato não suportado"}")
    }

    private fun decode(uri: Uri, out: AudioFanout) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val index = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: error("arquivo sem áudio")
            extractor.selectTrack(index)
            val format = extractor.getTrackFormat(index)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).apply { configure(format, null, null, 0); start() }
            var converter = converterFor(format)
            var isFloat = false
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            while (running && !skip) {
                if (paused) { Thread.sleep(50); continue }
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else { codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0); extractor.advance() }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 5_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat
                    converter = converterFor(f)
                    isFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (o >= 0) {
                    val buffer = codec.getOutputBuffer(o)!!
                    buffer.position(info.offset).limit(info.offset + info.size)
                    val pcm = if (isFloat) floatTo16(buffer) else ByteArray(info.size).also { buffer.get(it) }
                    codec.releaseOutputBuffer(o, false)
                    converter.feed(pcm) { block ->
                        while (running && paused && !skip) Thread.sleep(30)
                        if (running && !skip) out.push(block, live = false)
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        } finally {
            codec?.release()
            extractor.release()
        }
    }

    private fun converterFor(f: MediaFormat) = PcmConverter(f.getInteger(MediaFormat.KEY_SAMPLE_RATE), f.getInteger(MediaFormat.KEY_CHANNEL_COUNT))

    private fun floatTo16(b: ByteBuffer): ByteArray {
        val f = b.order(ByteOrder.nativeOrder()).asFloatBuffer()
        val out = ByteArray(f.remaining() * 2)
        for (i in 0 until out.size / 2) {
            val v = (f.get().coerceIn(-1f, 1f) * 32767).toInt()
            out[2 * i] = v.toByte(); out[2 * i + 1] = (v shr 8).toByte()
        }
        return out
    }
}

/** Som de outros apps (Android 10+), com autorizacao do usuario. Apps que bloqueiam a captura saem mudos. */
@RequiresApi(Build.VERSION_CODES.Q)
class CaptureSource(private val projection: MediaProjection) : AudioSource("huntter-capture") {
    init {
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { if (running) { running = false; onEnd(null) } }
        }, Handler(Looper.getMainLooper()))
    }

    @SuppressLint("MissingPermission") // conferida antes de pedir a captura
    override fun run(out: AudioFanout) {
        val config = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .excludeUid(android.os.Process.myUid()) // nao capturar o proprio HUNTTER CONNECT (microfonia)
            .build()
        val record = AudioRecord.Builder()
            .setAudioPlaybackCaptureConfig(config)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(AudioFormat48.SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(AudioFormat48.BLOCK_BYTES * 10)
            .build()
        try {
            record.startRecording()
            val block = ByteArray(AudioFormat48.BLOCK_BYTES)
            var filled = 0
            while (running) {
                val n = record.read(block, filled, block.size - filled)
                check(n >= 0) { "captura interrompida ($n)" }
                filled += n
                if (filled == block.size) { if (!paused) out.push(block.copyOf(), live = true); filled = 0 }
            }
        } finally { record.release() }
    }

    override fun stop() { super.stop(); projection.stop() }
}
