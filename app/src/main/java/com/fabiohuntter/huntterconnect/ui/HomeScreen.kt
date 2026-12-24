package com.fabiohuntter.huntterconnect.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fabiohuntter.huntterconnect.Hub
import com.fabiohuntter.huntterconnect.R

@Composable
fun HomeScreen(hub: Hub, go: (Screen) -> Unit) {
    val outputs by hub.controller.outputs.collectAsStateWithLifecycle()
    val play by hub.controller.play.collectAsStateWithLifecycle()
    val node by hub.node.state.collectAsStateWithLifecycle()
    val obs by hub.obsState.collectAsStateWithLifecycle()
    val devices by hub.devices.state.collectAsStateWithLifecycle()
    val rules by hub.automations.rules.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        Image(painterResource(R.drawable.huntter_logo), null, Modifier.size(96.dp))
        Brand()
        Text("Áudio, controle e automação", color = H.Muted, fontSize = 14.sp)
    }

    val links = outputs.count { !it.isLocal }
    Entry(R.drawable.ic_speaker, "Som em várias caixas", when {
        play.source != null -> "Tocando: ${play.title}"
        node.on -> "Modo Link ligado neste celular"
        links > 0 -> "$links ${if (links == 1) "Link pareado" else "Links pareados"}"
        else -> "A mesma música em caixas de qualquer marca"
    }, active = play.source != null || node.on) { go(Screen.SOUND) }
    Entry(R.drawable.ic_studio, "OBS Studio e MIDI", if (obs.connected) "OBS conectado • cena ${obs.currentScene ?: "—"}" else "Troque cenas, grave e transmita pelo celular", active = obs.connected) { go(Screen.STUDIO) }
    Entry(R.drawable.ic_bolt, "Automações", rules.count { it.enabled }.let { if (it == 0) "Quando algo acontecer, faça outra coisa" else "$it ${if (it == 1) "ativa" else "ativas"}" }) { go(Screen.AUTOMATIONS) }
    Entry(R.drawable.ic_devices, "Bluetooth e USB", when {
        !devices.permitted -> "Toque para autorizar o Bluetooth"
        !devices.enabled -> "Bluetooth desligado"
        else -> "${devices.paired.size} pareados • ${devices.paired.count { it.connected }} conectados"
    }) { go(Screen.DEVICES) }
}

@Composable
private fun Entry(icon: Int, title: String, detail: String, active: Boolean = false, onClick: () -> Unit) =
    Glass(highlight = active, onClick = onClick) {
        Item(icon, title, detail) { Icon(painterResource(R.drawable.ic_chevron), null, tint = H.Muted) }
    }
