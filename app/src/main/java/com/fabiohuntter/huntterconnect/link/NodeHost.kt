package com.fabiohuntter.huntterconnect.link

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import com.fabiohuntter.huntter.core.AudioState
import com.fabiohuntter.huntter.core.Capability
import com.fabiohuntter.huntter.core.DeviceInfo
import com.fabiohuntter.huntter.core.DeviceState
import com.fabiohuntter.huntter.core.NodeHandler
import com.fabiohuntter.huntter.core.NodeServer
import com.fabiohuntter.huntter.core.Peer
import com.fabiohuntter.huntter.core.SyncPlayer
import com.fabiohuntter.huntter.core.toHex
import com.fabiohuntter.huntterconnect.BuildConfig
import com.fabiohuntter.huntterconnect.data.Store
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** Pedido de pareamento esperando o usuario comparar o codigo. */
class PairingPrompt(val peerName: String, val code: String, private val answer: CompletableFuture<Boolean>) {
    fun reply(ok: Boolean) { answer.complete(ok) }
}

data class NodeUiState(
    val on: Boolean = false,
    val port: Int = 0,
    val playing: Boolean = false,
    val controllers: List<Peer> = emptyList(),
    val error: String? = null,
)

/** Modo Link: este celular vira um HUNTTER Link e toca na caixa conectada nele o som que chega pelo Wi-Fi. */
class NodeHost(private val context: Context, private val store: Store, private val discovery: Discovery) : NodeHandler {
    private val _state = MutableStateFlow(NodeUiState(controllers = store.controllers.all()))
    val state: StateFlow<NodeUiState> = _state
    private val _prompt = MutableStateFlow<PairingPrompt?>(null)
    val prompt: StateFlow<PairingPrompt?> = _prompt

    private var server: NodeServer? = null
    private var sink: AndroidSink? = null
    private var player: SyncPlayer? = null
    private val startedNs = System.nanoTime()
    @Volatile private var ledOn = false

    val pairingSecondsLeft: Int get() = server?.pairingSecondsLeft ?: 0

    @Synchronized
    fun start() {
        if (server != null) return
        val s = NodeServer(store.identity, store.controllers, this)
        try { s.start() } catch (e: Exception) {
            _state.update { it.copy(error = "Não foi possível ativar o Modo Link: ${e.message}") }
            return
        }
        server = s
        discovery.advertise(store.deviceName, store.identity.deviceId.toHex(), s.port)
        _state.update { it.copy(on = true, port = s.port, error = null) }
    }

    @Synchronized
    fun stop() {
        discovery.unadvertise()
        server?.close(); server = null
        _prompt.value?.reply(false)
        audioStop()
        if (ledOn) setLed(false)
        _state.update { it.copy(on = false, playing = false) }
    }

    fun allowPairing() { server?.allowPairing() }
    fun revoke(id: String) { store.controllers.remove(id); peersChanged() }

    // ───── NodeHandler (threads da rede) ─────

    override fun info(): DeviceInfo {
        val v = BuildConfig.VERSION_NAME.split('.').map { it.toIntOrNull() ?: 0 }
        val led = if (torchId() != null) Capability.LED else 0L
        return DeviceInfo(0, v[0], v[1], v[2], Capability.AUDIO or Capability.DISPLAY or led, "Android Link")
    }

    override fun name() = store.deviceName
    override fun state() = DeviceState((System.nanoTime() - startedNs) / 1_000_000_000, ledOn, false, 0)

    /** O "LED" do celular e a lanterna: serve para identificar qual aparelho e qual. */
    override fun setLed(on: Boolean) {
        val id = torchId() ?: return
        runCatching { cameras()?.setTorchMode(id, on) }.onSuccess { ledOn = on }
    }

    private fun cameras() = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
    private fun torchId(): String? = if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)) null
        else runCatching { cameras()?.cameraIdList?.firstOrNull() }.getOrNull()

    override fun confirmPairing(peerName: String, code: String): Boolean {
        val answer = CompletableFuture<Boolean>()
        _prompt.value = PairingPrompt(peerName, code, answer)
        return try { answer.get(110, TimeUnit.SECONDS) } catch (_: Exception) { false } finally { _prompt.value = null }
    }

    override fun peersChanged() { _state.update { it.copy(controllers = store.controllers.all()) } }

    @Synchronized
    override fun audioStart() {
        if (player == null) {
            val s = AndroidSink().apply { setVolume(store.volume(SELF)) }
            sink = s
            player = SyncPlayer(s).apply { advanceMs = store.advance(SELF) }
        } else player?.clear()
        _state.update { it.copy(playing = true) }
    }

    @Synchronized
    override fun audioStop() {
        player?.close(); player = null; sink = null
        _state.update { it.copy(playing = false) }
    }

    override fun audio(playAtUs: Long, pcm: ByteArray) { player?.offer(playAtUs, pcm) }
    override fun setVolume(percent: Int) { store.saveVolume(SELF, percent); runCatching { sink?.setVolume(percent) } }
    override fun setAdvance(ms: Int) { store.saveAdvance(SELF, ms); player?.advanceMs = ms }

    override fun audioState(): AudioState {
        val p = player
        return AudioState(p != null, store.volume(SELF), store.advance(SELF), p?.lateBlocks ?: 0, p?.syncErrorUs ?: 0, sink?.outputName.orEmpty())
    }

    private companion object { const val SELF = "node" }
}
