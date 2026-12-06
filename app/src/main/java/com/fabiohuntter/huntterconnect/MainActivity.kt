package com.fabiohuntter.huntterconnect

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val requestCode = 410
    private lateinit var root: LinearLayout
    private lateinit var status: TextView
    private lateinit var results: LinearLayout
    private var scanner: BluetoothLeScanner? = null
    private val found = linkedMapOf<String, ScanResult>()

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            runOnUiThread {
                found[result.device.address ?: result.hashCode().toString()] = result
                renderDevices()
            }
        }
        override fun onScanFailed(errorCode: Int) {
            runOnUiThread { status.text = "A busca falhou (código $errorCode). Tente novamente." }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(8, 13, 27)
        window.navigationBarColor = Color.rgb(8, 13, 27)
        buildScreen()
        refreshBluetoothStatus()
    }

    private fun buildScreen() {
        val page = ScrollView(this).apply { setBackgroundColor(Color.rgb(8, 13, 27)) }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(28))
            setBackgroundColor(Color.rgb(8, 13, 27))
        }
        page.addView(root)
        root.addView(label("HUNTTER CONNECT", 27, Color.WHITE, true))
        root.addView(label("UNIVERSAL DEVICE & COMMUNICATION HUB", 11, Color.rgb(73, 168, 255), true).apply { setPadding(0, dp(3), 0, dp(22)) })
        root.addView(card {
            addView(label("CENTRAL MOBILE", 11, Color.rgb(91, 220, 176), true))
            addView(label("Controle seus dispositivos em um só lugar.", 15, Color.WHITE, true).apply { setPadding(0, dp(8), 0, dp(4)) })
            status = label("Verificando Bluetooth…", 13, Color.LTGRAY, false)
            addView(status)
        })
        root.addView(label("MÓDULOS", 17, Color.WHITE, true).apply { setPadding(0, dp(22), 0, dp(10)) })
        root.addView(card {
            addView(label("BLUETOOTH & TWS", 15, Color.rgb(73, 168, 255), true))
            addView(label("Dispositivos pareados e anúncios Bluetooth LE próximos.", 13, Color.LTGRAY, false).apply { setPadding(0, dp(7), 0, dp(12)) })
            addView(Button(this@MainActivity).apply { text = "PROCURAR DISPOSITIVOS"; isAllCaps = false; setOnClickListener { beginScan() } }, matchWrap())
            addView(Button(this@MainActivity).apply { text = "VER DISPOSITIVOS PAREADOS"; isAllCaps = false; setOnClickListener { showPairedDevices() } }, matchWrap().apply { topMargin = dp(8) })
            addView(Button(this@MainActivity).apply { text = "CONTROLAR SAÍDA DE ÁUDIO"; isAllCaps = false; setOnClickListener { openMediaOutput() } }, matchWrap().apply { topMargin = dp(8) })
            addView(label("Use o painel de mídia do Samsung para selecionar duas caixas no Dual Audio. A disponibilidade depende do Android e do aparelho.", 11, Color.LTGRAY, false).apply { setPadding(0, dp(8), 0, 0) })
        })
        root.addView(label("DISPOSITIVOS ENCONTRADOS", 16, Color.WHITE, true).apply { setPadding(0, dp(22), 0, dp(10)) })
        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(results, matchWrap())
        root.addView(label("PRÓXIMOS MÓDULOS", 16, Color.WHITE, true).apply { setPadding(0, dp(22), 0, dp(10)) })
        listOf("MIDI & MÚSICA", "OBS STUDIO — comunicação com o computador", "USB & HARDWARE", "AUTOMAÇÕES", "REDE & WI-FI").forEach { item -> root.addView(card { addView(label(item, 13, Color.rgb(185, 204, 231), true)) }) }
        root.addView(label("HUNTTER CONNECT • Android • versão 0.1.0", 10, Color.GRAY, false).apply { setPadding(0, dp(24), 0, 0) })
        setContentView(page)
    }

    private fun refreshBluetoothStatus() {
        if (!hasBluetoothPermissions()) {
            status.text = "Autorize o acesso ao Bluetooth para consultar os dispositivos."
            return
        }
        try {
            val adapter = bluetoothAdapter()
            status.text = when {
                adapter == null -> "Este celular não disponibiliza Bluetooth."
                !adapter.isEnabled -> "Bluetooth desligado. Ative-o nas configurações do celular."
                else -> "Bluetooth ligado • pronto para procurar dispositivos."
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
            startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
            toast("Ative o Bluetooth e volte ao aplicativo.")
            return
        }
        try {
            scanner = adapter.bluetoothLeScanner
            if (scanner == null) { toast("A busca Bluetooth LE não está disponível."); return }
            found.clear()
            renderDevices()
            status.text = "Procurando dispositivos Bluetooth LE por até 12 segundos…"
            scanner?.startScan(scanCallback)
            root.postDelayed({
                try { scanner?.stopScan(scanCallback) } catch (_: SecurityException) { }
                if (status.text.toString().startsWith("Procurando")) status.text = "Busca finalizada. Resultados abaixo, se encontrados."
            }, 12_000)
        } catch (_: SecurityException) { toast("Permissão Bluetooth necessária. Autorize e tente novamente.") }
        catch (e: Exception) { toast("Não foi possível iniciar a busca: ${e.localizedMessage ?: "erro desconhecido"}") }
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
        if (found.isEmpty()) { addEmpty("Nenhum dispositivo anunciado ainda. Tente novamente perto do aparelho."); return }
        found.values.sortedByDescending { it.rssi }.forEach { result ->
            val name = result.scanRecord?.deviceName ?: try { result.device.name } catch (_: SecurityException) { null } ?: "Dispositivo BLE sem nome"
            addDeviceCard(name, "Bluetooth LE • sinal ${result.rssi} dBm • ${result.device.address}")
        }
    }
    private fun addDeviceCard(title: String, detail: String) {
        results.addView(card {
            addView(label(title, 14, Color.WHITE, true))
            addView(label(detail, 11, Color.LTGRAY, false).apply { setPadding(0, dp(5), 0, 0) })
        })
    }

    private fun addPairedDeviceCard(title: String, detail: String) {
        results.addView(card {
            addView(label(title, 14, Color.WHITE, true))
            addView(label(detail, 11, Color.LTGRAY, false).apply { setPadding(0, dp(5), 0, dp(8)) })
            addView(Button(this@MainActivity).apply {
                text = "CONECTAR / GERENCIAR"
                isAllCaps = false
                setOnClickListener { openBluetoothSettings() }
            }, matchWrap())
        })
    }

    private fun openMediaOutput() {
        if (!hasBluetoothPermissions()) {
            requestBluetoothPermissions()
            return
        }
        try {
            // O painel de saída é fornecido pelo sistema; nem toda versão/ROM disponibiliza a ação.
            startActivity(Intent("com.android.settings.panel.action.MEDIA_OUTPUT"))
            toast("No painel de mídia, selecione as duas caixas para usar o Dual Audio.")
        } catch (_: Exception) {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
                toast("Este Android não abriu o painel de mídia. Use Saída de mídia no painel rápido da Samsung.")
            } catch (_: Exception) {
                toast("Abra o painel rápido do celular e toque em Saída de mídia.")
            }
        }
    }

    private fun openBluetoothSettings() {
        if (!hasBluetoothPermissions()) {
            requestBluetoothPermissions()
            return
        }
        try {
            startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
            toast("Nas configurações, selecione o dispositivo para conectar ou desconectar.")
        } catch (_: Exception) {
            toast("Não foi possível abrir as configurações Bluetooth deste aparelho.")
        }
    }
    private fun addEmpty(message: String) { results.addView(card { addView(label(message, 12, Color.LTGRAY, false)) }) }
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
                toast("Permissões concedidas. Toque em Procurar dispositivos.")
            } else toast("Sem as permissões, o Android não permite procurar dispositivos.")
        }
    }
    override fun onDestroy() {
        try { scanner?.stopScan(scanCallback) } catch (_: Exception) { }
        super.onDestroy()
    }
    private fun bluetoothAdapter(): BluetoothAdapter? = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private fun label(text: String, size: Int, color: Int, bold: Boolean) = TextView(this).apply {
        this.text = text; textSize = size.toFloat(); setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    private fun card(content: LinearLayout.() -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(15), dp(14), dp(15), dp(14))
        background = android.graphics.drawable.GradientDrawable().apply { setColor(Color.rgb(20, 31, 52)); cornerRadius = dp(14).toFloat() }
        content()
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.bottomMargin = dp(10); layoutParams = params
    }
    private fun matchWrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
