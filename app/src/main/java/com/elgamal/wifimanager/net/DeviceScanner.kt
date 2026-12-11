package com.elgamal.wifimanager.net

import android.content.Context
import android.net.wifi.WifiManager
import com.elgamal.wifimanager.core.DeviceClassifier
import com.elgamal.wifimanager.core.DeviceType
import com.elgamal.wifimanager.core.DnsMessage
import com.elgamal.wifimanager.core.Ipv4
import com.elgamal.wifimanager.core.Mac
import com.elgamal.wifimanager.core.NetBios
import com.elgamal.wifimanager.core.Ssdp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class Device(
    val ip: String,
    val mac: String? = null,
    val vendor: String? = null,
    val hostname: String? = null,
    val mdnsName: String? = null,
    val netbiosName: String? = null,
    val upnpName: String? = null,
    val model: String? = null,
    val routerName: String? = null,
    val services: Set<String> = emptySet(),
    val openPorts: Set<Int> = emptySet(),
    val latencyMs: Double? = null,
    val isGateway: Boolean = false,
    val isSelf: Boolean = false,
    val customName: String? = null,
    val isNew: Boolean = false,
    val blocked: Boolean = false,
    val connection: String? = null,
    val signal: Int? = null
) {
    val key: String get() = Mac.normalize(mac) ?: "ip:$ip"

    /** Best name we have, user's own label first. */
    val bestName: String?
        get() = customName ?: upnpName ?: mdnsName ?: routerName ?: netbiosName ?: hostname?.takeUnless { it == ip }

    val type: DeviceType get() = DeviceClassifier.guess(bestName ?: model, vendor, services, openPorts, isGateway)
}

data class ScanProgress(val done: Int, val total: Int, val found: List<Device>, val finished: Boolean, val stage: String)

/**
 * Finds devices on the local network without router access:
 * TCP/ICMP sweep, NetBIOS names, mDNS/Bonjour names and services, SSDP/UPnP descriptions,
 * reverse DNS through the router, and the ARP cache where Android still allows reading it.
 */
class DeviceScanner(private val context: Context, private val oui: OuiRepository) {

    private val probePorts = intArrayOf(80, 443, 22, 445, 139, 53, 62078, 8008, 8009, 7000, 5000, 554, 9100, 8080, 49152)

    private val mdnsServices = listOf(
        "_googlecast._tcp.local", "_airplay._tcp.local", "_raop._tcp.local", "_companion-link._tcp.local",
        "_ipp._tcp.local", "_printer._tcp.local", "_pdl-datastream._tcp.local", "_http._tcp.local",
        "_smb._tcp.local", "_spotify-connect._tcp.local", "_hap._tcp.local", "_androidtvremote2._tcp.local",
        "_device-info._tcp.local", "_workstation._tcp.local", "_amzn-wplay._tcp.local", "_sleep-proxy._udp.local",
        "_homekit._tcp.local", "_adb-tls-connect._tcp.local"
    )

