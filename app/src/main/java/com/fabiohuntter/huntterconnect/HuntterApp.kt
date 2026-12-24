package com.fabiohuntter.huntterconnect

import android.app.Application
import android.content.Context
import com.fabiohuntter.huntter.core.MidiMessage
import com.fabiohuntter.huntter.core.ObsClient
import com.fabiohuntter.huntter.core.ObsState
import com.fabiohuntter.huntter.core.Trigger
import com.fabiohuntter.huntterconnect.data.KeystoreVault
import com.fabiohuntter.huntterconnect.data.Store
import com.fabiohuntter.huntterconnect.data.Vault
import com.fabiohuntter.huntterconnect.devices.DeviceHub
import com.fabiohuntter.huntterconnect.link.Discovery
import com.fabiohuntter.huntterconnect.link.LinkController
import com.fabiohuntter.huntterconnect.link.LinkService
import com.fabiohuntter.huntterconnect.link.NodeHost
import com.fabiohuntter.huntterconnect.studio.Automations
import com.fabiohuntter.huntterconnect.studio.MidiHub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** Tudo o que vive enquanto o app estiver no ar, independente das telas. */
class Hub(private val context: Context, vault: Vault) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** Avisos curtos para a tela. */
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    fun message(text: String) { messages.tryEmit(text) }

    val store = Store(context, vault)
    val discovery = Discovery(context)
    private val advertiser = Discovery(context)
    val node = NodeHost(context, store, advertiser)
    val controller = LinkController(context, store, discovery, scope, ::message) { LinkService.sync(context) }
    val obsState = MutableStateFlow(ObsState())
    val obs = ObsClient { obsState.value = it }
    val automations = Automations(context, store, obs, controller, ::message)
    val midi = MidiHub(context, { if (it is MidiMessage.NoteOn) automations.event(Trigger.MIDI_NOTE, it.note.toString()) }, ::message)
    val devices = DeviceHub(context, { on, name -> automations.event(if (on) Trigger.BLUETOOTH_CONNECTED else Trigger.BLUETOOTH_DISCONNECTED, name) }, ::message)

    fun setLinkMode(on: Boolean) { if (on) node.start() else node.stop(); LinkService.sync(context) }
}

open class HuntterApp : Application() {
    protected open fun vault(): Vault = KeystoreVault()
    val hub: Hub by lazy { Hub(this, vault()) }
}
