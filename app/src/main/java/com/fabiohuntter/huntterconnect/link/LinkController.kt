package com.fabiohuntter.huntterconnect.link

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.projection.MediaProjection
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.annotation.RequiresApi
import com.fabiohuntter.huntter.core.AudioFanout
import com.fabiohuntter.huntter.core.AudioTarget
import com.fabiohuntter.huntter.core.Clock
import com.fabiohuntter.huntter.core.ErrorCode
import com.fabiohuntter.huntter.core.FrameException
import com.fabiohuntter.huntter.core.LocalTarget
import com.fabiohuntter.huntter.core.NodeClient
import com.fabiohuntter.huntter.core.NodeSession
import com.fabiohuntter.huntter.core.Peer
import com.fabiohuntter.huntter.core.RemoteTarget
import com.fabiohuntter.huntter.core.SyncPlayer
import com.fabiohuntter.huntterconnect.data.Store
import com.fabiohuntter.huntterconnect.data.Store.Companion.LOCAL
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Um destino do som: este celular ou um Link pareado. */
data class Output(
    val id: String,
    val name: String,
    val selected: Boolean = false,
    val online: Boolean = false,
    /** Caixa em que o aparelho esta tocando. */
    val speaker: String = "",
    val volume: Int = 100,
    val advanceMs: Int = 0,
    val syncErrorUs: Int? = null,
    val message: String? = null,
) { val isLocal get() = id == LOCAL }

enum class SourceKind { FILES, CAPTURE, CLICK }

data class PlayState(val source: SourceKind? = null, val paused: Boolean = false, val title: String = "", val track: Int = 0, val total: Int = 0)