    suspend fun scan(link: LinkSnapshot, onProgress: (ScanProgress) -> Unit, quick: Boolean = false): List<Device> = coroutineScope {
        val ip = link.ipAddress ?: return@coroutineScope emptyList()
        val hosts = Ipv4.hostsInSubnet(ip, link.prefix ?: 24)
        val alive = ConcurrentHashMap<String, Device>()
        alive[ip] = Device(ip = ip, isSelf = true, hostname = android.os.Build.MODEL)
        link.gateway?.let { alive[it] = Device(ip = it, isGateway = true) }

        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val lock = wifi.createMulticastLock("wifi-manager-scan").apply { setReferenceCounted(false) }
        try {
            lock.acquire()
            // Passive discovery runs while the sweep is going.
            val netbiosJob = async(Dispatchers.IO) { netbiosSweep(hosts) }
            val mdnsJob = if (!quick) async(Dispatchers.IO) { mdnsBrowse() } else null
            val ssdpJob = if (!quick) async(Dispatchers.IO) { ssdpDiscover() } else null

            val counter = AtomicInteger(0)
            val sem = Semaphore(if (quick) 96 else 64)
            hosts.map { h ->
                async(Dispatchers.IO) {
                    sem.withPermit {
                        val r = probe(h, quick)
                        if (r != null) alive.merge(h, r) { a, b -> a.copy(openPorts = a.openPorts + b.openPorts, latencyMs = a.latencyMs ?: b.latencyMs) }
                        val d = counter.incrementAndGet()
                        if (d % 8 == 0 || d == hosts.size) {
                            onProgress(ScanProgress(d, hosts.size, alive.values.sortedBy { Ipv4.sortKey(it.ip) }, false, "sweep"))
                        }
                    }
                }
            }.awaitAll()

            val nb = netbiosJob.await()
            for ((h, st) in nb) {
                val cur = alive[h] ?: Device(ip = h)
                alive[h] = cur.copy(netbiosName = st.name ?: cur.netbiosName, mac = cur.mac ?: st.mac)
            }
            mdnsJob?.await()?.let { m ->
                for ((h, info) in m) {
                    val cur = alive[h] ?: Device(ip = h)
                    alive[h] = cur.copy(mdnsName = info.name ?: cur.mdnsName, services = cur.services + info.services, model = cur.model ?: info.model)
                }
            }
            ssdpJob?.await()?.let { s ->
                for ((h, desc) in s) {
                    val cur = alive[h] ?: Device(ip = h)
                    alive[h] = cur.copy(upnpName = desc.friendlyName ?: cur.upnpName, model = cur.model ?: listOfNotNull(desc.manufacturer, desc.modelName).joinToString(" ").ifBlank { null })
                }
            }
            onProgress(ScanProgress(hosts.size, hosts.size, alive.values.sortedBy { Ipv4.sortKey(it.ip) }, false, "names"))

            // Names: ask the router's DNS (it usually knows DHCP host names) and mDNS reverse lookups.
            val ips = alive.keys.toList()
            if (!quick) {
                val dnsServers = (listOfNotNull(link.gateway) + link.dns).distinct()
                val rdns = withContext(Dispatchers.IO) { reverseDns(ips, dnsServers) }
                val mrev = withContext(Dispatchers.IO) { mdnsReverse(ips) }
                for (h in ips) {
                    val cur = alive[h] ?: continue
                    alive[h] = cur.copy(hostname = rdns[h] ?: cur.hostname, mdnsName = cur.mdnsName ?: mrev[h])
                }
            }
            // MACs from the ARP cache (blocked on Android 10+, harmless to try)
            val arp = readArp()
            for ((h, mac) in arp) {
                val cur = alive[h] ?: continue
                if (cur.mac == null) alive[h] = cur.copy(mac = mac)
            }
        } finally {
            try { lock.release() } catch (_: Exception) {}
        }
        val result = alive.values.map { d -> d.copy(vendor = d.vendor ?: oui.vendorFor(d.mac)) }
            .sortedWith(compareByDescending<Device> { it.isGateway }.thenByDescending { it.isSelf }.thenBy { Ipv4.sortKey(it.ip) })
        onProgress(ScanProgress(hosts.size, hosts.size, result, true, "done"))
        result
    }

    private fun probe(host: String, quick: Boolean): Device? {
        var latency: Double? = null
        val open = HashSet<Int>()
        var alive = false
        try {
            val t0 = System.nanoTime()
            if (InetAddress.getByName(host).isReachable(if (quick) 250 else 400)) {
                alive = true
                latency = (System.nanoTime() - t0) / 1e6
            }
        } catch (_: Exception) {}
        val ports = if (quick) intArrayOf(80, 443, 62078, 445) else probePorts
        for (p in ports) {
            val ms = Pinger.tcpConnectMs(host, p, if (quick) 150 else 220)
            if (ms != null) {
                alive = true
                if (latency == null) latency = ms
                // A refused connection proves the host is up but the port is closed; only count fast real opens.
                if (isOpen(host, p)) open.add(p)
            }
            if (alive && quick) break
        }
        return if (alive) Device(ip = host, latencyMs = latency, openPorts = open) else null
    }

    private fun isOpen(host: String, port: Int): Boolean = try {
        java.net.Socket().use { it.connect(InetSocketAddress(host, port), 200) }
        true
    } catch (e: Exception) {
        false
    }

