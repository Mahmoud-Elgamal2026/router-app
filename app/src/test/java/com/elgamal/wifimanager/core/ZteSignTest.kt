package com.elgamal.wifimanager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.security.KeyPairGenerator
import javax.crypto.Cipher

class ZteSignTest {
    private val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.generateKeyPair()
    private val b64 = java.util.Base64.getEncoder().encodeToString(pair.public.encoded)

    /** How the router's page writes the key: a JS string with \n written as two characters. */
    private fun pageWithKey() = "<script>function asyEncode(s){ var pubKey = \"-----BEGIN PUBLIC KEY-----\\n" +
        b64.chunked(64).joinToString("\\n") + "\\n-----END PUBLIC KEY-----\"; }</script>"

    @Test fun findsTheKeyInThePageScript() {
        assertEquals(b64, ZteSign.findKey(pageWithKey()))
        assertNull(ZteSign.findKey("<html>no key</html>"))
        assertNull(ZteSign.findKey("-----BEGIN PUBLIC KEY-----short-----END PUBLIC KEY-----"))
    }

    @Test fun findsAKeyWrittenAsJoinedStrings() {
        val parts = b64.chunked(64)
        val page = "var k = \"-----BEGIN PUBLIC KEY-----\" + \"" + parts.joinToString("\" + \"") + "\" + \"-----END PUBLIC KEY-----\";"
        assertEquals(b64, ZteSign.findKey(page))
    }

    @Test fun checkIsTheRsaOfTheBodyHash() {
        val body = ZteSign.body(linkedMapOf("_sessionTOKEN" to "ABC", "IF_ACTION" to "Apply", "Name" to "My Phone (1)"))
        assertEquals("IF_ACTION=Apply&Name=My%20Phone%20(1)&_sessionTOKEN=ABC", body)
        val check = ZteSign.check(b64, body)
        val c = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.DECRYPT_MODE, pair.private) }
        val plain = String(c.doFinal(java.util.Base64.getDecoder().decode(check)), Charsets.UTF_8)
        assertEquals(ZteSign.sha256Hex(body), plain)
        assertEquals(64, plain.length)
        assertNotNull(Regex("[0-9a-f]{64}").matchEntire(plain))
    }

    @Test fun encodesLikeTheBrowser() {
        assertEquals("a%20b!'()*~-_.%3A%26%3D%2B%2F", ZteSign.encodeComponent("a b!'()*~-_.:&=+/"))
        assertEquals("%D8%B1%D8%A7%D9%88%D8%AA%D8%B1", ZteSign.encodeComponent("راوتر"))
    }
}
