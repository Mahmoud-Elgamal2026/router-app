package com.elgamal.wifimanager.router

import android.content.Context
import android.net.http.SslCertificate
import java.security.MessageDigest
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Some routers only answer on https with their own (self-made) certificate, which no phone trusts by itself.
 * The user can choose to trust the one certificate their own router shows, on a private home address only.
 * We keep only that certificate's fingerprint and accept exactly that certificate from exactly that address later;
 * any other certificate or address still goes through the normal checks.
 */
object CertPins {
    private const val PREFS = "router_cert_pins"

    private fun prefs(): android.content.SharedPreferences? =
        runCatching { com.elgamal.wifimanager.app.WifiApp.instance.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }.getOrNull()

    /** True for a private IPv4 address written as numbers: 10/8, 172.16/12, 192.168/16, 169.254/16. */
    fun isLanHost(host: String?): Boolean {
        val p = host?.split(".")?.mapNotNull { it.toIntOrNull() } ?: return false
        if (p.size != 4 || p.any { it !in 0..255 }) return false
        return p[0] == 10 || (p[0] == 172 && p[1] in 16..31) || (p[0] == 192 && p[1] == 168) || (p[0] == 169 && p[1] == 254)
    }

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** The fingerprint of the certificate a WebView was shown. */
    fun fingerprint(c: SslCertificate?): String? {
        if (c == null) return null
        val der = runCatching { if (android.os.Build.VERSION.SDK_INT >= 29) c.x509Certificate?.encoded else null }.getOrNull()
            ?: runCatching { SslCertificate.saveState(c).getByteArray("x509-certificate") }.getOrNull()
        return der?.let { sha256(it) }
    }

    fun isTrusted(host: String?, fp: String?): Boolean =
        isLanHost(host) && fp != null && prefs()?.getString(host, null) == fp

    fun hasPin(host: String?): Boolean = isLanHost(host) && prefs()?.getString(host, null) != null

    fun trust(host: String, fp: String) {
        if (!isLanHost(host)) return
        prefs()?.edit()?.putString(host, fp)?.apply()
    }

    /** For OkHttp: normal checks first; if those fail, accept only the certificate the user chose to trust for [host]. */
    fun trustManagerFor(host: String): X509TrustManager {
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as java.security.KeyStore?) }
        val sys = tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
        return object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = sys.checkClientTrusted(chain, authType)
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                try { sys.checkServerTrusted(chain, authType) } catch (e: java.security.cert.CertificateException) {
                    val leaf = chain?.firstOrNull() ?: throw e
                    if (!isTrusted(host, sha256(leaf.encoded))) throw e
                }
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = sys.acceptedIssuers
        }
    }

    fun sslContextFor(tm: X509TrustManager): SSLContext = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), null) }

    /** Normal hostname checks, plus the router's own address once its certificate is trusted. */
    fun hostnameVerifierFor(host: String): HostnameVerifier {
        val def = HttpsURLConnection.getDefaultHostnameVerifier()
        return HostnameVerifier { h, s -> def.verify(h, s) || (h == host && hasPin(host)) }
    }
}
