package com.fabiohuntter.huntterconnect.ui

import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.fabiohuntter.huntter.core.Protocol
import com.fabiohuntter.huntterconnect.BuildConfig
import com.fabiohuntter.huntterconnect.Hub
import com.fabiohuntter.huntterconnect.R

@Composable
fun SettingsScreen(hub: Hub) {
    val context = LocalContext.current
    var name by rememberSaveable { mutableStateOf(hub.store.deviceName) }
    var saved by rememberSaveable { mutableStateOf(name) }

    Title("Ajustes", "Nome, atalhos e informações")
    Glass {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it.take(24) }, Modifier.fillMaxWidth(), label = { Text("Nome deste aparelho") }, singleLine = true)
            Hint("É como os outros aparelhos HUNTTER veem este.")
            Primary("Salvar nome", Modifier.fillMaxWidth(), enabled = name.isNotBlank() && name != saved) {
                hub.store.deviceName = name; name = hub.store.deviceName; saved = name
                if (hub.node.state.value.on) { hub.node.stop(); hub.node.start() } // anuncia o nome novo
                hub.message("Nome salvo.")
            }
        }
    }

    Section("Atalhos do Android")
    Shortcut(R.drawable.ic_bluetooth, "Bluetooth") { SystemPanels.open(context, Settings.ACTION_BLUETOOTH_SETTINGS) }
    Shortcut(R.drawable.ic_wifi, "Wi-Fi") { SystemPanels.open(context, Settings.ACTION_WIFI_SETTINGS) }
    Shortcut(R.drawable.ic_music, "App de música") { SystemPanels.musicApps(context) }
    Shortcut(R.drawable.ic_tune, "Configurações do sistema") { SystemPanels.open(context, Settings.ACTION_SETTINGS) }

    Section("Sobre")
    Glass {
        Item(R.drawable.ic_info, "HUNTTER CONNECT ${BuildConfig.VERSION_NAME}", "Protocolo HUNTTER v${Protocol.VERSION}")
        Hint("Os aparelhos conversam direto pelo seu Wi-Fi, com pareamento e criptografia. O app não usa servidor na internet e não coleta dados.")
    }
}

@Composable
private fun Shortcut(icon: Int, title: String, onClick: () -> Unit) = Glass(onClick = onClick) {
    Item(icon, title, null) { Icon(painterResource(R.drawable.ic_chevron), null, tint = H.Muted) }
}

@Composable
fun Confirm(title: String, text: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(text) },
    confirmButton = { TextButton({ onDismiss(); onConfirm() }) { Text(action) } },
    dismissButton = { TextButton(onDismiss) { Text("Cancelar") } },
)