    private fun netbiosSweep(hosts: List<String>): Map<String, NetBios.Status> {
        val out = HashMap<String, NetBios.Status>()
        try {
            DatagramSocket().use { sock ->
                sock.soTimeout = 300
                hosts.forEachIndexed { i, h ->
                    val q = NetBios.buildStatusQuery(0x4000 + (i and 0x3FFF))
                    try { sock.send(DatagramPacket(q, q.size, InetAddress.getByName(h), 137)) } catch (_: Exception) {}
                }
                val end = System.currentTimeMillis() + 2500
                val buf = ByteArray(1024)
                while (System.currentTimeMillis() < end) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(pkt)
                        val st = NetBios.parseStatus(pkt.data, pkt.length)
                        val src = pkt.address?.hostAddress
                        if (st != null && src != null) out[src] = st
                    } catch (_: SocketTimeoutException) {
                    } catch (_: Exception) { break }
                }
            }
        } catch (_: Exception) {}
        return out
    }

    data class MdnsInfo(val name: String?, val services: Set<String>, val model: String?)

    private fun mdnsBrowse(): Map<String, MdnsInfo> {
        val names = HashMap<String, String>()
        val services = HashMap<String, MutableSet<String>>()
        val models = HashMap<String, String>()
        try {
            MulticastSocket(null).use { sock ->
                sock.reuseAddress = true
                sock.bind(InetSocketAddress(0))
                sock.soTimeout = 300
                val group = InetAddress.getByName("224.0.0.251")
                for (chunk in mdnsServices.chunked(6)) {
                    val q = DnsMessage.buildMultiQuery(0, chunk, DnsMessage.TYPE_PTR, unicastResponse = true)
                    try { sock.send(DatagramPacket(q, q.size, group, 5353)) } catch (_: Exception) {}
                }
                val end = System.currentTimeMillis() + 3000
                val buf = ByteArray(9000)
                while (System.currentTimeMillis() < end) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(pkt)
                        val src = pkt.address?.hostAddress ?: continue
                        for (r in DnsMessage.parse(pkt.data, pkt.length)) {
                            when (r.type) {
                                DnsMessage.TYPE_PTR -> {
                                    val svc = mdnsServices.firstOrNull { r.name.equals(it, true) }
                                    if (svc != null) {
                                        services.getOrPut(src) { HashSet() }.add(svc.removeSuffix(".local"))
                                        val inst = r.data.removeSuffix(".$svc").removeSuffix(".local")
                                        if (inst.isNotBlank() && !inst.startsWith("_") && names[src] == null &&
                                            svc != "_googlecast._tcp.local" && svc != "_sleep-proxy._udp.local") {
                                            names[src] = inst.replace("\\032", " ")
                                        }
                                    }
                                }
                                DnsMessage.TYPE_TXT -> {
                                    val m = DnsMessage.txtToMap(r.data)
                                    m["fn"]?.let { names[src] = it }       // Chromecast / Android TV friendly name
                                    (m["md"] ?: m["model"] ?: m["am"])?.let { models[src] = it }
                                }
                                DnsMessage.TYPE_SRV -> {
                                    if (names[src] == null) names[src] = r.data.removeSuffix(".local")
                                }
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                    } catch (_: Exception) { break }
                }
            }
        } catch (_: Exception) {}
        val keys = names.keys + services.keys + models.keys
        return keys.associateWith { MdnsInfo(names[it], services[it] ?: emptySet(), models[it]) }
    }

    /** Unicast-response mDNS PTR query "x.x.x.x.in-addr.arpa" -> "iPhone-Mahmoud.local" */
    private fun mdnsReverse(ips: List<String>): Map<String, String> {
        val out = HashMap<String, String>()
        try {
            MulticastSocket(null).use { sock ->
                sock.reuseAddress = true
                sock.bind(InetSocketAddress(0))
                sock.soTimeout = 300
                val group = InetAddress.getByName("224.0.0.251")
                for (chunk in ips.chunked(10)) {
                    val q = DnsMessage.buildMultiQuery(0, chunk.map { Ipv4.reverseName(it) }, DnsMessage.TYPE_PTR, unicastResponse = true)
                    try { sock.send(DatagramPacket(q, q.size, group, 5353)) } catch (_: Exception) {}
                }
                val end = System.currentTimeMillis() + 2000
                val buf = ByteArray(9000)
                while (System.currentTimeMillis() < end) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(pkt)
                        for (r in DnsMessage.parse(pkt.data, pkt.length)) {
                            if (r.type == DnsMessage.TYPE_PTR && r.name.endsWith(".in-addr.arpa")) {
                                val ip = r.name.removeSuffix(".in-addr.arpa").split(".").reversed().joinToString(".")
                                out[ip] = r.data.removeSuffix(".local")
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                    } catch (_: Exception) { break }
                }
            }
        } catch (_: Exception) {}
        return out
    }

    /** Reverse DNS through the router's own DNS (it knows DHCP host names on most home routers). */
    private fun reverseDns(ips: List<String>, servers: List<String>): Map<String, String> {
        val out = HashMap<String, String>()
        if (servers.isEmpty()) return out
        try {
            DatagramSocket().use { sock ->
                sock.soTimeout = 300
                val idToIp = HashMap<Int, String>()
                ips.forEachIndexed { i, ip ->
                    val id = 0x100 + i
                    idToIp[id] = ip
                    val q = DnsMessage.buildQuery(id, Ipv4.reverseName(ip), DnsMessage.TYPE_PTR)
                    for (s in servers.take(2)) {
                        try { sock.send(DatagramPacket(q, q.size, InetAddress.getByName(s), 53)) } catch (_: Exception) {}
                    }
                }
                val end = System.currentTimeMillis() + 2500
                val buf = ByteArray(1500)
                while (System.currentTimeMillis() < end && out.size < ips.size) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(pkt)
                        val id = ((pkt.data[0].toInt() and 255) shl 8) or (pkt.data[1].toInt() and 255)
                        val ip = idToIp[id] ?: continue
                        val name = DnsMessage.parse(pkt.data, pkt.length).firstOrNull { it.type == DnsMessage.TYPE_PTR }?.data
                        if (!name.isNullOrBlank()) out[ip] = cleanHost(name)
                    } catch (_: SocketTimeoutException) {
                    } catch (_: Exception) { break }
                }
            }
        } catch (_: Exception) {}
        return out
    }

    private fun cleanHost(n: String): String = n.removeSuffix(".").removeSuffix(".lan").removeSuffix(".home").removeSuffix(".local")

    data class SsdpInfo(val friendlyName: String?, val manufacturer: String?, val modelName: String?, val location: String?, val st: String?)

    fun ssdpDiscover(waitMs: Long = 3000): Map<String, SsdpInfo> {
        val locations = HashMap<String, Pair<String, String?>>()
        try {
            DatagramSocket().use { sock ->
                sock.soTimeout = 300
                val msg = Ssdp.mSearch()
                val addr = InetAddress.getByName(Ssdp.ADDRESS)
                repeat(2) { sock.send(DatagramPacket(msg, msg.size, addr, Ssdp.PORT)) }
                val end = System.currentTimeMillis() + waitMs
                val buf = ByteArray(4096)
                while (System.currentTimeMillis() < end) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(pkt)
                        val src = pkt.address?.hostAddress ?: continue
                        val h = Ssdp.parseHeaders(String(pkt.data, 0, pkt.length, Charsets.UTF_8))
                        val loc = h["location"] ?: continue
                        val prev = locations[src]
                        // Prefer the root device description
                        if (prev == null || (h["st"]?.contains("rootdevice") == true)) locations[src] = loc to h["st"]
                    } catch (_: SocketTimeoutException) {
                    } catch (_: Exception) { break }
                }
            }
        } catch (_: Exception) {}
        val out = HashMap<String, SsdpInfo>()
        for ((ip, pair) in locations) {
            val xml = httpGet(pair.first, 2000) ?: continue
            val d = Ssdp.parseDescription(xml)
            out[ip] = SsdpInfo(d.friendlyName, d.manufacturer, d.modelName, pair.first, pair.second)
        }
        return out
    }

    private fun readArp(): Map<String, String> {
        val out = HashMap<String, String>()
        try {
            File("/proc/net/arp").readLines().drop(1).forEach { line ->
                val p = line.split(Regex("\\s+"))
                if (p.size >= 4) Mac.normalize(p[3])?.let { out[p[0]] = it }
            }
        } catch (_: Exception) {}
        if (out.isEmpty()) {
            try {
                val proc = ProcessBuilder("ip", "neigh", "show").redirectErrorStream(true).start()
                proc.inputStream.bufferedReader().readLines().forEach { line ->
                    val p = line.split(Regex("\\s+"))
                    val i = p.indexOf("lladdr")
                    if (i > 0 && i + 1 < p.size) Mac.normalize(p[i + 1])?.let { out[p[0]] = it }
                }
            } catch (_: Exception) {}
        }
        return out
    }

    companion object {
        fun httpGet(url: String, timeoutMs: Int): String? = try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.instanceFollowRedirects = true
            c.inputStream.bufferedReader().use { it.readText() }.also { c.disconnect() }
        } catch (e: Exception) {
            null
        }

        fun wakeOnLan(mac: String, broadcast: String = "255.255.255.255"): Boolean = try {
            val pkt = Mac.magicPacket(mac) ?: throw IllegalArgumentException()
            DatagramSocket().use {
                it.broadcast = true
                it.send(DatagramPacket(pkt, pkt.size, InetAddress.getByName(broadcast), 9))
            }
            true
        } catch (e: Exception) {
            false
        }
    }
}
