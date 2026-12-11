package com.elgamal.wifimanager.core

import java.security.MessageDigest
import java.security.SecureRandom

object Hashing {
    fun sha256Hex(s: String): String = hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)))
    fun md5Hex(s: String): String = hex(MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8)))
    fun hex(b: ByteArray): String = b.joinToString("") { String.format("%02x", it.toInt() and 255) }

    fun randomDigits(count: Int): String {
        val r = SecureRandom()
        return (0 until count).joinToString("") { r.nextInt(10).toString() }
    }

    fun randomHex(bytes: Int): String {
        val b = ByteArray(bytes)
        SecureRandom().nextBytes(b)
        return hex(b)
    }
}

/** HTTP Digest (RFC 2617, MD5 / qop=auth) as used by TR-064 routers such as FRITZ!Box. */
object DigestAuth {
    data class Challenge(val realm: String, val nonce: String, val qop: String?, val opaque: String?, val algorithm: String?)

    fun parseChallenge(header: String): Challenge? {
        if (!header.trim().startsWith("Digest", ignoreCase = true)) return null
        val params = HashMap<String, String>()
        val re = Regex("(\\w+)\\s*=\\s*(?:\"([^\"]*)\"|([^,\\s]+))")
        for (m in re.findAll(header.substringAfter(' '))) {
            params[m.groupValues[1].lowercase()] = m.groupValues[2].ifEmpty { m.groupValues[3] }
        }
        val realm = params["realm"] ?: return null
        val nonce = params["nonce"] ?: return null
        return Challenge(realm, nonce, params["qop"], params["opaque"], params["algorithm"])
    }

    fun authorization(c: Challenge, user: String, pass: String, method: String, uri: String, nc: Int, cnonce: String): String {
        val ha1 = Hashing.md5Hex("$user:${c.realm}:$pass")
        val ha2 = Hashing.md5Hex("$method:$uri")
        val useQop = c.qop?.split(",")?.map { it.trim() }?.contains("auth") == true
        val ncStr = String.format("%08x", nc)
        val response = if (useQop) Hashing.md5Hex("$ha1:${c.nonce}:$ncStr:$cnonce:auth:$ha2")
        else Hashing.md5Hex("$ha1:${c.nonce}:$ha2")
        val sb = StringBuilder("Digest username=\"$user\", realm=\"${c.realm}\", nonce=\"${c.nonce}\", uri=\"$uri\", response=\"$response\"")
        if (c.algorithm != null) sb.append(", algorithm=${c.algorithm}")
        if (c.opaque != null) sb.append(", opaque=\"${c.opaque}\"")
        if (useQop) sb.append(", qop=auth, nc=$ncStr, cnonce=\"$cnonce\"")
        return sb.toString()
    }
}
