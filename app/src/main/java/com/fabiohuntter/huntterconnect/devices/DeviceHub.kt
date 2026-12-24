package com.fabiohuntter.huntterconnect.devices

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

data class BtDevice(val address: String, val name: String?, val paired: Boolean, val connected: Boolean = false, val audio: Boolean = false, val rssi: Int? = null)
data class UsbEntry(val name: String, val detail: String)
data class DevicesState(
    val permitted: Boolean = false,
    val supported: Boolean = true,
    val enabled: Boolean = false,
    val scanning: Boolean = false,
    val paired: List<BtDevice> = emptyList(),
    val nearby: List<BtDevice> = emptyList(),
    val usb: List<UsbEntry> = emptyList(),
)

/** Bluetooth (classico e LE) e acessorios USB ligados ao celular. */
@SuppressLint("MissingPermission") // toda leitura passa por permitted() ou runCatching
class DeviceHub(private val context: Context, private val onBluetooth: (connected: Boolean, name: String) -> Unit, private val onError: (String) -> Unit) {
    private val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    private val usb = context.getSystemService(Context.USB_SERVICE) as? UsbManager
    private val handler = Handler(Looper.getMainLooper())
    private val connected = HashSet<String>()
    /** Aparelhos de que ja recebemos algum aviso: o primeiro pode ser a desconexao de quem ja estava conectado. */
    private val seen = HashSet<String>()
    /** Caixas e fones que ja estavam conectados antes de o app abrir. */
    private var a2dp: BluetoothProfile? = null
    private val _state = MutableStateFlow(DevicesState())
    val state: StateFlow<DevicesState> = _state

    private val receiver = object : BroadcastReceiver() {
        @Suppress("DEPRECATION")
        override fun onReceive(c: Context, intent: Intent) {
            val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
            when (intent.action) {
                BluetoothDevice.ACTION_FOUND -> device?.let { found(it, intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE).toInt().takeIf { r -> r > -200 }, null) }
                BluetoothDevice.ACTION_ACL_CONNECTED, BluetoothDevice.ACTION_ACL_DISCONNECTED -> if (device != null) {
                    val on = intent.action == BluetoothDevice.ACTION_ACL_CONNECTED
                    val first = seen.add(device.address)
                    val changed = if (on) connected.add(device.address) else connected.remove(device.address) || first
                    if (changed) runCatching { device.name }.getOrNull()?.let { onBluetooth(on, it) }
                    refresh()
                }
                else -> refresh()
            }
        }
    }

    private val leCallback = object : ScanCallback() {
        override fun onScanResult(type: Int, result: ScanResult) { handler.post { found(result.device, result.rssi, result.scanRecord?.deviceName) } }
    }
    private val stopTask = Runnable { stopScan() }

    init {
        val filter = IntentFilter().apply {
            listOf(
                BluetoothDevice.ACTION_FOUND, BluetoothDevice.ACTION_ACL_CONNECTED, BluetoothDevice.ACTION_ACL_DISCONNECTED,
                BluetoothDevice.ACTION_BOND_STATE_CHANGED, android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED,
                UsbManager.ACTION_USB_DEVICE_ATTACHED, UsbManager.ACTION_USB_DEVICE_DETACHED,
            ).forEach(::addAction)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED) // todas sao acoes protegidas do sistema
        refresh()
    }

    fun permitted() = permissions().all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private var askedProfile = false

    fun refresh() {
        val ok = permitted()
        if (ok && !askedProfile) {
            askedProfile = true
            runCatching {
                adapter?.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) { a2dp = proxy; refresh() }
                    override fun onServiceDisconnected(profile: Int) { a2dp = null }
                }, BluetoothProfile.A2DP)
            }
        }
        val paired = if (!ok) emptyList() else runCatching { adapter?.bondedDevices.orEmpty().map { describe(it, null, null) }.sortedWith(compareBy({ !it.connected }, { !it.audio }, { it.name })) }.getOrDefault(emptyList())
        _state.update { it.copy(permitted = ok, supported = adapter != null, enabled = runCatching { adapter?.isEnabled }.getOrNull() == true, paired = paired, usb = usb?.deviceList?.values.orEmpty().map(::describe)) }
    }

    /** Busca as duas familias: classico (caixas e fones) e LE (sensores, pulseiras, controles). */
    fun scan() {
        val a = adapter ?: return
        stopScan()
        try {
            _state.update { it.copy(scanning = true, nearby = emptyList()) }
            a.startDiscovery()
            a.bluetoothLeScanner?.startScan(leCallback)
            handler.postDelayed(stopTask, 12_000)
        } catch (_: SecurityException) { _state.update { it.copy(scanning = false) }; onError("Autorize o Bluetooth e tente novamente.") }
    }

    fun stopScan() {
        handler.removeCallbacks(stopTask)
        if (!_state.value.scanning) return
        runCatching { adapter?.cancelDiscovery() }
        runCatching { adapter?.bluetoothLeScanner?.stopScan(leCallback) }
        _state.update { it.copy(scanning = false) }
    }

    fun pair(address: String) {
        stopScan() // a busca atrapalha o pareamento
        if (runCatching { adapter?.getRemoteDevice(address)?.createBond() }.getOrNull() != true) onError("O Android não iniciou o pareamento. Coloque o aparelho em modo de pareamento e tente de novo.")
    }

    private fun found(device: BluetoothDevice, rssi: Int?, advertised: String?) {
        val d = describe(device, rssi, advertised)
        if (d.paired) return
        _state.update { s ->
            val old = s.nearby.firstOrNull { it.address == d.address }
            s.copy(nearby = (s.nearby.filter { it.address != d.address } + d.copy(name = d.name ?: old?.name, audio = d.audio || old?.audio == true))
                .sortedWith(compareBy({ it.name == null }, { !it.audio }, { it.name })))
        }
    }

    private fun describe(d: BluetoothDevice, rssi: Int?, advertised: String?) = BtDevice(
        d.address, advertised ?: runCatching { d.name }.getOrNull(),
        paired = runCatching { d.bondState }.getOrNull() == BluetoothDevice.BOND_BONDED,
        connected = d.address in connected || runCatching { a2dp?.getConnectionState(d) }.getOrNull() == BluetoothProfile.STATE_CONNECTED,
        audio = runCatching { d.bluetoothClass?.majorDeviceClass }.getOrNull() == BluetoothClass.Device.Major.AUDIO_VIDEO, rssi = rssi,
    )

    private fun describe(d: UsbDevice): UsbEntry {
        val classes = (0 until d.interfaceCount).map { d.getInterface(it).interfaceClass }.toSet() + d.deviceClass
        val kind = when {
            UsbConstants.USB_CLASS_AUDIO in classes -> "Áudio / MIDI"
            UsbConstants.USB_CLASS_HID in classes -> "Teclado, mouse ou controle"
            UsbConstants.USB_CLASS_MASS_STORAGE in classes -> "Armazenamento"
            UsbConstants.USB_CLASS_VIDEO in classes -> "Vídeo"
            UsbConstants.USB_CLASS_COMM in classes || UsbConstants.USB_CLASS_CDC_DATA in classes -> "Placa / serial"
            UsbConstants.USB_CLASS_PRINTER in classes -> "Impressora"
            UsbConstants.USB_CLASS_HUB in classes -> "Hub USB"
            else -> "Acessório USB"
        }
        val name = listOfNotNull(d.manufacturerName, d.productName).joinToString(" ").trim().ifEmpty { kind }
        return UsbEntry(name, "$kind  •  %04X:%04X".format(d.vendorId, d.productId))
    }

    companion object {
        fun permissions(): Array<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }
}
