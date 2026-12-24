package com.fabiohuntter.huntterconnect.link

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.fabiohuntter.huntter.core.NodeServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

data class Found(val id: String, val name: String, val host: String, val port: Int)

/** Encontra e anuncia equipamentos HUNTTER na rede Wi-Fi (mDNS). Descobrir nao da nenhum controle. */
class Discovery(context: Context) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val _found = MutableStateFlow<Map<String, Found>>(emptyMap())
    /** Por device_id. */
    val found: StateFlow<Map<String, Found>> = _found

    private var listener: NsdManager.DiscoveryListener? = null
    private var registration: NsdManager.RegistrationListener? = null
    private val pending = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    @Synchronized
    fun start() {
        if (listener != null || nsd == null) return
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) { synchronized(this@Discovery) { if (listener === this) listener = null } }
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) { synchronized(this@Discovery) { pending += info; resolveNext() } }
            override fun onServiceLost(info: NsdServiceInfo) { _found.update { m -> m.filterValues { it.name != info.serviceName } } }
        }
        listener = l
        runCatching { nsd!!.discoverServices(NodeServer.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l) }.onFailure { listener = null }
    }

    @Synchronized
    fun stop() {
        listener?.let { l -> runCatching { nsd?.stopServiceDiscovery(l) } }
        listener = null
        pending.clear()
        _found.value = emptyMap()
    }

    /** O Android so resolve um servico de cada vez nas versoes antigas; por isso a fila. */
    @Suppress("DEPRECATION")
    private fun resolveNext() {
        if (resolving) return
        val next = pending.removeFirstOrNull() ?: return
        resolving = true
        fun done() = synchronized(this) { resolving = false; resolveNext() }
        runCatching {
            nsd!!.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, code: Int) { done() }
                override fun onServiceResolved(info: NsdServiceInfo) {
                    val id = info.attributes["id"]?.let { String(it) }
                    val host = info.host?.hostAddress
                    if (id != null && ID.matches(id) && host != null) _found.update { it + (id to Found(id, info.serviceName, host, info.port)) }
                    done()
                }
            })
        }.onFailure { done() }
    }

    fun advertise(name: String, id: String, port: Int) {
        unadvertise()
        val info = NsdServiceInfo().apply {
            serviceName = name
            serviceType = NodeServer.SERVICE_TYPE
            this.port = port
            setAttribute("id", id)
            setAttribute("v", "0")
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) {}
            override fun onRegistrationFailed(i: NsdServiceInfo, code: Int) {}
            override fun onServiceUnregistered(i: NsdServiceInfo) {}
            override fun onUnregistrationFailed(i: NsdServiceInfo, code: Int) {}
        }
        registration = l
        runCatching { nsd?.registerService(info, NsdManager.PROTOCOL_DNS_SD, l) }.onFailure { registration = null }
    }

    fun unadvertise() { registration?.let { l -> runCatching { nsd?.unregisterService(l) } }; registration = null }

    private companion object { val ID = Regex("[0-9a-f]{32}") }
}
