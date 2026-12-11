package com.elgamal.wifimanager.router

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Looks at the router's front page (no login) to guess which adapter fits. */
object RouterDetector {
    data class Guess(val kind: RouterKind, val label: String, val address: String)

    private val client = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).build()

    private fun fetch(url: String): Pair<Int, String>? = try {
        client.newCall(Request.Builder().url(url).build()).execute().use { r -> r.code to (r.body?.string()?.take(200_000) ?: "") }
    } catch (e: Exception) { null }

    suspend fun detect(host: String): Guess? = withContext(Dispatchers.IO) {
        val h = host.removePrefix("http://").removePrefix("https://").trimEnd('/')
        coroutineScope {
            val front = async { fetch("http://$h/") }
            val tr64 = async { fetch("http://${h.substringBefore(':')}:49000/tr64desc.xml") }
            val ubus = async { fetch("http://$h/ubus") }
            val f = front.await()
            val body = f?.second ?: ""
            when {
                body.contains("H188A", true) -> Guess(RouterKind.ZTE_H188A, "ZTE ZXHN H188A", h)
                body.contains("ZXHN", true) || body.contains("ZTE", true) || body.contains("Frm_Logintoken") || body.contains("_type=loginData") ->
                    Guess(RouterKind.ZTE_GENERIC, Regex("ZXHN\\s*[A-Z0-9]+").find(body)?.value?.let { "ZTE $it" } ?: "ZTE", h)
                tr64.await()?.first == 200 -> Guess(RouterKind.TR064, "TR-064", h)
                body.contains("luci", true) || ubus.await()?.first in setOf(200, 400, 405) -> Guess(RouterKind.OPENWRT, "OpenWrt", h)
                f != null -> Guess(RouterKind.GENERIC, Regex("<title>([^<]{1,60})</title>", RegexOption.IGNORE_CASE).find(body)?.groupValues?.get(1)?.trim() ?: "Router", h)
                else -> null
            }
        }
    }

    /** Address candidates: the gateway first, then the usual defaults (WE routers use 192.168.1.1). */
    fun candidates(gateway: String?): List<String> =
        listOfNotNull(gateway, "192.168.1.1", "192.168.0.1", "192.168.100.1", "10.0.0.1", "192.168.8.1").distinct()

    fun create(kind: RouterKind, address: String, experimentalWrites: Boolean): RouterAdapter = when (kind) {
        RouterKind.ZTE_H188A, RouterKind.ZTE_GENERIC -> ZteH188aAdapter(address, experimentalWrites)
        RouterKind.TR064 -> Tr064Adapter(address)
        RouterKind.OPENWRT -> OpenWrtAdapter(address)
        RouterKind.GENERIC -> GenericAdapter(address)
    }
}

/** Any other router: no native login, but the in-app router page and page assistant still work. */
class GenericAdapter(address: String) : RouterAdapter {
    override val kind = RouterKind.GENERIC
    override val log = AttemptLog()
    private val http = RouterHttp(address, log)
    override val capabilities = setOf(Capability.PAGE_ASSISTANT)
    override val loggedIn = false
    override suspend fun login(username: String, password: String) {
        throw RouterException(FailReason.UNKNOWN_FIRMWARE, "use the router page inside the app")
    }
    override suspend fun dumpPages(): Map<String, String> = mapOf("/" to http.get("/").body)
}
