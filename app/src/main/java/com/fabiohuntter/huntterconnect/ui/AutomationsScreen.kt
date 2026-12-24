package com.fabiohuntter.huntterconnect.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fabiohuntter.huntter.core.Action
import com.fabiohuntter.huntter.core.MidiMessage
import com.fabiohuntter.huntter.core.Rule
import com.fabiohuntter.huntter.core.Trigger
import com.fabiohuntter.huntterconnect.Hub
import com.fabiohuntter.huntterconnect.R
import java.util.UUID

private val TRIGGERS = mapOf(
    Trigger.MANUAL to "Eu tocar no botão", Trigger.BLUETOOTH_CONNECTED to "Um Bluetooth conectar",
    Trigger.BLUETOOTH_DISCONNECTED to "Um Bluetooth desconectar", Trigger.MIDI_NOTE to "Uma nota MIDI tocar",
)
private val ACTIONS = mapOf(
    Action.OBS_SCENE to "Trocar a cena do OBS", Action.OBS_RECORD to "Iniciar ou parar gravação no OBS", Action.OBS_STREAM to "Iniciar ou encerrar live no OBS",
    Action.OBS_MUTE to "Ligar ou desligar um áudio do OBS", Action.MEDIA_PLAY_PAUSE to "Tocar ou pausar a música", Action.MEDIA_NEXT to "Próxima música",
    Action.LINK_VOLUME to "Mudar o volume das caixas", Action.LINK_STOP to "Parar o som nas caixas",
)

private fun describe(r: Rule): String {
    val trigger = when (r.trigger) {
        Trigger.MANUAL -> "Botão"
        Trigger.MIDI_NOTE -> "Nota ${r.triggerValue.toIntOrNull()?.let(MidiMessage::noteName) ?: r.triggerValue}"
        Trigger.BLUETOOTH_CONNECTED -> "${r.triggerValue.ifBlank { "Qualquer Bluetooth" }} conectar"
        Trigger.BLUETOOTH_DISCONNECTED -> "${r.triggerValue.ifBlank { "Qualquer Bluetooth" }} desconectar"
    }
    val value = if (r.action == Action.LINK_VOLUME) "${r.actionValue}%" else r.actionValue
    return "$trigger → ${ACTIONS[r.action]}" + if (value.isBlank()) "" else ": $value"
}

@Composable
fun AutomationsScreen(hub: Hub) {
    val rules by hub.automations.rules.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<Rule?>(null) }
    var removing by remember { mutableStateOf<Rule?>(null) }

    editing?.let { r ->
        BackHandler { editing = null }
        Editor(hub, r, { editing = null }) { hub.automations.put(it); editing = null }
        return
    }
    Title("Automações", "Quando algo acontecer, o app faz o resto")
    if (rules.isEmpty()) Glass { Item(R.drawable.ic_bolt, "Nenhuma automação ainda", "Exemplo: quando a caixa do estúdio conectar, trocar para a cena “Ao vivo”.") }
    rules.forEach { r ->
        Glass(highlight = r.enabled) {
            Item(R.drawable.ic_bolt, r.name, describe(r), tint = if (r.enabled) H.Cyan else H.Muted) {
                Switch(r.enabled, { hub.automations.put(r.copy(enabled = it)) }, Modifier.semantics { contentDescription = "Ativar ${r.name}" })
            }
            Row(Modifier.padding(top = 4.dp)) {
                TextButton({ hub.automations.run(r) }) { Text("Executar") }
                TextButton({ editing = r }) { Text("Editar") }
                TextButton({ removing = r }) { Text("Excluir", color = H.Red) }
            }
        }
    }
    Primary("Nova automação", Modifier.fillMaxWidth(), R.drawable.ic_add) { editing = Rule(UUID.randomUUID().toString(), "", Trigger.MANUAL, "", Action.OBS_SCENE, "") }
    Hint("As automações funcionam com o app aberto, ou em segundo plano enquanto o som ou o Modo Link estiver ativo.")

    removing?.let { r -> Confirm("Excluir “${r.name}”?", "Não dá para desfazer.", "Excluir", { removing = null }) { hub.automations.remove(r.id) } }
}

@Composable
private fun Editor(hub: Hub, initial: Rule, onDismiss: () -> Unit, onSave: (Rule) -> Unit) {
    var r by remember { mutableStateOf(initial) }
    val obs by hub.obsState.collectAsStateWithLifecycle()
    val devices by hub.devices.state.collectAsStateWithLifecycle()
    val valid = when (r.trigger) { Trigger.MIDI_NOTE -> r.triggerValue.toIntOrNull() in 0..127; else -> true } && when (r.action) {
        Action.OBS_SCENE, Action.OBS_MUTE -> r.actionValue.isNotBlank()
        Action.LINK_VOLUME -> r.actionValue.toIntOrNull() in 0..100
        else -> true
    }
    Title(if (initial.name.isEmpty()) "Nova automação" else "Editar automação", "Escolha quando e o que fazer")
    Glass {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Quando", fontWeight = FontWeight.Bold)
                Choices(TRIGGERS, r.trigger) { r = r.copy(trigger = it, triggerValue = "") }
                when (r.trigger) {
                    Trigger.MANUAL -> Unit
                    Trigger.MIDI_NOTE -> Field("Número da nota (0 a 127)", r.triggerValue, emptyList(), number = true) { r = r.copy(triggerValue = it) }
                    else -> Field("Nome do aparelho (vazio = qualquer um)", r.triggerValue, devices.paired.mapNotNull { it.name }) { r = r.copy(triggerValue = it) }
                }
                Text("Fazer", fontWeight = FontWeight.Bold)
                Choices(ACTIONS, r.action) { r = r.copy(action = it, actionValue = "") }
                when (r.action) {
                    Action.OBS_SCENE -> Field("Nome da cena", r.actionValue, obs.scenes) { r = r.copy(actionValue = it) }
                    Action.OBS_MUTE -> Field("Nome do áudio no OBS", r.actionValue, obs.inputs.map { it.name }) { r = r.copy(actionValue = it) }
                    Action.LINK_VOLUME -> Field("Volume (0 a 100)", r.actionValue, emptyList(), number = true) { r = r.copy(actionValue = it) }
                    else -> Unit
                }
                Field("Nome da automação", r.name, emptyList()) { r = r.copy(name = it) }
            }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Secondary("Cancelar", Modifier.weight(1f), onClick = onDismiss)
        Primary("Salvar", Modifier.weight(1f), enabled = valid) { onSave(r.copy(name = r.name.trim().ifEmpty { ACTIONS.getValue(r.action) })) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(options: Map<T, String>, selected: T, onSelect: (T) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    options.forEach { (value, label) -> FilterChip(value == selected, { if (value != selected) onSelect(value) }, { Text(label) }) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Field(label: String, value: String, suggestions: List<String>, number: Boolean = false, onChange: (String) -> Unit) = Column {
    OutlinedTextField(value, { t -> onChange(if (number) t.filter(Char::isDigit).take(3) else t.take(60)) }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else KeyboardType.Text))
    if (suggestions.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        suggestions.take(8).forEach { s -> FilterChip(s == value, { onChange(s) }, { Text(s) }) }
    }
}
