package com.fabiohuntter.huntterconnect

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.fabiohuntter.huntterconnect.ui.HuntterRoot
import com.fabiohuntter.huntterconnect.ui.HuntterTheme
import com.fabiohuntter.huntterconnect.ui.SystemPanels

class MainActivity : ComponentActivity() {
    private val hub get() = (application as HuntterApp).hub
    private var pendingMediaOutput = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        super.onCreate(savedInstanceState)
        pendingMediaOutput = savedInstanceState == null && intent?.action == ACTION_OPEN_MEDIA_OUTPUT
        setContent { HuntterTheme { HuntterRoot(hub) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == ACTION_OPEN_MEDIA_OUTPUT) pendingMediaOutput = true
    }

    override fun onStart() { super.onStart(); hub.controller.startMonitor(); hub.devices.refresh() }
    override fun onStop() { hub.controller.stopMonitor(); hub.devices.stopScan(); super.onStop() }

    // Atalho do icone "Saida de midia": o painel so abre com o app em primeiro plano.
    override fun onResume() {
        super.onResume()
        if (pendingMediaOutput) { pendingMediaOutput = false; window.decorView.post { SystemPanels.audioOutput(this) } }
    }

    private companion object { const val ACTION_OPEN_MEDIA_OUTPUT = "com.fabiohuntter.huntterconnect.OPEN_MEDIA_OUTPUT" }
}
