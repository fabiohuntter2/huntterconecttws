package com.fabiohuntter.huntterconnect.studio

import android.content.Context
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiInputPort
import android.media.midi.MidiManager
import android.media.midi.MidiReceiver
import android.os.Handler
import android.os.Looper
import com.fabiohuntter.huntter.core.MidiMessage
import com.fabiohuntter.huntter.core.MidiParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

data class MidiEntry(val id: Int, val name: String, val canSend: Boolean, val canReceive: Boolean)
data class MidiState(val devices: List<MidiEntry> = emptyList(), val openId: Int? = null, val log: List<String> = emptyList())

/** Teclados, controladores e modulos MIDI ligados por USB ou pareados por Bluetooth MIDI. */
class MidiHub(context: Context, private val onMessage: (MidiMessage) -> Unit, private val onError: (String) -> Unit) {
    private val manager = context.getSystemService(Context.MIDI_SERVICE) as? MidiManager
    private val handler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(MidiState())
    val state: StateFlow<MidiState> = _state
    val available get() = manager != null

    private var device: MidiDevice? = null
    private var input: MidiInputPort? = null

    init {
        @Suppress("DEPRECATION")
        manager?.registerDeviceCallback(object : MidiManager.DeviceCallback() {
            override fun onDeviceAdded(info: MidiDeviceInfo) = refresh()
            override fun onDeviceRemoved(info: MidiDeviceInfo) { if (info.id == _state.value.openId) close(); refresh() }
        }, handler)
        refresh()
    }

    @Suppress("DEPRECATION")
    fun refresh() {
        val list = manager?.devices.orEmpty().map { d ->
            val p = d.properties
            val name = p.getString(MidiDeviceInfo.PROPERTY_NAME) ?: p.getString(MidiDeviceInfo.PROPERTY_PRODUCT) ?: "Aparelho MIDI ${d.id}"
            // "Input port" no Android e a entrada do aparelho, ou seja, por onde NOS enviamos.
            MidiEntry(d.id, name, d.inputPortCount > 0, d.outputPortCount > 0)
        }
        _state.update { it.copy(devices = list) }
    }

    @Suppress("DEPRECATION")
    fun open(id: Int) {
        close()
        val info = manager?.devices?.firstOrNull { it.id == id } ?: return
        manager.openDevice(info, { d ->
            if (d == null) { onError("Não foi possível abrir o aparelho MIDI."); return@openDevice }
            device = d
            input = if (info.inputPortCount > 0) d.openInputPort(0) else null
            if (info.outputPortCount > 0) d.openOutputPort(0)?.connect(object : MidiReceiver() {
                private val parser = MidiParser()
                override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) =
                    parser.feed(msg, offset, count).forEach { log("◀", it); onMessage(it) }
            })
            _state.update { it.copy(openId = id) }
        }, handler)
    }

    fun close() {
        runCatching { input?.close() }; runCatching { device?.close() }
        input = null; device = null
        _state.update { it.copy(openId = null) }
    }

    fun send(message: MidiMessage) {
        val port = input ?: return
        val bytes = message.toBytes()
        runCatching { port.send(bytes, 0, bytes.size) }.onFailure { onError("O aparelho MIDI não recebeu a mensagem.") }
        if (message !is MidiMessage.NoteOff) log("▶", message)
    }

    private fun log(arrow: String, m: MidiMessage) {
        val text = when (m) {
            is MidiMessage.NoteOn -> "$arrow Nota ${MidiMessage.noteName(m.note)} (${m.note}) • força ${m.velocity} • canal ${m.channel + 1}"
            is MidiMessage.NoteOff -> return
            is MidiMessage.Control -> "$arrow Controle ${m.controller} = ${m.value} • canal ${m.channel + 1}"
            is MidiMessage.Program -> "$arrow Programa ${m.program + 1} • canal ${m.channel + 1}"
        }
        _state.update { it.copy(log = (listOf(text) + it.log).take(8)) }
    }
}
