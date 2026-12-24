package com.fabiohuntter.huntterconnect.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fabiohuntter.huntter.core.MidiMessage
import com.fabiohuntter.huntterconnect.Hub
import com.fabiohuntter.huntterconnect.R
import com.fabiohuntter.huntterconnect.data.ObsConfig

@Composable
fun StudioScreen(hub: Hub, openAutomations: () -> Unit) {
    Title("Studio", "OBS Studio, MIDI e automações")
    ObsCard(hub)
    MidiCard(hub)
    Glass(onClick = openAutomations) {
        Item(R.drawable.ic_bolt, "Automações", "Por exemplo: uma nota MIDI troca a cena do OBS") { Icon(painterResource(R.drawable.ic_chevron), null, tint = H.Muted) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ObsCard(hub: Hub) {
    val s by hub.obsState.collectAsStateWithLifecycle()
    Glass(highlight = s.connected) {
        Item(R.drawable.ic_studio, "OBS Studio", if (s.connected) "Conectado" else "Controle o OBS do computador pelo Wi-Fi") {
            if (s.connected) TextButton({ hub.obs.disconnect() }) { Text("Sair") }
        }
        Column(Modifier.padding(top = 12.dp), Arrangement.spacedBy(10.dp)) {
            s.error?.let { Hint(it, H.Red) }
            if (!s.connected) ObsForm(hub, s.connecting) else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Transmitir ao vivo por engano seria grave: pede confirmacao para comecar e para encerrar.
                    var confirm by remember { mutableStateOf(false) }
                    Secondary(if (s.streaming) "Encerrar live" else "Iniciar live", Modifier.weight(1f), if (s.streaming) R.drawable.ic_stop else R.drawable.ic_wifi, color = if (s.streaming) H.Red else H.Cyan) { confirm = true }
                    Secondary(if (s.recording) "Parar gravação" else "Gravar", Modifier.weight(1f), if (s.recording) R.drawable.ic_stop else R.drawable.ic_studio, color = if (s.recording) H.Red else H.Cyan) { hub.obs.toggleRecord() }
                    if (confirm) Confirm(if (s.streaming) "Encerrar a transmissão?" else "Começar a transmitir ao vivo?", "Isso vale na hora, no OBS do computador.", if (s.streaming) "Encerrar" else "Transmitir", { confirm = false }) { hub.obs.toggleStream() }
                }
                Text("Cenas", fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    s.scenes.forEach { scene -> FilterChip(scene == s.currentScene, { hub.obs.setScene(scene) }, { Text(scene) }) }
                }
                if (s.inputs.isNotEmpty()) {
                    Text("Áudio", fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        s.inputs.forEach { i -> FilterChip(!i.muted, { hub.obs.toggleMute(i.name) }, { Text(if (i.muted) "${i.name} (mudo)" else i.name) }) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ObsForm(hub: Hub, connecting: Boolean) {
    val saved = remember { hub.store.obs }
    var host by rememberSaveable { mutableStateOf(saved.host) }
    var port by rememberSaveable { mutableStateOf(saved.port.toString()) }
    var password by remember { mutableStateOf(saved.password) }
    Hint("No OBS (versão 28 ou mais nova), abra Ferramentas > Configurações do servidor WebSocket, ative o servidor e copie a senha em “Mostrar informações”.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(host, { host = it.trim() }, Modifier.weight(2f), label = { Text("IP do computador") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        OutlinedTextField(port, { p -> port = p.filter(Char::isDigit).take(5) }, Modifier.weight(1f), label = { Text("Porta") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
    OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text("Senha") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
    val number = port.toIntOrNull()?.takeIf { it in 1..65535 }
    Primary(if (connecting) "Conectando…" else "Conectar ao OBS", Modifier.fillMaxWidth(), enabled = !connecting && host.isNotBlank() && number != null) {
        hub.store.obs = ObsConfig(host, number!!, password)
        hub.obs.connect(host, number, password)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MidiCard(hub: Hub) {
    val s by hub.midi.state.collectAsStateWithLifecycle()
    val open = s.devices.firstOrNull { it.id == s.openId }
    Glass(highlight = open != null) {
        Item(R.drawable.ic_music, "MIDI", when {
            !hub.midi.available -> "Este celular não tem suporte a MIDI"
            open != null -> "Usando ${open.name}"
            s.devices.isEmpty() -> "Ligue um teclado ou controlador pelo cabo USB (OTG)"
            else -> "Escolha o aparelho"
        })
        Column(Modifier.padding(top = 10.dp), Arrangement.spacedBy(10.dp)) {
            if (s.devices.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                s.devices.forEach { d -> FilterChip(d.id == s.openId, { if (d.id == s.openId) hub.midi.close() else hub.midi.open(d.id) }, { Text(d.name) }) }
            }
            if (open?.canSend == true) Pads(hub)
            if (open != null) {
                Text("Últimas mensagens", fontWeight = FontWeight.Bold)
                Hint(s.log.joinToString("\n").ifEmpty { "Toque uma tecla no aparelho." })
            }
        }
    }
}

/** 16 pads no canal 10 (bateria), a partir da nota 36, como nos controladores do mercado. */
@Composable
private fun Pads(hub: Hub) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    for (row in 3 downTo 0) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (col in 0..3) {
            val note = 36 + row * 4 + col
            var down by remember { mutableStateOf(false) }
            fun on() { down = true; hub.midi.send(MidiMessage.NoteOn(9, note, 110)) }
            fun off() { down = false; hub.midi.send(MidiMessage.NoteOff(9, note)) }
            val shape = RoundedCornerShape(12.dp)
            Box(
                Modifier.weight(1f).aspectRatio(1.25f).clip(shape).background(if (down) H.Cyan else H.Navy).border(1.dp, H.Cyan.copy(alpha = 0.5f), shape)
                    .semantics { role = Role.Button; onClick { on(); off(); true } }
                    .pointerInput(note) { awaitEachGesture { awaitFirstDown(); on(); waitForUpOrCancellation(); off() } },
                Alignment.Center,
            ) { Text(MidiMessage.noteName(note), color = if (down) H.Black else H.Text, fontSize = 13.sp) }
        }
    }
}
