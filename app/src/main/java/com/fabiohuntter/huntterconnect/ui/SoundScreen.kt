package com.fabiohuntter.huntterconnect.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fabiohuntter.huntter.core.NodeServer
import com.fabiohuntter.huntterconnect.Hub
import com.fabiohuntter.huntterconnect.R
import com.fabiohuntter.huntterconnect.link.LinkService
import com.fabiohuntter.huntterconnect.link.Output
import com.fabiohuntter.huntterconnect.link.SourceKind
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

@Composable
fun SoundScreen(hub: Hub) {
    val outputs by hub.controller.outputs.collectAsStateWithLifecycle()
    Title("Som", "A mesma música em várias caixas, ao mesmo tempo")
    PlayerCard(hub, outputs)
    Section("Onde tocar")
    outputs.forEach { OutputCard(hub, it) }
    if (outputs.none { !it.isLocal }) Hint("Para usar outra caixa, instale o HUNTTER CONNECT num segundo Android, conecte a caixa nele e ligue o Modo Link.")
    AddLink(hub, outputs.map { it.id }.toSet())
    LinkModeCard(hub)
    DualAudioCard()
}

@Composable
private fun PlayerCard(hub: Hub, outputs: List<Output>) {
    val play by hub.controller.play.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val controller = hub.controller
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) { controller.playFiles(it); askNotifications() } }
    val capture = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == Activity.RESULT_OK && data != null) LinkService.capture(context, data) else hub.message("Captura cancelada.")
    }
    fun requestCapture() = capture.launch((context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).createScreenCaptureIntent())
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) requestCapture() else hub.message("Sem essa permissão, o Android não deixa capturar o som de outros apps.")
    }
    val ready = outputs.any { it.selected }

    Glass(highlight = play.source != null) {
        if (play.source == null) {
            Item(R.drawable.ic_music, "Nada tocando", if (ready) "Escolha de onde vem o som" else "Marque abaixo pelo menos um lugar para tocar")
            Column(Modifier.padding(top = 14.dp), Arrangement.spacedBy(8.dp)) {
                Primary("Tocar minhas músicas", Modifier.fillMaxWidth(), R.drawable.ic_play, ready) { picker.launch(arrayOf("audio/*", "application/ogg")) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val remote = outputs.any { it.selected && !it.isLocal }
                    Secondary("Transmitir o som de outro app", Modifier.fillMaxWidth(), R.drawable.ic_link, remote) {
                        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) requestCapture() else microphone.launch(Manifest.permission.RECORD_AUDIO)
                    }
                    Hint(if (remote) "O som sai nos Links com atraso de 0,7 s em relação a este celular. Alguns apps, como os de streaming, bloqueiam a captura e saem mudos." else "Para transmitir outro app, marque um Link em “Onde tocar”.")
                }
            }
        } else {
            Item(R.drawable.ic_music, play.title, when {
                play.source == SourceKind.CAPTURE -> "Toque a música no outro app"
                play.source == SourceKind.CLICK -> "Ajuste cada caixa até ouvir um clique só"
                play.total > 1 -> "Faixa ${play.track + 1} de ${play.total}"
                else -> null
            })
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.spacedBy(8.dp)) {
                if (play.source == SourceKind.FILES) {
                    Primary(if (play.paused) "Continuar" else "Pausar", Modifier.weight(1f), if (play.paused) R.drawable.ic_play else R.drawable.ic_pause) { controller.togglePause() }
                    if (play.total > 1) IconButton({ controller.next() }) { Icon(painterResource(R.drawable.ic_next), "Próxima faixa", tint = H.Cyan) }
                }
                Secondary("Parar", Modifier.weight(1f), R.drawable.ic_stop) { controller.stop() }
            }
        }
    }
}

@Composable
private fun OutputCard(hub: Hub, o: Output) {
    val controller = hub.controller
    val play by controller.play.collectAsStateWithLifecycle()
    var calibrating by rememberSaveable(o.id) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val status = when {
        o.message != null -> o.message
        o.isLocal && play.source == SourceKind.CAPTURE && o.selected -> "O outro app já toca aqui"
        !o.online -> "Fora do ar. Ligue o Modo Link nele, no mesmo Wi-Fi."
        o.syncErrorUs != null && play.source != null -> listOf(o.speaker, if (abs(o.syncErrorUs) < 5_000) "sincronizado" else "sincronizando…").filter { it.isNotBlank() }.joinToString(" • ")
        o.isLocal -> "Toca na caixa conectada a este celular"
        else -> "Pronto"
    }
    Glass(highlight = o.selected && o.online) {
        Item(R.drawable.ic_speaker, o.name, status, tint = if (o.online) H.Cyan else H.Muted) {
            Checkbox(o.selected, { controller.select(o.id, it) }, Modifier.semantics { contentDescription = "Tocar em ${o.name}" })
        }
        if (o.selected || calibrating) {
            Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Text("Volume", color = H.Muted, fontSize = 13.sp)
                Slider(
                    o.volume.toFloat(), { controller.setVolume(o.id, it.roundToInt(), final = false) }, Modifier.weight(1f).semantics { contentDescription = "Volume de ${o.name}" },
                    enabled = o.online, valueRange = 0f..100f, onValueChangeFinished = { controller.setVolume(o.id, controller.outputs.value.first { it.id == o.id }.volume, final = true) },
                )
                Text("${o.volume}%", fontSize = 13.sp)
            }
        }
        Row {
            TextButton({ calibrating = !calibrating }, enabled = o.online) { Text(if (calibrating) "Fechar ajuste" else "Ajustar atraso") }
            if (!o.isLocal) {
                TextButton({ controller.identify(o.id) }, enabled = o.online) { Text("Identificar") }
                TextButton({ menu = true }) { Text("Remover", color = H.Red) }
            }
        }
        if (calibrating) Calibration(hub, o)
    }
    if (menu) Confirm("Remover ${o.name}?", "Para usar de novo, será preciso parear outra vez.", "Remover", { menu = false }) { controller.forget(o.id) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Calibration(hub: Hub, o: Output) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val play by hub.controller.play.collectAsStateWithLifecycle()
    HorizontalDivider(color = H.Cyan.copy(alpha = 0.2f))
    Hint("Cada caixa Bluetooth tem um atraso próprio. Se esta toca depois das outras, adiante; se toca antes, atrase.")
    Text(when { o.advanceMs > 0 -> "Adiantada ${o.advanceMs} ms"; o.advanceMs < 0 -> "Atrasada ${-o.advanceMs} ms"; else -> "Sem ajuste" }, color = H.Cyan)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(-50, -5, 5, 50).forEach { step ->
            Secondary((if (step > 0) "+" else "−") + "${abs(step)} ms") { hub.controller.setAdvance(o.id, o.advanceMs + step) }
        }
    }
    if (play.source != SourceKind.CLICK) TextButton({ hub.controller.playClicks() }) { Text("Tocar clique de teste nas caixas marcadas") }
}

