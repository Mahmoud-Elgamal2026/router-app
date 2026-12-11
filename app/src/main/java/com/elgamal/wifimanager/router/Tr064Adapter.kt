package com.elgamal.wifimanager.router

import com.elgamal.wifimanager.core.Mac
import com.elgamal.wifimanager.core.Xml

/** TR-064 (FRITZ!Box and other routers that expose it on port 49000). Uses Digest login with the user's password. */
class Tr064Adapter(host: String) : RouterAdapter {
    override val kind = RouterKind.TR064
    override val log = AttemptLog()
    private val http = RouterHttp("http://${host.removePrefix("http://").removePrefix("https://").substringBefore('/').substringBefore(':')}:49000", log)
    private val services = HashMap<String, String>() // serviceType -> controlURL
    override var loggedIn = false
        private set

    override val capabilities: Set<Capability>
        get() = buildSet {
            add(Capability.FIRMWARE_INFO)
            if (services.keys.any { it.contains("Hosts") }) add(Capability.DEVICES)
            if (services.keys.any { it.contains("WLANConfiguration") }) { add(Capability.WIFI_READ); add(Capability.WIFI_WRITE); add(Capability.CHANNEL_WRITE) }
            if (services.keys.any { it.contains("HostFilter") }) { add(Capability.BLOCK); add(Capability.PAUSE) }
            if (services.keys.any { it.contains("WANIPConnection") || it.contains("WANPPPConnection") }) add(Capability.WAN_INFO)
            if (services.keys.any { it.contains("DeviceConfig") }) { add(Capability.REBOOT); add(Capability.FACTORY_RESET) }
            if (services.keys.count { it.contains("WLANConfiguration") } >= 3) add(Capability.GUEST)
        }

    override suspend fun login(username: String, password: String) {
        log.clear()
        val desc = http.get("/tr64desc.xml")
        log.add("tr64desc.xml", desc.ok, "HTTP ${desc.code}")
        if (!desc.ok) throw RouterException(FailReason.UNKNOWN_FIRMWARE, "no TR-064")
        Regex("<service>(.*?)</service>", RegexOption.DOT_MATCHES_ALL).findAll(desc.body).forEach { m ->
            val t = Xml.firstTag(m.value, "serviceType") ?: return@forEach
            val c = Xml.firstTag(m.value, "controlURL") ?: return@forEach
            if (!services.containsKey(t)) services[t] = c
        }
        http.digestUser = username.ifBlank { "admin" }
        http.digestPass = password
        val r = soap("DeviceInfo:1", "GetInfo")
        loggedIn = true
        log.add("login", true, Xml.firstTag(r, "NewModelName"))
    }

    private fun svc(part: String): Pair<String, String> {
        val e = services.entries.firstOrNull { it.key.contains(part) } ?: throw RouterException(FailReason.NOT_SUPPORTED, part)
        return e.key to e.value
    }

    private suspend fun soap(part: String, action: String, args: Map<String, String> = emptyMap()): String {
        val (type, url) = svc(part)
        val argXml = args.entries.joinToString("") { "<${it.key}>${Xml.escape(it.value)}</${it.key}>" }
        val body = """<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:$action xmlns:u="$type">$argXml</u:$action></s:Body></s:Envelope>"""
        val r = http.postRaw(url, body, "text/xml; charset=\"utf-8\"", mapOf("SOAPACTION" to "\"$type#$action\""))
        log.add("$part $action", r.ok, "HTTP ${r.code}")
        if (r.code == 401) throw RouterException(FailReason.WRONG_PASSWORD)
        if (!r.ok) throw RouterException(FailReason.HTTP_ERROR, Xml.firstTag(r.body, "errorDescription") ?: "HTTP ${r.code}")
        return r.body
    }

    private fun t(x: String, tag: String) = Xml.firstTag(x, tag)?.let { Xml.unescape(it) }

    override suspend fun info(): RouterInfo {
        val r = soap("DeviceInfo:1", "GetInfo")
        return RouterInfo(t(r, "NewModelName"), t(r, "NewSoftwareVersion"), t(r, "NewHardwareVersion"))
    }

    override suspend fun devices(): List<RouterDevice> {
        val n = t(soap("Hosts:1", "GetHostNumberOfEntries"), "NewHostNumberOfEntries")?.toIntOrNull() ?: 0
        val out = ArrayList<RouterDevice>()
        for (i in 0 until n.coerceAtMost(200)) {
            val r = soap("Hosts:1", "GetGenericHostEntry", mapOf("NewIndex" to i.toString()))
            val mac = Mac.normalize(t(r, "NewMACAddress") ?: continue) ?: continue
            out.add(RouterDevice(mac, t(r, "NewIPAddress"), t(r, "NewHostName"),
                if (t(r, "NewInterfaceType")?.contains("802.11") == true) Conn.WIFI else Conn.LAN,
                t(r, "NewActive") == "1"))
        }
        return out
    }

    override suspend fun wifi(): List<WifiConfig> {
        val list = ArrayList<WifiConfig>()
        services.keys.filter { it.contains("WLANConfiguration") }.sorted().forEachIndexed { i, type ->
            val idx = type.substringAfterLast(":")
            val part = "WLANConfiguration:$idx"
            val info = soap(part, "GetInfo")
            val keys = try { soap(part, "GetSecurityKeys") } catch (e: RouterException) { "" }
            list.add(WifiConfig(
                id = idx,
                band = if ((t(info, "NewChannel")?.toIntOrNull() ?: 0) > 14) "5 GHz" else "2.4 GHz",
                ssid = t(info, "NewSSID") ?: "",
                password = t(keys, "NewKeyPassphrase"),
                hidden = null,
                channel = t(info, "NewChannel")?.toIntOrNull(),
                security = t(info, "NewBeaconType"),
                enabled = t(info, "NewEnable") == "1",
                isGuest = i == 2
            ))
        }
        return list
    }

    override suspend fun setWifi(id: String, ssid: String?, password: String?, hidden: Boolean?, channel: Int?, enabled: Boolean?) {
        val part = "WLANConfiguration:$id"
        ssid?.let { soap(part, "SetSSID", mapOf("NewSSID" to it)) }
        password?.let {
            require(it.length >= 8)
            soap(part, "SetSecurityKeys", mapOf("NewWEPKey0" to "", "NewWEPKey1" to "", "NewWEPKey2" to "", "NewWEPKey3" to "", "NewPreSharedKey" to "", "NewKeyPassphrase" to it))
        }
        channel?.let { soap(part, "SetChannel", mapOf("NewChannel" to it.toString())) }
        enabled?.let { soap(part, "SetEnable", mapOf("NewEnable" to if (it) "1" else "0")) }
        hidden?.let { soap(part, "SetBeaconAdvertisement", mapOf("NewBeaconAdvertisementEnabled" to if (it) "0" else "1")) }
    }

    override suspend fun setBlocked(mac: String, name: String?, blocked: Boolean) {
        val ip = devices().firstOrNull { it.mac.equals(mac, true) }?.ip ?: throw RouterException(FailReason.NOT_SUPPORTED, "no IP")
        soap("X_AVM-DE_HostFilter:1", "DisallowWANAccessByIP", mapOf("NewIPv4Address" to ip, "NewDisallow" to if (blocked) "1" else "0"))
    }

    override suspend fun wan(): WanInfo {
        val part = if (services.keys.any { it.contains("WANPPPConnection") }) "WANPPPConnection:1" else "WANIPConnection:1"
        val ip = t(soap(part, "GetExternalIPAddress"), "NewExternalIPAddress")
        val st = try { soap(part, "GetStatusInfo") } catch (e: RouterException) { "" }
        return WanInfo(ip, t(st, "NewConnectionStatus"), part.substringBefore(":"), t(st, "NewUptime")?.toLongOrNull(), null)
    }

    override suspend fun reboot() { soap("DeviceConfig:1", "Reboot") }
    override suspend fun factoryReset() { soap("DeviceConfig:1", "FactoryReset") }

    override suspend fun dumpPages(): Map<String, String> = mapOf("tr64desc.xml" to http.get("/tr64desc.xml").body)
}
