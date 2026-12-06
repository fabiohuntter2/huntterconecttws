package com.fabiohuntter.huntterconnect

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.MediaRouter2
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.fabiohuntter.huntter.core.Protocol
import com.fabiohuntter.huntterconnect.ui.HuntterUi

class MainActivity : Activity() {
    companion object {
        const val ACTION_OPEN_MEDIA_OUTPUT = "com.fabiohuntter.huntterconnect.OPEN_MEDIA_OUTPUT"
        private const val VERSION = "v0.4.2"
        private const val TAB_HOME = 0
        private const val TAB_DEVICES = 1
        private const val TAB_SETTINGS = 2
        private const val TAB_ABOUT = 3
    }

    private val requestCode = 410
    private var pendingMediaOutput = false
    private var currentTab = TAB_HOME

    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var navBar: LinearLayout
    private lateinit var results: LinearLayout
    private var status: TextView? = null
    private var statusMessage = "Verificando Bluetooth…"

    private var scanner: BluetoothLeScanner? = null
    private var scanning = false
    private val stopScanTask = Runnable { stopScan(finished = true) }
    private val found = linkedMapOf<String, ScanResult>()

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            runOnUiThread {
                found[result.device.address ?: result.hashCode().toString()] = result
                renderDevices()
            }
        }
        override fun onScanFailed(errorCode: Int) {
            runOnUiThread {
                scanning = false
                setStatus("Busca não concluída (código $errorCode). Tente novamente.")
            }
        }
    }

    // ───────────────────────── ciclo de vida ─────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        buildShell()
        showTab(TAB_HOME)
        refreshBluetoothStatus()
        pendingMediaOutput = intent?.action == ACTION_OPEN_MEDIA_OUTPUT
    }

    // Atalho do ícone "Saída de mídia": o painel só abre com o app em primeiro plano,
    // por isso a abertura é feita em onResume.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == ACTION_OPEN_MEDIA_OUTPUT) pendingMediaOutput = true
    }

    override fun onResume() {
        super.onResume()
        refreshBluetoothStatus()
        if (pendingMediaOutput) {
            pendingMediaOutput = false
            window.decorView.post { showAudioOutput() }
        }
    }

    override fun onDestroy() {
        stopScan(finished = false)
        super.onDestroy()
    }

    // ───────────────────────── estrutura da tela ─────────────────────────

    /** Fundo, área rolável e barra inferior (Início, Dispositivos, Configurações, Sobre). */
    @Suppress("DEPRECATION")
    private fun buildShell() {
        // Tela de ponta a ponta: o app desenha atrás das barras do sistema e se afasta delas
        // pelo espaço que o Android informa (necessário no Android 15).
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }

        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = HuntterUi.screenBackground()
        }
        scroll = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(24))
        }
        scroll.addView(content)
        shell.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = HuntterUi.glass(this@MainActivity, radiusDp = 22)
            setPadding(dp(6), dp(8), dp(6), dp(8))
        }
        HuntterUi.glow(navBar, 10)
        shell.addView(navBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(12), 0, dp(12), dp(10))
        })

        shell.setOnApplyWindowInsetsListener { v, insets ->
            val top: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                top = bars.top; bottom = bars.bottom
            } else {
                top = insets.systemWindowInsetTop; bottom = insets.systemWindowInsetBottom
            }
            v.setPadding(0, top, 0, bottom)
            insets
        }
        setContentView(shell)
    }

    private fun showTab(tab: Int) {
        currentTab = tab
        content.removeAllViews()
        (results.parent as? ViewGroup)?.removeView(results)
        status = null
        when (tab) {
            TAB_HOME -> buildHome()
            TAB_DEVICES -> buildDevices()
            TAB_SETTINGS -> buildSettings()
            else -> buildAbout()
        }
        renderNavBar()
        scroll.scrollTo(0, 0)
    }

    private fun renderNavBar() {
        navBar.removeAllViews()
        listOf(
            Triple(TAB_HOME, R.drawable.ic_home, "Início"),
            Triple(TAB_DEVICES, R.drawable.ic_devices, "Dispositivos"),
            Triple(TAB_SETTINGS, R.drawable.ic_tune, "Configurações"),
            Triple(TAB_ABOUT, R.drawable.ic_info, "Sobre"),
        ).forEach { (tab, icon, title) ->
            val selected = tab == currentTab
            val color = if (selected) HuntterUi.CYAN else HuntterUi.MUTED
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, dp(4))
                contentDescription = title
                setOnClickListener { if (tab != currentTab) showTab(tab) }
                isClickable = true
            }
            item.addView(ImageView(this).apply {
                setImageResource(icon)
                imageTintList = android.content.res.ColorStateList.valueOf(color)
            }, LinearLayout.LayoutParams(dp(24), dp(24)))
            item.addView(HuntterUi.text(this, title, 11f, color, bold = selected).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(3), 0, 0)
            })
            navBar.addView(item, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    // ───────────────────────── tela: Início ─────────────────────────

    private fun buildHome() {
        content.addView(ImageView(this).apply {
            setImageResource(R.drawable.huntter_logo)
            contentDescription = "Logo HUNTTER CONNECT"
        }, LinearLayout.LayoutParams(dp(112), dp(112)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(8) })

        content.addView(HuntterUi.silverTitle(this, "HUNTTER", 36f), centered(top = 6))
        content.addView(HuntterUi.blueTitle(this, "CONNECT", 30f), centered(top = 2))
        content.addView(HuntterUi.text(this, "Ecossistema de Comunicação", 15f, HuntterUi.TEXT, bold = true).apply { gravity = Gravity.CENTER }, centered(top = 12))
        content.addView(HuntterUi.text(this, "Áudio  •  Controle  •  Automação", 12.5f, HuntterUi.MUTED).apply { gravity = Gravity.CENTER }, centered(top = 2, bottom = 18))

        addStatusPanel()

        moduleRow(R.drawable.ic_bluetooth, "Bluetooth", "Procure e veja seus dispositivos") { showTab(TAB_DEVICES) }
        moduleRow(R.drawable.ic_headset, "Áudio TWS", "Som em duas caixas (Dual Audio)") { showAudioOutput() }
        moduleRow(R.drawable.ic_bolt, "Automações", "Automatize suas ações", inDevelopment = true) {
            inDevelopment("Automações", "As automações do ecossistema HUNTTER ainda não foram implementadas. Os atalhos do Android estão em Configurações.")
        }
        moduleRow(R.drawable.ic_music, "MIDI & Música", "Abrir apps de música  •  MIDI em breve") { openMusicApps() }
        moduleRow(R.drawable.ic_studio, "OBS & Studio", "Transmissão e produção", inDevelopment = true) {
            inDevelopment("OBS & Studio", "A integração com o OBS Studio no computador será feita pela rede, numa próxima etapa. Ainda não funciona nesta versão.")
        }
        moduleRow(R.drawable.ic_wifi, "Rede e Wi-Fi", "Escolher a rede e as conexões") {
            openSetting(Settings.ACTION_WIFI_SETTINGS, "Wi-Fi")
        }

        content.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = HuntterUi.glass(this@MainActivity, strokeAlpha = 0x99)
            addView(HuntterUi.blueTitle(this@MainActivity, "HUNTTER CONNECT", 17f))
            addView(HuntterUi.text(this@MainActivity, "Mais que um app. Um ecossistema.", 13f, HuntterUi.TEXT).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(4), 0, 0)
            })
        }, HuntterUi.matchWrap(this, 6).apply { topMargin = dp(10) })
        footer()
    }

    /** Linha de módulo: ícone, título, descrição e seta (ou selo "EM DESENVOLVIMENTO"). */
    private fun moduleRow(icon: Int, title: String, subtitle: String, inDevelopment: Boolean = false, action: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(12), dp(12))
            setOnClickListener { action() }
        }
        HuntterUi.touchable(row, HuntterUi.glass(this))
        HuntterUi.glow(row)
        row.addView(HuntterUi.iconBadge(this, icon, tint = if (inDevelopment) HuntterUi.MUTED else HuntterUi.CYAN))
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(8), 0)
            addView(HuntterUi.text(this@MainActivity, title, 16f, HuntterUi.TEXT, bold = true))
            addView(HuntterUi.text(this@MainActivity, subtitle, 12.5f, HuntterUi.MUTED).apply { setPadding(0, dp(2), 0, 0) })
            if (inDevelopment) addView(HuntterUi.chip(this@MainActivity, "EM DESENVOLVIMENTO"), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        }
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_chevron)
            imageTintList = android.content.res.ColorStateList.valueOf(HuntterUi.MUTED)
        }, LinearLayout.LayoutParams(dp(22), dp(22)))
        content.addView(row, HuntterUi.matchWrap(this, 11))
    }

    /** Painel com o estado do Bluetooth (usado no Início e em Dispositivos). */
    private fun addStatusPanel() {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = HuntterUi.glass(this@MainActivity, strokeAlpha = 0x44)
        }
        panel.addView(View(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(HuntterUi.CYAN)
            }
        }, LinearLayout.LayoutParams(dp(9), dp(9)))
        val text = HuntterUi.text(this, statusMessage, 12.5f, HuntterUi.MUTED).apply { setPadding(dp(10), 0, 0, 0) }
        status = text
        panel.addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(panel, HuntterUi.matchWrap(this, 14))
    }

    // ───────────────────────── tela: Dispositivos ─────────────────────────

    private fun buildDevices() {
        screenTitle("Dispositivos", "Bluetooth do celular e equipamentos HUNTTER")
        addStatusPanel()
        actionButton(R.drawable.ic_search, "Procurar dispositivos (Bluetooth LE)") { beginScan() }
        actionButton(R.drawable.ic_bluetooth, "Dispositivos pareados") { showPairedDevices() }
        actionButton(R.drawable.ic_headset, "Saída de áudio / Dual Audio") { showAudioOutput() }

        sectionLabel("RESULTADOS")
        content.addView(results, HuntterUi.matchWrap(this))
        if (results.childCount == 0) addEmpty("Toque em Procurar ou em Dispositivos pareados.")

        sectionLabel("EQUIPAMENTOS HUNTTER")
        infoPanel(R.drawable.ic_link, "HUNTTER Link", "Placa HUNTTER que leva o som do celular, pelo Wi-Fi, para caixas Bluetooth de qualquer marca.", inDevelopment = true)
        footer()
    }

    // ───────────────────────── tela: Configurações ─────────────────────────

    private fun buildSettings() {
        screenTitle("Configurações", "Permissões e atalhos do Android")
        sectionLabel("PERMISSÕES")
        val granted = hasBluetoothPermissions()
        actionButton(R.drawable.ic_bluetooth, if (granted) "Bluetooth autorizado  ✓" else "Autorizar o Bluetooth") {
            if (hasBluetoothPermissions()) toast("O Bluetooth já está autorizado.") else requestBluetoothPermissions()
        }
        sectionLabel("ATALHOS DO ANDROID")
        actionButton(R.drawable.ic_bluetooth, "Abrir Bluetooth") { openSetting(Settings.ACTION_BLUETOOTH_SETTINGS, "Bluetooth") }
        actionButton(R.drawable.ic_wifi, "Abrir Wi-Fi") { openSetting(Settings.ACTION_WIFI_SETTINGS, "Wi-Fi") }
        actionButton(R.drawable.ic_link, "Rede e conexões") { openSetting(Settings.ACTION_WIRELESS_SETTINGS, "Rede e conexões") }
        actionButton(R.drawable.ic_tune, "Configurações do sistema") { openSetting(Settings.ACTION_SETTINGS, "Configurações") }
        sectionLabel("USB & HARDWARE")
        infoPanel(R.drawable.ic_devices, "Acessórios USB", "O gerenciamento de acessórios USB HUNTTER ainda está em desenvolvimento.", inDevelopment = true)
        footer()
    }

    // ───────────────────────── tela: Sobre ─────────────────────────

    private fun buildAbout() {
        content.addView(ImageView(this).apply { setImageResource(R.drawable.huntter_logo) },
            LinearLayout.LayoutParams(dp(88), dp(88)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(8) })
        content.addView(HuntterUi.silverTitle(this, "HUNTTER", 28f), centered(top = 6))
        content.addView(HuntterUi.blueTitle(this, "CONNECT", 23f), centered(top = 2))
        content.addView(HuntterUi.text(this, "Conectando seu mundo.  •  $VERSION", 12.5f, HuntterUi.MUTED).apply { gravity = Gravity.CENTER }, centered(top = 8, bottom = 18))

        infoPanel(R.drawable.ic_info, "O que é", "A central de comunicação e gerenciamento do ecossistema HUNTTER: áudio, controle e automação entre equipamentos HUNTTER.")
        sectionLabel("JÁ FUNCIONA")
        infoPanel(R.drawable.ic_bluetooth, "Bluetooth", "Busca Bluetooth LE e lista de dispositivos pareados.")
        infoPanel(R.drawable.ic_headset, "Duas caixas (Samsung)", "Guia do Dual Audio, para tocar em duas caixas Bluetooth de qualquer marca.")
        infoPanel(R.drawable.ic_tune, "Atalhos do Android", "Bluetooth, Wi-Fi, rede, configurações e apps de música.")
        sectionLabel("EM DESENVOLVIMENTO")
        infoPanel(R.drawable.ic_link, "HUNTTER Link e Protocolo HUNTTER", "Som em caixas de qualquer marca, em qualquer celular, com comunicação segura entre equipamentos HUNTTER. Módulo core com o quadro do protocolo v${Protocol.VERSION} já incluído; pareamento e comandos ainda não.", inDevelopment = true)
        infoPanel(R.drawable.ic_studio, "MIDI, OBS Studio, USB e Automações", "Módulos futuros do HUNTTER STUDIO e HUNTTER CONTROL.", inDevelopment = true)
        footer()
    }

    // ───────────────────────── componentes das telas ─────────────────────────

    private fun screenTitle(title: String, subtitle: String) {
        content.addView(HuntterUi.text(this, title, 26f, HuntterUi.TEXT, bold = true), HuntterUi.matchWrap(this).apply { topMargin = dp(10) })
        content.addView(HuntterUi.text(this, subtitle, 13f, HuntterUi.MUTED), HuntterUi.matchWrap(this, 16).apply { topMargin = dp(2) })
    }

    private fun sectionLabel(title: String) {
        content.addView(HuntterUi.text(this, title, 11.5f, HuntterUi.CYAN, bold = true).apply { letterSpacing = 0.12f },
            HuntterUi.matchWrap(this, 9).apply { topMargin = dp(14) })
    }

    /** Botão de ação em vidro, com ícone. */
    private fun actionButton(icon: Int, title: String, action: () -> Unit) {
        val button = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener { action() }
        }
        HuntterUi.touchable(button, HuntterUi.glass(this, radiusDp = 14, strokeAlpha = 0x99))
        button.addView(ImageView(this).apply {
            setImageResource(icon)
            imageTintList = android.content.res.ColorStateList.valueOf(HuntterUi.CYAN)
        }, LinearLayout.LayoutParams(dp(22), dp(22)))
        button.addView(HuntterUi.text(this, title, 14.5f, HuntterUi.TEXT, bold = true).apply { setPadding(dp(12), 0, 0, 0) })
        content.addView(button, HuntterUi.matchWrap(this, 9))
    }

    /** Painel informativo (sem ação). */
    private fun infoPanel(icon: Int, title: String, text: String, inDevelopment: Boolean = false) {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = HuntterUi.glass(this@MainActivity, strokeAlpha = 0x44)
        }
        panel.addView(HuntterUi.iconBadge(this, icon, sizeDp = 38, tint = if (inDevelopment) HuntterUi.MUTED else HuntterUi.CYAN))
        panel.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
            addView(HuntterUi.text(this@MainActivity, title, 14.5f, HuntterUi.TEXT, bold = true))
            addView(HuntterUi.text(this@MainActivity, text, 12.5f, HuntterUi.MUTED).apply { setPadding(0, dp(3), 0, 0) })
            if (inDevelopment) addView(HuntterUi.chip(this@MainActivity, "EM DESENVOLVIMENTO"), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(panel, HuntterUi.matchWrap(this, 9))
    }

    private fun footer() {
        content.addView(HuntterUi.text(this, "HUNTTER CONNECT  •  ANDROID  •  $VERSION", 10.5f, 0xFF5D6B82.toInt()).apply {
            gravity = Gravity.CENTER; letterSpacing = 0.08f
        }, centered(top = 18))
    }

    private fun centered(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(top); bottomMargin = dp(bottom)
        }

    private fun inDevelopment(title: String, message: String) {
        AlertDialog.Builder(this).setTitle("$title — em desenvolvimento").setMessage(message).setPositiveButton("Entendi", null).show()
    }

    private fun setStatus(message: String) {
        statusMessage = message
        status?.text = message
    }

    // ───────────────────────── Bluetooth ─────────────────────────

    private fun refreshBluetoothStatus() {
        if (!hasBluetoothPermissions()) {
            setStatus("Permita o acesso ao Bluetooth para consultar seus dispositivos.")
            return
        }
        try {
            val adapter = bluetoothAdapter()
            setStatus(when {
                adapter == null -> "Bluetooth não disponível neste aparelho."
                !adapter.isEnabled -> "Bluetooth desligado  •  abra o Bluetooth em Configurações."
                scanning -> statusMessage
                else -> "Bluetooth ligado  •  central pronta para localizar dispositivos."
            })
        } catch (_: SecurityException) {
            setStatus("Aguardando autorização do Bluetooth.")
        }
    }

    private fun beginScan() {
        if (!hasBluetoothPermissions()) { requestBluetoothPermissions(); return }
        val adapter = bluetoothAdapter()
        if (adapter == null) { toast("Bluetooth não disponível neste aparelho."); return }
        if (!adapter.isEnabled) {
            openSetting(Settings.ACTION_BLUETOOTH_SETTINGS, "Bluetooth")
            return
        }
        // Tocar de novo durante a busca reinicia a busca (antes dava erro "código 1").
        stopScan(finished = false)
        try {
            scanner = adapter.bluetoothLeScanner
            if (scanner == null) { toast("Busca Bluetooth LE indisponível."); return }
            found.clear()
            renderDevices()
            setStatus("Procurando dispositivos Bluetooth LE por até 12 segundos…")
            scanner?.startScan(scanCallback)
            scanning = true
            content.postDelayed(stopScanTask, 12_000)
        } catch (_: SecurityException) { toast("Autorize o Bluetooth e tente novamente.") }
        catch (e: Exception) { toast("Não foi possível iniciar a busca: ${e.localizedMessage ?: "erro"}") }
    }

    private fun stopScan(finished: Boolean) {
        content.removeCallbacks(stopScanTask)
        if (scanning) {
            try { scanner?.stopScan(scanCallback) } catch (_: Exception) { }
            scanning = false
            if (finished) setStatus("Busca finalizada  •  ${found.size} dispositivo(s) encontrado(s).")
        }
    }

    private fun showPairedDevices() {
        if (!hasBluetoothPermissions()) { requestBluetoothPermissions(); return }
        stopScan(finished = false)
        results.removeAllViews()
        try {
            val devices: Set<BluetoothDevice> = bluetoothAdapter()?.bondedDevices ?: emptySet()
            if (devices.isEmpty()) addEmpty("Nenhum dispositivo pareado encontrado.")
            devices.forEach { device ->
                val name = try { device.name ?: "Dispositivo sem nome" } catch (_: SecurityException) { "Dispositivo Bluetooth" }
                addDeviceCard(name, "Pareado  •  ${device.address}", manage = true)
            }
            setStatus("Dispositivos pareados neste celular: ${devices.size}")
        } catch (_: SecurityException) { toast("O Android não autorizou a leitura dos dispositivos pareados.") }
    }

    private fun renderDevices() {
        results.removeAllViews()
        if (found.isEmpty()) { addEmpty("Nenhum anúncio BLE encontrado ainda. Alguns fones não anunciam esse tipo de sinal."); return }
        found.values.sortedByDescending { it.rssi }.forEach { result ->
            val name = result.scanRecord?.deviceName ?: try { result.device.name } catch (_: SecurityException) { null } ?: "Dispositivo BLE sem nome"
            addDeviceCard(name, "Bluetooth LE  •  sinal ${result.rssi} dBm  •  ${result.device.address}", manage = false)
        }
    }

    private fun addDeviceCard(title: String, detail: String, manage: Boolean) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(12), dp(12))
        }
        if (manage) {
            HuntterUi.touchable(card, HuntterUi.glass(this, strokeAlpha = 0x55))
            card.setOnClickListener { openSetting(Settings.ACTION_BLUETOOTH_SETTINGS, "Bluetooth") }
        } else card.background = HuntterUi.glass(this, strokeAlpha = 0x55)
        card.addView(HuntterUi.iconBadge(this, R.drawable.ic_bluetooth, sizeDp = 38))
        card.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(6), 0)
            addView(HuntterUi.text(this@MainActivity, title, 14.5f, HuntterUi.TEXT, bold = true))
            addView(HuntterUi.text(this@MainActivity, detail, 11.5f, HuntterUi.MUTED).apply { setPadding(0, dp(3), 0, 0) })
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (manage) card.addView(HuntterUi.chip(this, "GERENCIAR", HuntterUi.CYAN))
        results.addView(card, HuntterUi.matchWrap(this, 9))
    }

    private fun addEmpty(message: String) {
        results.addView(HuntterUi.text(this, message, 12.5f, HuntterUi.MUTED).apply {
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = HuntterUi.glass(this@MainActivity, strokeAlpha = 0x33)
        }, HuntterUi.matchWrap(this, 9))
    }

    // ───────────────────────── áudio ─────────────────────────

    /**
     * Samsung: o painel com Dual Audio (marcar duas caixas) fica no painel rápido da Samsung
     * e não tem comando público para outro app abrir. Por isso mostramos o passo a passo.
     * Outras marcas: abre direto o painel de saída do Android.
     */
    private fun showAudioOutput() {
        if (!Build.MANUFACTURER.equals("samsung", ignoreCase = true)) { openMediaOutput(); return }
        AlertDialog.Builder(this)
            .setTitle("Som em duas caixas (Dual Audio)")
            .setMessage(
                "1. Deixe as duas caixas Bluetooth conectadas ao celular.\n" +
                "2. Toque uma música (Spotify, YouTube…) com o som fora do silencioso.\n" +
                "3. Puxe o painel do topo da tela para baixo.\n" +
                "4. No cartão da música, toque no ícone de saída de áudio (alto-falante).\n" +
                "5. Marque as duas caixas.\n\n" +
                "Funciona com até duas caixas Bluetooth, de qualquer marca."
            )
            .setPositiveButton("Entendi", null)
            .setNeutralButton("Abrir Bluetooth") { _, _ -> openSetting(Settings.ACTION_BLUETOOTH_SETTINGS, "Bluetooth") }
            .show()
    }

    /**
     * Abre o painel "Saída de mídia" do sistema.
     * Mesma sequência usada pela biblioteca AndroidX (SystemOutputSwitcherDialogController):
     * Android 14+ usa a função oficial; Android 12/13 avisa a SystemUI; Android 11 abre o painel antigo.
     * Se nada funcionar, abre as configurações de Bluetooth.
     */
    private fun openMediaOutput() {
        val opened = try {
            (Build.VERSION.SDK_INT >= 34 && MediaRouter2.getInstance(this).showSystemOutputSwitcher()) ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && sendSystemUiMediaOutputBroadcast()) ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && startLegacyMediaOutputPanel())
        } catch (_: Exception) { false }
        if (!opened) {
            toast("Este aparelho não abriu o painel Saída de mídia. Use o painel rápido > Saída de mídia.")
            openSetting(Settings.ACTION_BLUETOOTH_SETTINGS, "Bluetooth")
        }
    }

    private fun sendSystemUiMediaOutputBroadcast(): Boolean {
        val intent = Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG")
            .setPackage("com.android.systemui")
            .putExtra("package_name", packageName)
        if (packageManager.queryBroadcastReceivers(intent, 0).none { isSystemApp(it.activityInfo?.applicationInfo) }) return false
        sendBroadcast(intent)
        return true
    }

    private fun startLegacyMediaOutputPanel(): Boolean {
        val intent = Intent("com.android.settings.panel.action.MEDIA_OUTPUT")
            .putExtra("com.android.settings.panel.extra.PACKAGE_NAME", packageName)
        val target = packageManager.queryIntentActivities(intent, 0)
            .firstOrNull { isSystemApp(it.activityInfo?.applicationInfo) } ?: return false
        startActivity(intent.setPackage(target.activityInfo.packageName))
        return true
    }

    private fun isSystemApp(info: ApplicationInfo?) =
        info != null && (info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0

    // ───────────────────────── atalhos do Android ─────────────────────────

    private fun openSetting(action: String, name: String) {
        try { startActivity(Intent(action)) }
        catch (_: Exception) {
            try { startActivity(Intent(Settings.ACTION_SETTINGS)) }
            catch (_: Exception) { toast("Não foi possível abrir $name neste aparelho.") }
        }
    }

    private fun openMusicApps() {
        try {
            val intent = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)
            startActivity(intent)
        } catch (_: Exception) { toast("Nenhum aplicativo de música compatível foi encontrado.") }
    }

    // ───────────────────────── permissões ─────────────────────────

    private fun hasBluetoothPermissions() = requiredPermissions().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    private fun requestBluetoothPermissions() { requestPermissions(requiredPermissions(), requestCode) }
    private fun requiredPermissions(): Array<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == this.requestCode) {
            if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
                refreshBluetoothStatus()
                if (currentTab == TAB_SETTINGS) showTab(TAB_SETTINGS)
                toast("Permissões concedidas. Você já pode usar a busca Bluetooth.")
            } else toast("Sem as permissões, o Android não permite procurar dispositivos.")
        }
    }

    private fun bluetoothAdapter(): BluetoothAdapter? = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