@Composable
private fun AddLink(hub: Hub, known: Set<String>) {
    val found by hub.discovery.found.collectAsStateWithLifecycle()
    val busy by hub.controller.pairing.collectAsStateWithLifecycle()
    var manual by rememberSaveable { mutableStateOf(false) }
    var address by rememberSaveable { mutableStateOf("") }
    val own = remember { com.fabiohuntter.huntter.core.Peer(hub.store.identity.publicKey.joinToString("") { "%02x".format(it) }, "").id }
    // Pareou: o formulario ja cumpriu o papel.
    LaunchedEffect(known) { manual = false; address = "" }
    val new = found.values.filter { it.id !in known && it.id != own }

    Glass {
        Item(R.drawable.ic_add, "Adicionar um Link", if (new.isEmpty()) "Procurando no Wi-Fi…" else "Encontrados no seu Wi-Fi") {
            if (busy || new.isEmpty()) CircularProgressIndicator(Modifier.padding(8.dp), strokeWidth = 2.dp)
        }
        Column(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp)) {
            new.forEach { f -> Primary("Parear com ${f.name}", Modifier.fillMaxWidth(), enabled = !busy) { hub.controller.pair(f.host, f.port) } }
            if (!manual) TextButton({ manual = true }) { Text("Não apareceu? Digitar o endereço") }
            else {
                OutlinedTextField(address, { address = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Endereço mostrado no outro aparelho") }, placeholder = { Text("192.168.0.10") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                Primary("Parear", Modifier.fillMaxWidth(), enabled = address.isNotBlank() && !busy) {
                    val port = address.substringAfter(':', "").toIntOrNull() ?: NodeServer.DEFAULT_PORT
                    hub.controller.pair(address.substringBefore(':'), port)
                }
            }
        }
    }
}

@Composable
private fun LinkModeCard(hub: Hub) {
    val node by hub.node.state.collectAsStateWithLifecycle()
    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(node.on) { while (node.on) { seconds = hub.node.pairingSecondsLeft; delay(500) } }

    Section("Este aparelho como caixa")
    Glass(highlight = node.on) {
        Item(R.drawable.ic_link, "Modo Link", if (node.playing) "Tocando o som recebido" else "Recebe o som de outro celular e toca na caixa conectada aqui") {
            Switch(node.on, hub::setLinkMode, Modifier.semantics { contentDescription = "Modo Link" })
        }
        node.error?.let { Hint(it, H.Red) }
        if (node.on) Column(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
            Hint("Nome: ${hub.store.deviceName}\nEndereço: ${remember(node.port) { localAddress() }?.let { if (node.port == NodeServer.DEFAULT_PORT) it else "$it:${node.port}" } ?: "conecte-se ao Wi-Fi"}")
            if (seconds > 0) Text("Aceitando pareamento por $seconds s. Agora, no outro celular, toque em Parear.", color = H.Amber, fontSize = 14.sp)
            else Primary("Permitir pareamento", Modifier.fillMaxWidth()) { hub.node.allowPairing(); seconds = hub.node.pairingSecondsLeft }
            if (node.controllers.isNotEmpty()) {
                Text("Celulares autorizados", fontSize = 14.sp)
                node.controllers.forEach { p ->
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Text(p.name, Modifier.weight(1f))
                        TextButton({ hub.node.revoke(p.id) }) { Text("Remover", color = H.Red) }
                    }
                }
            }
        }
    }
}

@Composable
private fun DualAudioCard() {
    val activity = LocalActivity.current
    Section("Sem segundo aparelho")
    Glass(onClick = { activity?.let(SystemPanels::audioOutput) }) {
        Item(R.drawable.ic_headset, "Saída de áudio e Dual Audio", "Celulares Samsung compatíveis tocam em duas caixas direto pelo sistema") { Icon(painterResource(R.drawable.ic_chevron), null, tint = H.Muted) }
    }
}

private fun localAddress(): String? = runCatching {
    NetworkInterface.getNetworkInterfaces().asSequence().filter { it.isUp && !it.isLoopback }
        .sortedByDescending { it.name.startsWith("wlan") || it.name.startsWith("ap") }
        .flatMap { it.inetAddresses.asSequence() }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
}.getOrNull()
