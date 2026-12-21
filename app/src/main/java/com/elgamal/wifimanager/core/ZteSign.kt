package com.elgamal.wifimanager.core

import java.security.KeyFactory
import java.security.MessageDigest
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher

/**
 * Newer ZTE firmware (the page script's IntegCheck) only takes a change when it carries a "Check" header:
 * base64( RSA PKCS#1 v1.5 ( router's public key, lowercase hex SHA-256 of the exact body ) ).
 * Without it the router answers every change with HTTP 400 "bad syntax" while reads keep working.
 * The public key is written in the router's own pages (the asyEncode() script).
 */
object ZteSign {
    /**
     * The key ZTE puts in its web pages (asyEncode in commpage_status_comm.lp). The same key is in every ZTE firmware
     * that others have published (F660, F670L, F609, F6107A, F8648P, H1600, H3600, BE7200), so it is used when this
     * router's pages don't show it to the app. Tests may swap it for a key whose private half they hold.
     */
    const val ZTE_KEY = "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAodPTerkUVCYmv28SOfRV7UKHVujx/HjCUTAWy9l0L5H0JV0LfDudTdMNPEKloZsNam3YrtEnq6jqMLJV4ASb" +
        "1d6axmIgJ636wyTUS99gj4BKs6bQSTUSE8h/QkUYv4gEIt3saMS0pZpd90y6+B/9hZxZE/RKU8e+zgRqp1/762TB7vcjtjOwXRDEL0w71Jk9i8VUQ59MR1Uj5E8X3WIc" +
        "fYSK5RWBkMhfaTRM6ozS9Bqhi40xlSOb3GBxCmliCifOJNLoO9kFoWgAIw5hkSIbGH+4Csop9Uy8VvmmB+B3ubFLN35qIa5OG5+SDXn4L7FeAA5lRiGxRi8tsWrtew8wnwIDAQAB"
    @Volatile var builtInKey: String = ZTE_KEY

    /** The router's public key (base64 of its DER form) from a page or script, or null when the text has none. */
    fun findKey(text: String): String? {
        val m = Regex("-----BEGIN PUBLIC KEY-----(.*?)-----END PUBLIC KEY-----", RegexOption.DOT_MATCHES_ALL).find(text) ?: return null
        val b64 = m.groupValues[1]
            .replace(Regex("\"\\s*\\+\\s*\""), "")   // "abc" + "def" in the page script
            .replace(Regex("'\\s*\\+\\s*'"), "")
            .replace("\\r", "").replace("\\n", "").replace("\\/", "/")
            .filter { it.isLetterOrDigit() || it == '+' || it == '/' || it == '=' }
        return b64.takeIf { it.length > 100 && runCatching { publicKey(it) }.isSuccess }
    }

    private fun publicKey(b64: String) =
        KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(java.util.Base64.getDecoder().decode(b64)))

    fun sha256Hex(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /** The Check header value for [body], exactly as the router's page makes it. */
    fun check(keyB64: String, body: String): String {
        val c = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        c.init(Cipher.ENCRYPT_MODE, publicKey(keyB64))
        return java.util.Base64.getEncoder().encodeToString(c.doFinal(sha256Hex(body).toByteArray(Charsets.UTF_8)))
    }

    /** Same as the page's encodeURIComponent, so the body is byte for byte what the browser would send. */
    fun encodeComponent(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")
        .replace("+", "%20").replace("%21", "!").replace("%27", "'").replace("%28", "(").replace("%29", ")").replace("%7E", "~")

    /** "k=v&k=v" with _sessionTOKEN last, like the page script builds it. */
    fun body(form: Map<String, String>): String {
        val (tok, rest) = form.entries.partition { it.key == "_sessionTOKEN" }
        return (rest + tok).joinToString("&") { (k, v) -> k + "=" + encodeComponent(v) }
    }
}
