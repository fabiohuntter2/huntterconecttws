package com.fabiohuntter.huntterconnect.ui

import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fabiohuntter.huntterconnect.Hub
import com.fabiohuntter.huntterconnect.R
import com.fabiohuntter.huntterconnect.devices.BtDevice
import com.fabiohuntter.huntterconnect.devices.DeviceHub

@Composable
fun DevicesScreen(hub: Hub) {
    val s by hub.devices.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        hub.devices.refresh()
        if (r.values.any { !it }) hub.message("Sem a permissão, o Android não mostra os aparelhos Bluetooth.")
    }
    fun settings() = SystemPanels.open(context, Settings.ACTION_BLUETOOTH_SETTINGS)

    Title("Aparelhos", "Bluetooth e acessórios USB")
    when {
        !s.supported -> Glass { Item(R.drawable.ic_bluetooth, "Sem Bluetooth", "Este aparelho não tem Bluetooth.", H.Muted) }
        !s.permitted -> Glass {
            Item(R.drawable.ic_bluetooth, "Autorize o Bluetooth", "Necessário para ver e parear caixas, fones e outros aparelhos.")
            Primary("Autorizar", Modifier.fillMaxWidth().padding(top = 12.dp)) { permission.launch(DeviceHub.permissions()) }
        }
        !s.enabled -> Glass {
            Item(R.drawable.ic_bluetooth, "Bluetooth desligado", "Ligue para usar suas caixas e fones.", H.Amber)
            Primary("Abrir Bluetooth", Modifier.fillMaxWidth().padding(top = 12.dp), onClick = ::settings)
        }
        else -> {
            Section("Pareados")
            if (s.paired.isEmpty()) Hint("Nenhum aparelho pareado ainda.")
            s.paired.forEach { d -> DeviceRow(d, if (d.connected) "Conectado" else "Pareado") { TextButton(::settings) { Text("Gerenciar") } } }

            Section("Por perto")
            Primary(if (s.scanning) "Procurando…" else "Procurar aparelhos", Modifier.fillMaxWidth(), R.drawable.ic_search, enabled = !s.scanning) { hub.devices.scan() }
            if (s.nearby.isEmpty()) Hint("Coloque a caixa ou o fone em modo de pareamento antes de procurar.")
            val named = s.nearby.filter { it.name != null }
            named.forEach { d -> DeviceRow(d, if (d.audio) "Caixa ou fone" else "Bluetooth") { TextButton({ hub.devices.pair(d.address) }) { Text("Parear") } } }
            (s.nearby.size - named.size).takeIf { it > 0 }?.let { Hint("E mais $it sem nome.") }
        }
    }

    Section("USB")
    if (s.usb.isEmpty()) Hint("Nenhum acessório ligado ao cabo USB (OTG).")
    s.usb.forEach { u -> Glass { Item(R.drawable.ic_devices, u.name, u.detail) } }
}

@Composable
private fun DeviceRow(d: BtDevice, status: String, action: @Composable () -> Unit) = Glass(highlight = d.connected) {
    Item(if (d.audio) R.drawable.ic_headset else R.drawable.ic_bluetooth, d.name ?: "Aparelho sem nome",
        listOfNotNull(status, d.rssi?.let { if (it > -60) "sinal forte" else if (it > -80) "sinal médio" else "sinal fraco" }).joinToString(" • "), end = action)
}
