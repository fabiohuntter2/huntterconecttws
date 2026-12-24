package com.fabiohuntter.huntterconnect.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fabiohuntter.huntterconnect.Hub
import com.fabiohuntter.huntterconnect.R
import com.fabiohuntter.huntterconnect.link.PairingPrompt

enum class Screen(val label: String, @DrawableRes val icon: Int, val inBar: Boolean = true) {
    HOME("Início", R.drawable.ic_home),
    SOUND("Som", R.drawable.ic_speaker),
    STUDIO("Studio", R.drawable.ic_studio),
    AUTOMATIONS("Automações", R.drawable.ic_bolt, inBar = false),
    DEVICES("Aparelhos", R.drawable.ic_devices),
    SETTINGS("Ajustes", R.drawable.ic_tune),
}

@Composable
fun HuntterRoot(hub: Hub, start: Screen = Screen.HOME) {
    var screen by rememberSaveable { mutableStateOf(start) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(hub) { hub.messages.collect { snackbar.showSnackbar(it, withDismissAction = true) } }
    BackHandler(screen != Screen.HOME) { screen = Screen.HOME }

    Scaffold(
        Modifier.background(H.Background),
        containerColor = Color.Transparent,
        contentColor = H.Text, // com fundo transparente, o padrao seria texto preto
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar(containerColor = Color(0xF20A1530)) {
                Screen.entries.filter { it.inBar }.forEach { s ->
                    NavigationBarItem(
                        selected = s == screen, onClick = { screen = s },
                        icon = { Icon(painterResource(s.icon), null) },
                        label = { Text(s.label, fontSize = 11.sp, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(selectedIconColor = H.Cyan, selectedTextColor = H.Cyan, indicatorColor = Color(0xFF14336E), unselectedIconColor = H.Muted, unselectedTextColor = H.Muted),
                    )
                }
            }
        },
    ) { padding ->
        key(screen) {
            Page(padding) {
                when (screen) {
                    Screen.HOME -> HomeScreen(hub) { screen = it }
                    Screen.SOUND -> SoundScreen(hub)
                    Screen.STUDIO -> StudioScreen(hub) { screen = Screen.AUTOMATIONS }
                    Screen.AUTOMATIONS -> AutomationsScreen(hub)
                    Screen.DEVICES -> DevicesScreen(hub)
                    Screen.SETTINGS -> SettingsScreen(hub)
                }
            }
        }
    }

    // Ficam por cima de qualquer tela: o pedido de pareamento pode chegar a qualquer momento.
    val asController by hub.controller.prompt.collectAsStateWithLifecycle()
    val asLink by hub.node.prompt.collectAsStateWithLifecycle()
    (asController ?: asLink)?.let { PairingDialog(it) }
}

@Composable
private fun Page(padding: PaddingValues, content: @Composable () -> Unit) = Box(Modifier.fillMaxSize().padding(padding), Alignment.TopCenter) {
    Column(
        Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { content() }
}

@Composable
private fun PairingDialog(prompt: PairingPrompt) = AlertDialog(
    onDismissRequest = {}, // exige uma escolha: fechar sem querer cancelaria o pareamento
    title = { Text("Parear com ${prompt.peerName}?") },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("O mesmo código precisa aparecer nos dois aparelhos:")
            Text(prompt.code.chunked(3).joinToString(" "), Modifier.align(Alignment.CenterHorizontally), fontSize = 40.sp, fontWeight = FontWeight.Black, color = H.Cyan)
            Text("Se os códigos forem diferentes, cancele: alguém pode estar interferindo na conexão.", color = H.Muted, fontSize = 13.sp)
        }
    },
    confirmButton = { TextButton({ prompt.reply(true) }) { Text("São iguais", fontWeight = FontWeight.Bold) } },
    dismissButton = { TextButton({ prompt.reply(false) }) { Text("Cancelar") } },
)
