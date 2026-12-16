package com.elgamal.wifimanager.router

import android.webkit.CookieManager
import com.elgamal.wifimanager.core.DigestAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** Small HTTP helper for the router's admin page: keeps cookies, can borrow the WebView session, does Digest auth. */
class RouterHttp(baseUrl: String, private val log: AttemptLog) {
    val base: String = normalize(baseUrl)
    private val cookies = HashMap<String, Cookie>()
    var digestUser: String? = null
    var digestPass: String? = null

    private val jar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            synchronized(this@RouterHttp.cookies) { cookies.forEach { this@RouterHttp.cookies[it.name] = it } }
        }
        override fun loadForRequest(url: HttpUrl): List<Cookie> = synchronized(cookies) { cookies.values.toList() }
    }

    val client: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(jar)
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        // a whole request never takes longer than this, so a stopped command never waits on a hung answer
        .callTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .apply {
            // A router that only answers on https with its own certificate: accept that one certificate, and only once
            // the user chose to trust it (CertPins). Every other certificate and address gets the normal checks.
            val h = runCatching { base.toHttpUrl().host }.getOrNull()
            // The router is on the home Wi-Fi: send its requests over Wi-Fi even when Android prefers mobile data.
            if (h != null && CertPins.isLanHost(h)) socketFactory(com.elgamal.wifimanager.net.LanNet.socketFactory)
            if (h != null && CertPins.isLanHost(h)) runCatching {
                val tm = CertPins.trustManagerFor(h)
                sslSocketFactory(CertPins.sslContextFor(tm).socketFactory, tm)
                hostnameVerifier(CertPins.hostnameVerifierFor(h))
            }
        }
        .authenticator { _, response ->
            val u = digestUser ?: return@authenticator null
            val p = digestPass ?: return@authenticator null
            if (response.priorResponse != null) return@authenticator null
            val h = response.header("WWW-Authenticate") ?: return@authenticator null
            val ch = DigestAuth.parseChallenge(h) ?: return@authenticator null
            val req = response.request
            val uri = req.url.encodedPath + (req.url.encodedQuery?.let { "?$it" } ?: "")
            response.request.newBuilder().header("Authorization", DigestAuth.authorization(ch, u, p, req.method, uri, ++digestCount, java.util.UUID.randomUUID().toString().replace("-", "").take(16))).build()
        }
        .build()

    private var digestCount = 0

    /** The same browser identity as the in-app router page, so a borrowed session looks the same to the router. */
    private val userAgent: String by lazy {
        try { android.webkit.WebSettings.getDefaultUserAgent(com.elgamal.wifimanager.app.WifiApp.instance) } catch (e: Throwable) { null }
            ?: "Mozilla/5.0 (Linux; Android) RouterApp"
    }

    fun hasCookies(): Boolean = synchronized(cookies) { cookies.isNotEmpty() }
    fun clearCookies() = synchronized(cookies) { cookies.clear() }

    /** After the user signs in on the real router page inside the app, reuse that session here. */
    fun importWebViewCookies(): Boolean {
        val cm = try { CookieManager.getInstance() } catch (e: Exception) { null }
        try { cm?.flush() } catch (_: Exception) {}
        val raw = listOf(base, base.trimEnd('/'), base.replaceFirst("http://", "https://"))
            .firstNotNullOfOrNull { u -> try { cm?.getCookie(u)?.takeIf { it.isNotBlank() } } catch (e: Exception) { null } }
        if (raw == null) { log.add("import browser session", false, "no cookies from the router page"); return false }
        val url = base.toHttpUrl()
        val parsed = raw.split(";").mapNotNull { part ->
            val kv = part.trim()
            if (kv.isEmpty() || !kv.contains("=")) null else Cookie.parse(url, "$kv; Path=/")
        }
        synchronized(cookies) { if (parsed.isNotEmpty()) cookies.clear(); parsed.forEach { cookies[it.name] = it } }
        log.add("import browser session", parsed.isNotEmpty(), "${parsed.size} cookie(s)")
        return parsed.isNotEmpty()
    }

    suspend fun get(path: String, headers: Map<String, String> = emptyMap()): Res = exec(
        Request.Builder().url(url(path)).get().apply { headers.forEach { (k, v) -> header(k, v) } }.build()
    )

    suspend fun postForm(path: String, form: Map<String, String>, headers: Map<String, String> = emptyMap()): Res {
        val b = FormBody.Builder()
        form.forEach { (k, v) -> b.add(k, v) }
        return exec(Request.Builder().url(url(path)).post(b.build()).apply { headers.forEach { (k, v) -> header(k, v) } }.build())
    }

    suspend fun postRaw(path: String, body: String, contentType: String, headers: Map<String, String> = emptyMap()): Res = exec(
        Request.Builder().url(url(path)).post(body.toRequestBody(contentType.toMediaType()))
            .apply { headers.forEach { (k, v) -> header(k, v) } }.build()
    )

    private fun url(path: String): String = if (path.startsWith("http")) path else base.trimEnd('/') + "/" + path.trimStart('/')

    private suspend fun exec(req: Request): Res = withContext(Dispatchers.IO) {
        try {
            client.newCall(req.newBuilder().header("Referer", base).header("User-Agent", userAgent).build())
                .execute().use { r: Response -> Res(r.code, r.body?.string() ?: "", r.headers.toMultimap()) }
        } catch (e: UnknownHostException) {
            throw RouterException(FailReason.UNREACHABLE, e.message)
        } catch (e: ConnectException) {
            throw RouterException(FailReason.UNREACHABLE, e.message)
        } catch (e: SocketTimeoutException) {
            throw RouterException(FailReason.UNREACHABLE, "timeout")
        } catch (e: javax.net.ssl.SSLException) {
            // Never bypass certificate checks silently; only a certificate the user chose to trust for their router is accepted.
            throw RouterException(FailReason.TLS_ERROR, e.message)
        } catch (e: IOException) {
            throw RouterException(FailReason.HTTP_ERROR, e.message)
        }
    }

    data class Res(val code: Int, val body: String, val headers: Map<String, List<String>>) {
        val ok get() = code in 200..299
    }

    companion object {
        fun normalize(addr: String): String {
            var a = addr.trim()
            if (a.isEmpty()) a = "192.168.1.1"
            if (!a.startsWith("http://") && !a.startsWith("https://")) a = "http://$a"
            return a.trimEnd('/') + "/"
        }
    }
}
