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
import android.media.MediaRouter2
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    companion object {
        const val ACTION_OPEN_MEDIA_OUTPUT = "com.fabiohuntter.huntterconnect.OPEN_MEDIA_OUTPUT"
    }

    private val requestCode = 410
    private var pendingMediaOutput = false
    private lateinit var root: LinearLayout
    private lateinit var status: TextView
    private lateinit var results: LinearLayout
    private var scanner: BluetoothLeScanner? = null
    private val found = linkedMapOf<String, ScanResult>()

    private val navy = Color.rgb(8, 13, 27)
    private val panel = Color.rgb(20, 31, 52)
    private val blue = Color.rgb(73, 168, 255)
    private val muted = Color.rgb(174, 190, 213)

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            runOnUiThread {
                found[result.device.address ?: result.hashCode().toString()] = result
                renderDevices()
            }
        }
        override fun onScanFailed(errorCode: Int) {
            runOnUiThread { status.text = "Busca não concluída (código $errorCode). Tente novamente." }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = navy
        window.navigationBarColor = navy
        buildScreen()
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
        if (pendingMediaOutput) {
            pendingMediaOutput = false
            window.decorView.post { showAudioOutput() }
        }
    }

    private fun buildScreen() {
        val page = ScrollView(this).apply { setBackgroundColor(navy) }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(24), dp(18), dp(30))
            setBackgroundColor(navy)
        }
        page.addView(root)
        root.addView(label("HUNTTER", 13, blue, true))
        root.addView(label("CONNECT", 30, Color.WHITE, true))
        root.addView(label("CENTRAL INTELIGENTE DE CONEXÕES", 10, muted, true).apply { setPadding(0, dp(2), 0, dp(20)) })

        root.addView(card {
            addView(label("PAINEL DO SISTEMA", 11, Color.rgb(91, 220, 176), true))
            addView(label("Tudo conectado. Tudo organizado.", 18, Color.WHITE, true).apply { setPadding(0, dp(7), 0, dp(5)) })
            status = label("Verificando Bluetooth…", 12, muted, false)
            addView(status)
        })

        section("CONEXÕES")
        root.addView(card {
            addView(label("BLUETOOTH & TWS", 16, blue, true))
            addView(label("Localize dispositivos próximos, consulte os pareados e abra os controles de áudio do celular.", 12, muted, false).apply { setPadding(0, dp(7), 0, dp(12)) })
            actionButton("PROCURAR DISPOSITIVOS") { beginScan() }
            actionButton("DISPOSITIVOS PAREADOS") { showPairedDevices() }
            actionButton("SAÍDA DE ÁUDIO / DUAL AUDIO") { showAudioOutput() }
        })
        section("FERRAMENTAS")
        root.addView(card {
            addView(label("AUTOMAÇÕES", 16, Color.rgb(91, 220, 176), true))
            addView(label("Atalhos rápidos para preparar o celular para suas tarefas. As ações respeitam as permissões e os controles do Android.", 12, muted, false).apply { setPadding(0, dp(7), 0, dp(12)) })
            actionButton("ABRIR BLUETOOTH") { openSetting(Settings.ACTION_BLUETOOTH_SETTINGS, "Bluetooth") }
            actionButton("ABRIR WI-FI") { openSetting(Settings.ACTION_WIFI_SETTINGS, "Wi-Fi") }
            actionButton("ABRIR CONFIGURAÇÕES DO SISTEMA") { openSetting(Settings.ACTION_SETTINGS, "Configurações") }
        })
        root.addView(card {
            addView(label("REDE & WI-FI", 16, blue, true))
            addView(label("Acesse as configurações de rede do Android para escolher uma rede e gerenciar conexões.", 12, muted, false).apply { setPadding(0, dp(7), 0, dp(12)) })
            actionButton("GERENCIAR REDE") { openSetting(Settings.ACTION_WIRELESS_SETTINGS, "Rede e conexões") }
        })
        root.addView(card {
            addView(label("MIDI & MÚSICA", 16, blue, true))
            addView(label("Área preparada para ferramentas MIDI. O controle e a comunicação MIDI ainda não estão implementados nesta versão.", 12, muted, false).apply { setPadding(0, dp(7), 0, dp(12)) })
            actionButton("ABRIR APLICATIVOS DE MÚSICA") { openMusicApps() }
        })
        root.addView(card {
            addView(label("OBS STUDIO", 16, blue, true))
            addView(label("A integração com o OBS no computador será feita por rede. Nesta versão, o módulo está em preparação.", 12, muted, false).apply { setPadding(0, dp(7), 0, dp(12)) })
            actionButton("VER OPÇÕES DE CONEXÃO") { toast("A integração OBS será habilitada em uma próxima etapa.") }
        })
        root.addView(card {
            addView(label("USB & HARDWARE", 16, blue, true))
            addView(label("Conexão USB depende do acessório e das permissões específicas do Android. O gerenciamento ainda está em desenvolvimento.", 12, muted, false).apply { setPadding(0, dp(7), 0, dp(12)) })
            actionButton("CONSULTAR CONEXÕES") { openSetting(Settings.ACTION_SETTINGS, "Configurações do Android") }
        })

        section("DISPOSITIVOS ENCONTRADOS")
        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(results, matchWrap())
        root.addView(label("HUNTTER CONNECT  •  ANDROID  •  v0.3.0", 10, Color.GRAY, false).apply { setPadding(0, dp(22), 0, 0) })
        setContentView(page)
    }

    private fun section(title: String) {
        root.addView(label(title, 11, muted, true).apply { setPadding(dp(2), dp(22), 0, dp(9)) })
    }

    private fun refreshBluetoothStatus() {
        if (!hasBluetoothPermissions()) {
            status.text = "Permita o acesso ao Bluetooth para consultar seus dispositivos."
            return
        }
        try {
            val adapter = bluetoothAdapter()
            status.text = when {
                adapter == null -> "Bluetooth não disponível neste aparelho."
                !adapter.isEnabled -> "Bluetooth desligado • toque em Abrir Bluetooth."
                else -> "Bluetooth ligado • central pronta para localizar dispositivos."
            }
        } catch (_: SecurityException) {
            status.text = "Aguardando autorização do Bluetooth."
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
        try {
            scanner = adapter.bluetoothLeScanner
            if (scanner == null) { toast("Busca Bluetooth LE indisponível."); return }
            found.clear()
            renderDevices()
            status.text = "Procurando dispositivos Bluetooth LE por até 12 segundos…"
            scanner?.startScan(scanCallback)
            root.postDelayed({
                try { scanner?.stopScan(scanCallback) } catch (_: SecurityException) { }
                if (status.text.toString().startsWith("Procurando")) status.text = "Busca finalizada. Confira os resultados abaixo."
            }, 12_000)
        } catch (_: SecurityException) { toast("Autorize o Bluetooth e tente novamente.") }
        catch (e: Exception) { toast("Não foi possível iniciar a busca: ${e.localizedMessage ?: "erro"}") }
    }

    private fun showPairedDevices() {
        if (!hasBluetoothPermissions()) { requestBluetoothPermissions(); return }
        results.removeAllViews()
        try {
            val devices: Set<BluetoothDevice> = bluetoothAdapter()?.bondedDevices ?: emptySet()
            if (devices.isEmpty()) addEmpty("Nenhum dispositivo pareado encontrado.")
            devices.forEach { device ->
                val name = try { device.name ?: "Dispositivo sem nome" } catch (_: SecurityException) { "Dispositivo Bluetooth" }
                addPairedDeviceCard(name, "Pareado • ${device.address}")
            }
            status.text = "Dispositivos pareados neste celular: ${devices.size}"
        } catch (_: SecurityException) { toast("O Android não autorizou a leitura dos dispositivos pareados.") }
    }

    private fun renderDevices() {
        results.removeAllViews()
        if (found.isEmpty()) { addEmpty("Nenhum anúncio BLE encontrado. Alguns fones não anunciam esse tipo de sinal."); return }
        found.values.sortedByDescending { it.rssi }.forEach { result ->
            val name = result.scanRecord?.deviceName ?: try { result.device.name } catch (_: SecurityException) { null } ?: "Dispositivo BLE sem nome"
            addDeviceCard(name, "Bluetooth LE • sinal ${result.rssi} dBm • ${result.device.address}")
        }
    }

    private fun addDeviceCard(title: String, detail: String) {
        results.addView(card {
            addView(label(title, 14, Color.WHITE, true))
            addView(label(detail, 11, muted, false).apply { setPadding(0, dp(5), 0, 0) })
        })
    }

    private fun addPairedDeviceCard(title: String, detail: String) {
        results.addView(card {
            addView(label(title, 14, Color.WHITE, true))
            addView(label(detail, 11, muted, false).apply { setPadding(0, dp(5), 0, dp(8)) })
            actionButton("GERENCIAR NO ANDROID") { openSetting(Settings.ACTION_BLUETOOTH_SETTINGS, "Bluetooth") }
        })
    }

    /**
     * Abre o painel "Saída de mídia" do sistema (no Samsung, onde se marca o Dual Audio).
     * Mesma sequência usada pela biblioteca AndroidX (SystemOutputSwitcherDialogController):
     * Android 14+ usa a função oficial; Android 12/13 avisa a SystemUI; Android 11 abre o painel antigo.
     * Se nada funcionar, abre as configurações de Bluetooth.
     */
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

    private fun addEmpty(message: String) { results.addView(card { addView(label(message, 12, muted, false)) }) }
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
                toast("Permissões concedidas. Você já pode usar a busca Bluetooth.")
            } else toast("Sem as permissões, o Android não permite procurar dispositivos.")
        }
    }

    override fun onDestroy() {
        try { scanner?.stopScan(scanCallback) } catch (_: Exception) { }
        super.onDestroy()
    }

    private fun bluetoothAdapter(): BluetoothAdapter? = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    private fun label(text: String, size: Int, color: Int, bold: Boolean) = TextView(this).apply {
        this.text = text
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun card(content: LinearLayout.() -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(15), dp(15), dp(15), dp(15))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(panel)
            cornerRadius = dp(16).toFloat()
            setStroke(dp(1), Color.rgb(34, 49, 73))
        }
        content()
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.bottomMargin = dp(11)
        layoutParams = params
    }

    private fun LinearLayout.actionButton(title: String, action: () -> Unit) {
        addButton(title, action)
    }

    private fun LinearLayout.addButton(title: String, action: () -> Unit) {
        addView(Button(this@MainActivity).apply {
            text = title
            isAllCaps = false
            setTextColor(Color.WHITE)
            setOnClickListener { action() }
        }, matchWrap().apply { topMargin = dp(5) })
    }

    private fun matchWrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
