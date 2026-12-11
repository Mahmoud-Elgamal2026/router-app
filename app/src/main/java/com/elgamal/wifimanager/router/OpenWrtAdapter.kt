package com.elgamal.wifimanager.router

import com.elgamal.wifimanager.core.Mac
import org.json.JSONArray
import org.json.JSONObject

/** OpenWrt routers through ubus JSON-RPC (/ubus), with the root password the user types. */
class OpenWrtAdapter(address: String) : RouterAdapter {
    override val kind = RouterKind.OPENWRT
    override val log = AttemptLog()
    private val http = RouterHttp(address, log)
    private var sid = "00000000000000000000000000000000"
    private var id = 1
    override var loggedIn = false
        private set

    override val capabilities = setOf(
        Capability.DEVICES, Capability.WIFI_READ, Capability.WIFI_WRITE, Capability.CHANNEL_WRITE,
        Capability.WAN_INFO, Capability.REBOOT, Capability.FIRMWARE_INFO, Capability.BLOCK, Capability.PAUSE, Capability.GUEST
    )

    private suspend fun call(obj: String, method: String, params: JSONObject = JSONObject()): JSONObject {
        val req = JSONObject().put("jsonrpc", "2.0").put("id", id++).put("method", "call")
            .put("params", JSONArray().put(sid).put(obj).put(method).put(params))
        val r = http.postRaw("/ubus", req.toString(), "application/json")
        log.add("ubus $obj.$method", r.ok, "HTTP ${r.code}")
        if (!r.ok) throw RouterException(FailReason.HTTP_ERROR, "HTTP ${r.code}")
        val o = JSONObject(r.body)
        o.optJSONObject("error")?.let { throw RouterException(if (it.optInt("code") == -32002) FailReason.SESSION_EXPIRED else FailReason.HTTP_ERROR, it.optString("message")) }
        val res = o.optJSONArray("result") ?: throw RouterException(FailReason.HTTP_ERROR, "no result")
        val code = res.optInt(0)
        if (code == 6) throw RouterException(FailReason.WRONG_PASSWORD)
        if (code != 0) throw RouterException(FailReason.NOT_SUPPORTED, "ubus code $code")
        return res.optJSONObject(1) ?: JSONObject()
    }

    override suspend fun login(username: String, password: String) {
        log.clear()
        sid = "00000000000000000000000000000000"
        val r = call("session", "login", JSONObject().put("username", username.ifBlank { "root" }).put("password", password))
        sid = r.optString("ubus_rpc_session").ifBlank { throw RouterException(FailReason.WRONG_PASSWORD) }
        loggedIn = true
    }

    override suspend fun info(): RouterInfo {
        val b = call("system", "board")
        return RouterInfo(b.optString("model"), b.optJSONObject("release")?.optString("description"), b.optString("board_name"))
    }

    override suspend fun devices(): List<RouterDevice> {
        val hints = try { call("luci-rpc", "getHostHints") } catch (e: RouterException) { JSONObject() }
        val leases = try { call("luci-rpc", "getDHCPLeases").optJSONArray("dhcp_leases") } catch (e: RouterException) { null }
        val out = LinkedHashMap<String, RouterDevice>()
        hints.keys().forEach { k ->
            val mac = Mac.normalize(k) ?: return@forEach
            val h = hints.optJSONObject(k) ?: return@forEach
            out[mac] = RouterDevice(mac, h.optJSONArray("ipaddrs")?.optString(0), h.optString("name").ifBlank { null })
        }
        if (leases != null) for (i in 0 until leases.length()) {
            val l = leases.optJSONObject(i) ?: continue
            val mac = Mac.normalize(l.optString("macaddr")) ?: continue
            out[mac] = RouterDevice(mac, l.optString("ipaddr"), l.optString("hostname").ifBlank { out[mac]?.name })
        }
        return out.values.toList()
    }

    override suspend fun wifi(): List<WifiConfig> {
        val ifaces = call("uci", "get", JSONObject().put("config", "wireless")).optJSONObject("values") ?: JSONObject()
        val list = ArrayList<WifiConfig>()
        ifaces.keys().forEach { k ->
            val s = ifaces.optJSONObject(k) ?: return@forEach
            if (s.optString(".type") != "wifi-iface") return@forEach
            val dev = ifaces.optJSONObject(s.optString("device"))
            list.add(WifiConfig(
                id = k, band = if (dev?.optString("band") == "5g" || dev?.optString("hwmode") == "11a") "5 GHz" else "2.4 GHz",
                ssid = s.optString("ssid"), password = s.optString("key").ifBlank { null }, hidden = s.optString("hidden") == "1",
                channel = dev?.optString("channel")?.toIntOrNull(), security = s.optString("encryption"),
                enabled = s.optString("disabled") != "1", isGuest = s.optString("network").contains("guest")
            ))
        }
        return list
    }

    override suspend fun setWifi(id: String, ssid: String?, password: String?, hidden: Boolean?, channel: Int?, enabled: Boolean?) {
        val v = JSONObject()
        ssid?.let { v.put("ssid", it) }
        password?.let { require(it.length >= 8); v.put("key", it) }
        hidden?.let { v.put("hidden", if (it) "1" else "0") }
        enabled?.let { v.put("disabled", if (it) "0" else "1") }
        if (v.length() > 0) call("uci", "set", JSONObject().put("config", "wireless").put("section", id).put("values", v))
        if (channel != null) {
            val dev = call("uci", "get", JSONObject().put("config", "wireless").put("section", id)).optJSONObject("values")?.optString("device")
            if (dev != null) call("uci", "set", JSONObject().put("config", "wireless").put("section", dev).put("values", JSONObject().put("channel", channel.toString())))
        }
        call("uci", "commit", JSONObject().put("config", "wireless"))
        try { call("network", "reload") } catch (_: RouterException) {}
    }

    override suspend fun setBlocked(mac: String, name: String?, blocked: Boolean) {
        val section = "router_app_block_" + mac.replace(":", "").lowercase()
        if (blocked) {
            call("uci", "add", JSONObject().put("config", "firewall").put("type", "rule").put("name", section)
                .put("values", JSONObject().put("name", "Router app: ${name ?: mac}").put("src", "lan").put("dest", "wan").put("src_mac", mac).put("target", "REJECT")))
        } else {
            try { call("uci", "delete", JSONObject().put("config", "firewall").put("section", section)) } catch (_: RouterException) {}
        }
        call("uci", "commit", JSONObject().put("config", "firewall"))
        try { call("luci", "setInitAction", JSONObject().put("name", "firewall").put("action", "reload")) } catch (_: RouterException) {}
    }

    override suspend fun wan(): WanInfo {
        val s = call("network.interface.wan", "status")
        val ip = s.optJSONArray("ipv4-address")?.optJSONObject(0)?.optString("address")
        return WanInfo(ip, if (s.optBoolean("up")) "Connected" else "Down", s.optString("proto"), s.optLong("uptime"), s.optJSONArray("dns-server")?.join(", ")?.replace("\"", ""))
    }

    override suspend fun reboot() { call("system", "reboot") }
}