/** Este celular como central: pareia Links, escolhe os destinos e transmite o som. */
class LinkController(
    private val context: Context,
    private val store: Store,
    private val discovery: Discovery,
    private val scope: CoroutineScope,
    private val onError: (String) -> Unit,
    private val onPlayingChanged: () -> Unit,
) {
    private val client get() = NodeClient(store.identity, store.deviceName)

    private val _outputs = MutableStateFlow(buildOutputs(emptyList()))
    val outputs: StateFlow<List<Output>> = _outputs
    private val _play = MutableStateFlow(PlayState())
    val play: StateFlow<PlayState> = _play
    private val _prompt = MutableStateFlow<PairingPrompt?>(null)
    val prompt: StateFlow<PairingPrompt?> = _prompt
    private val _busy = MutableStateFlow(false)
    val pairing: StateFlow<Boolean> = _busy

    private val fanout = AudioFanout(Clock.SYSTEM)
    private var source: AudioSource? = null
    private val targets = HashMap<String, AudioTarget>()
    private var localSink: AndroidSink? = null
    private var localPlayer: SyncPlayer? = null
    private var monitor: Job? = null

    private class Control { val lock = Mutex(); var session: NodeSession? = null }
    private val controls = ConcurrentHashMap<String, Control>()

    private fun buildOutputs(old: List<Output>): List<Output> {
        val selected = store.selectedOutputs
        fun make(id: String, name: String) = (old.firstOrNull { it.id == id } ?: Output(id, name, volume = store.volume(id), advanceMs = store.advance(id)))
            .copy(name = name, selected = id in selected)
        return listOf(make(LOCAL, "Este celular").copy(online = true)) + store.links.all().map { make(it.id, it.name) }
    }

    private fun change(id: String, block: (Output) -> Output) = _outputs.update { list -> list.map { if (it.id == id) block(it) else it } }

    // ───── acompanhamento (tela aberta) ─────

    fun startMonitor() {
        if (monitor?.isActive == true) return
        discovery.start()
        monitor = scope.launch(Dispatchers.IO) {
            while (isActive) {
                store.links.all().forEach { p -> launch { refresh(p) } }
                localPlayer?.let { p -> change(LOCAL) { it.copy(syncErrorUs = p.syncErrorUs, speaker = localSink?.outputName.orEmpty()) } }
                delay(2_500)
            }
        }
    }

    fun stopMonitor() {
        monitor?.cancel(); monitor = null
        discovery.stop()
        if (_play.value.source == null) controls.values.forEach { it.session?.close(); it.session = null }
    }

    private suspend fun refresh(p: Peer) {
        val result = runCatching { control(p) { it.audioState() } }
        change(p.id) { o ->
            result.fold(
                { s -> o.copy(online = true, speaker = s.output, volume = s.volume, advanceMs = s.advanceMs, syncErrorUs = if (s.playing) s.syncErrorUs else null, message = null) },
                { e -> o.copy(online = false, syncErrorUs = null, message = if ((e as? FrameException)?.error == ErrorCode.NOT_AUTHORIZED) "Este aparelho removeu o pareamento. Remova e pareie de novo." else null) },
            )
        }
    }

    private fun address(id: String): Pair<String, Int> =
        discovery.found.value[id]?.let { it.host to it.port }?.also { store.saveAddress(id, it.first, it.second) }
            ?: store.address(id) ?: throw java.io.IOException("não encontrado na rede")

    private fun open(p: Peer): NodeSession { val (host, port) = address(p.id); return client.open(host, port, p) }

    /** Usa a sessao de controle do aparelho; se ela caiu, abre outra e tenta de novo uma vez. */
    private suspend fun <T> control(p: Peer, block: (NodeSession) -> T): T {
        val c = controls.getOrPut(p.id) { Control() }
        return c.lock.withLock {
            c.session?.let { s -> try { return@withLock block(s) } catch (_: java.io.IOException) { s.close(); c.session = null } catch (e: FrameException) { s.close(); c.session = null; if (e.error == ErrorCode.NOT_AUTHORIZED) throw e } }
            val s = open(p)
            c.session = s
            try { block(s) } catch (e: Exception) { s.close(); c.session = null; throw e }
        }
    }

    private fun command(id: String, block: (NodeSession) -> Unit) {
        val p = store.links.find(id) ?: return
        scope.launch(Dispatchers.IO) { runCatching { control(p, block) }.onFailure { onError("${p.name}: ${explain(it)}") } }
    }

    // ───── pareamento ─────

    fun pair(host: String, port: Int) {
        if (!_busy.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO) {
            try {
                val peer = client.pair(host.trim(), port) { name, code ->
                    val answer = CompletableFuture<Boolean>()
                    _prompt.value = PairingPrompt(name, code, answer)
                    try { answer.get(110, TimeUnit.SECONDS) } catch (_: Exception) { false } finally { _prompt.value = null }
                }
                store.links.add(peer)
                store.saveAddress(peer.id, host.trim(), port)
                select(peer.id, true)
                refresh(peer)
            } catch (e: Exception) { onError(explain(e)) } finally { _busy.value = false }
        }
    }

    fun forget(id: String) {
        val p = store.links.find(id) ?: return
        select(id, false)
        scope.launch(Dispatchers.IO) {
            runCatching { control(p) { it.forgetMe() } } // se estiver desligado, remove so aqui
            controls.remove(id)?.session?.close()
            store.links.remove(id)
            _outputs.update { buildOutputs(it) }
        }
    }

    // ───── destinos ─────

    fun select(id: String, on: Boolean) {
        store.selectedOutputs = if (on) store.selectedOutputs + id else store.selectedOutputs - id
        _outputs.update { buildOutputs(it) }
        if (_play.value.source != null) scope.launch(Dispatchers.IO) { applyTargets() }
    }

    fun setVolume(id: String, percent: Int, final: Boolean) {
        change(id) { it.copy(volume = percent) }
        if (id == LOCAL) runCatching { localSink?.setVolume(percent) } else if (final) command(id) { it.setVolume(percent) }
        if (final) store.saveVolume(id, percent)
    }

    fun setAdvance(id: String, ms: Int) {
        val v = ms.coerceIn(-500, 500)
        change(id) { it.copy(advanceMs = v) }
        if (id == LOCAL) { localPlayer?.advanceMs = v; store.saveAdvance(LOCAL, v) } else command(id) { it.setAdvance(v) }
    }

    fun identify(id: String) = command(id) { s -> repeat(3) { s.setLed(true); Thread.sleep(300); s.setLed(false); Thread.sleep(200) } }

    @Synchronized
    private fun applyTargets() {
        val wanted = if (_play.value.source == null) emptySet() else store.selectedOutputs
        // O som capturado ja sai neste celular: repetir aqui daria eco.
        val ids = if (_play.value.source == SourceKind.CAPTURE) wanted - LOCAL else wanted
        (targets.keys - ids).forEach { targets.remove(it); if (it == LOCAL) { localPlayer = null; localSink = null } }
        (ids - targets.keys).forEach { id ->
            if (id == LOCAL) {
                val sink = AndroidSink().apply { setVolume(store.volume(LOCAL)) }
                val player = SyncPlayer(sink).apply { advanceMs = store.advance(LOCAL) }
                localSink = sink; localPlayer = player
                targets[id] = LocalTarget(player)
            } else store.links.find(id)?.let { p ->
                targets[id] = RemoteTarget(Clock.SYSTEM, { ok, message -> change(id) { it.copy(online = ok, message = if (ok) null else "Reconectando… ${message.orEmpty()}") } }) { open(p) }
            }
        }
        fanout.setTargets(targets.values.toList())
    }

    // ───── tocar ─────

    fun playFiles(files: List<Uri>) {
        if (files.isEmpty()) return
        val names = files.map { uri -> displayName(uri) }
        begin(FileSource(context, files) { i -> _play.update { it.copy(title = names[i], track = i) } }, PlayState(SourceKind.FILES, title = names[0], total = files.size))
    }

    fun playClicks() = begin(ClickSource(), PlayState(SourceKind.CLICK, title = "Clique de calibração"))

    @RequiresApi(Build.VERSION_CODES.Q)
    fun playCapture(projection: MediaProjection) = begin(CaptureSource(projection), PlayState(SourceKind.CAPTURE, title = "Som de outros apps"))

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    /** Tocando musica propria, pedimos a vez aos outros apps; uma ligacao, por exemplo, pausa o som. */
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setOnAudioFocusChangeListener { if (it < 0 && !_play.value.paused) togglePause() }
        .build()

    private fun begin(new: AudioSource, state: PlayState) = synchronized(this) {
        source?.stop()
        source = new
        _play.value = state
        if (state.source == SourceKind.CAPTURE) audioManager.abandonAudioFocusRequest(focus) else audioManager.requestAudioFocus(focus)
        new.onEnd = { error -> synchronized(this) { if (source === new) { stop(); if (error != null) onError(error) } } }
        scope.launch(Dispatchers.IO) { applyTargets(); synchronized(this@LinkController) { if (source === new) new.start(fanout) } }
        onPlayingChanged()
    }

    fun togglePause() { val s = source ?: return; s.paused = !s.paused; _play.update { it.copy(paused = s.paused) } }
    fun next() { (source as? FileSource)?.next() }

    fun stop() {
        synchronized(this) {
            source?.stop(); source = null
            _play.value = PlayState()
            audioManager.abandonAudioFocusRequest(focus)
        }
        scope.launch(Dispatchers.IO) { applyTargets(); change(LOCAL) { it.copy(syncErrorUs = null, speaker = "") } }
        onPlayingChanged()
    }

    private fun displayName(uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment ?: "Música"

    companion object {
        fun explain(e: Throwable): String = when ((e as? FrameException)?.error) {
            ErrorCode.NOT_PAIRING -> "O outro aparelho não está aceitando pareamento. Nele, toque em Permitir pareamento."
            ErrorCode.REJECTED -> "Pareamento cancelado."
            ErrorCode.PAIRED_LIMIT -> "O outro aparelho já tem 8 celulares autorizados. Remova um deles."
            ErrorCode.NOT_AUTHORIZED -> "Este celular não está autorizado. Pareie de novo."
            ErrorCode.AUTH_FAILED -> "A verificação de segurança falhou. Tente parear de novo."
            null -> if (e is java.io.IOException) "Não encontrei o aparelho. Confira se os dois estão no mesmo Wi-Fi e com o Modo Link ligado." else e.message ?: "Erro inesperado."
            else -> "O aparelho recusou o pedido (${e.message})."
        }
    }
}
