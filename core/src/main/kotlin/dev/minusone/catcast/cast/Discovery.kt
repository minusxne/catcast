package dev.minusone.catcast.cast

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.Closeable
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceListener

/** Finds Cast devices on the local network over mDNS and keeps the list current. */
class Discovery(private val scope: CoroutineScope) : Closeable {
    private val _devices = MutableStateFlow<List<CastDevice>>(emptyList())
    val devices: StateFlow<List<CastDevice>> = _devices.asStateFlow()
    private val responders = ConcurrentHashMap<InetAddress, JmDNS>()
    private val refreshing = Mutex()

    /** Starts looking, or after the network changed, looks on the new one. */
    fun refresh() = scope.launch(Dispatchers.IO) {
        refreshing.withLock {
            val current = localAddresses()
            (responders.keys - current.toSet()).forEach { gone -> responders.remove(gone)?.let { runCatching { it.close() } } }
            (current - responders.keys).forEach(::listen)
        }
    }

    private fun listen(address: InetAddress) {
        runCatching {
            JmDNS.create(address).also { responders[address] = it }.addServiceListener(SERVICE, object : ServiceListener {
                override fun serviceAdded(event: ServiceEvent) = event.dns.requestServiceInfo(event.type, event.name)
                override fun serviceRemoved(event: ServiceEvent) {
                    val host = event.info?.inet4Addresses?.firstOrNull()?.hostAddress ?: return
                    _devices.update { list -> list.filterNot { it.host == host } }
                }
                override fun serviceResolved(event: ServiceEvent) {
                    val info = event.info
                    add(CastDevice(
                        name = info.getPropertyString("fn") ?: event.name,
                        host = info.inet4Addresses.firstOrNull()?.hostAddress ?: return,
                        port = info.port,
                        model = info.getPropertyString("md") ?: "Chromecast",
                    ))
                }
            })
        }
    }

    fun add(device: CastDevice) = _devices.update { list ->
        (list.filterNot { it.host == device.host && it.port == device.port } + device).sortedBy { it.name.lowercase() }
    }

    override fun close() = responders.values.forEach { runCatching { it.close() } }

    private companion object {
        const val SERVICE = "_googlecast._tcp.local."

        /** LAN addresses only: VPN interfaces such as Tailscale are point-to-point and carry no multicast. */
        fun localAddresses(): List<InetAddress> = NetworkInterface.getNetworkInterfaces().asSequence()
            .filter { runCatching { it.isUp && !it.isLoopback && !it.isPointToPoint && it.supportsMulticast() }.getOrDefault(false) }
            .flatMap { it.inetAddresses.asSequence() }
            .filter { it is Inet4Address && it.isSiteLocalAddress }
            .toList()
    }
}
