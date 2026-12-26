package dev.minusone.catcast.cast

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.Closeable
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentLinkedQueue
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceListener

/** Finds Cast devices on the local network over mDNS and keeps the list current. */
class Discovery(private val scope: CoroutineScope) : Closeable {
    private val _devices = MutableStateFlow<List<CastDevice>>(emptyList())
    val devices: StateFlow<List<CastDevice>> = _devices.asStateFlow()
    private val responders = ConcurrentLinkedQueue<JmDNS>()

    fun start() = localAddresses().forEach { address ->
        scope.launch(Dispatchers.IO) {
            runCatching {
                JmDNS.create(address).also(responders::add).addServiceListener(SERVICE, object : ServiceListener {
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
    }

    fun add(device: CastDevice) = _devices.update { list ->
        (list.filterNot { it.host == device.host && it.port == device.port } + device).sortedBy { it.name.lowercase() }
    }

    override fun close() = responders.forEach { runCatching { it.close() } }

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
