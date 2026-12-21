package com.elgamal.wifimanager.router

import com.elgamal.wifimanager.core.Mac
import com.elgamal.wifimanager.core.ZteSign
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.KeyPairGenerator
import javax.crypto.Cipher

/**
 * A stand-in for newer ZTE firmware (page script with IntegCheck), as others have documented it for ZTE routers:
 * reads work, but every change without a valid "Check" header gets "400 Bad Request, bad syntax", the same answer
 * Mahmoud's router gives. The key is written in the main page. Block rules keep the device in SrcMacAddr, and a
 * separate switch (MacFilterEnable, MacFilterTarget) turns the whole filter on.
 * Whether his router takes the signed change is only known on his router.
 */
class ZteSignedRouterMockTest {
    private val view = "filterCriteria"
    private val tag = "firewall_macfilterv3_lua.lua"
    private val switchTag = "firewall_filterglobal_lua.lua"
    private lateinit var server: ServerSocket
    private val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.generateKeyPair()
    private val keyB64 = java.util.Base64.getEncoder().encodeToString(keys.public.encoded)
    private var keyOnMainPage = true
    private var switchOn = "0"
    private var switchTarget = "Discard"
    private val posts = ArrayList<Pair<Map<String, String>, String?>>()  // form, Check header
    private val refused400 = ArrayList<String>()
    private val rules = linkedMapOf("DEV.FW.MACFILTER.ENTRY1" to "11:22:33:44:55:66")
    private var webPosterCalls = 0

    private fun form(s: String) = s.split("&").filter { it.contains("=") }.associate {
        URLDecoder.decode(it.substringBefore("="), "UTF-8") to URLDecoder.decode(it.substringAfter("="), "UTF-8")
    }

    private val ok = "<ajax_response_xml_root><IF_ERRORSTR>SUCC</IF_ERRORSTR><IF_ERRORID>0</IF_ERRORID></ajax_response_xml_root>"
    private val badSyntax = "<HTML><HEAD><TITLE>400 Bad Request</TITLE></HEAD><BODY><H2>400 Bad Request</H2>Your request has bad syntax or is inherently impossible to satisfy.</BODY></HTML>"

    private fun rulesXml(): String = buildString {
        append("<ajax_response_xml_root><IF_ERRORSTR>SUCC</IF_ERRORSTR><OBJ_FWMACFILTERV3_ID>")
        for ((id, mac) in rules) append("<Instance><ParaName>_InstID</ParaName><ParaValue>$id</ParaValue><ParaName>Name</ParaName><ParaValue>old</ParaValue>" +
            "<ParaName>SrcMacAddr</ParaName><ParaValue>$mac</ParaValue><ParaName>DstMacAddr</ParaName><ParaValue></ParaValue>" +
            "<ParaName>Protocol</ParaName><ParaValue>ALL</ParaValue><ParaName>Type</ParaName><ParaValue>Route</ParaValue></Instance>")
        append("</OBJ_FWMACFILTERV3_ID></ajax_response_xml_root>")
    }

    private fun switchXml() = "<ajax_response_xml_root><IF_ERRORSTR>SUCC</IF_ERRORSTR><OBJ_FWFILTERGLOBAL_ID><Instance>" +
        "<ParaName>_InstID</ParaName><ParaValue>DEV.FW.FILTERGLOBAL</ParaValue><ParaName>MacFilterEnable</ParaName><ParaValue>$switchOn</ParaValue>" +
        "<ParaName>MacFilterTarget</ParaName><ParaValue>$switchTarget</ParaValue></Instance></OBJ_FWFILTERGLOBAL_ID></ajax_response_xml_root>"

    private fun mainPage() = if (!keyOnMainPage) "<html><body>home</body></html>" else
        "<html><script>function asyEncode(s){ var pubKey = \"-----BEGIN PUBLIC KEY-----\\n" + keyB64.chunked(64).joinToString("\\n") +
            "\\n-----END PUBLIC KEY-----\"; } commConf.IntegCheck = true;</script></html>"

    /** True when [check] is the router's key over the SHA-256 of exactly [body]. */
    private fun validCheck(check: String?, body: String): Boolean = check != null && runCatching {
        val c = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.DECRYPT_MODE, keys.private) }
        String(c.doFinal(java.util.Base64.getDecoder().decode(check)), Charsets.UTF_8) == ZteSign.sha256Hex(body)
    }.getOrDefault(false)

    private fun answer(sock: Socket): Unit = sock.use { so ->
        val inp = so.getInputStream()
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) { val c = inp.read(); if (c < 0) return@use; head.append(c.toChar()) }
        val lines = head.lines()
        val (method, target) = lines[0].split(" ").let { it[0] to it[1] }
        fun header(n: String) = lines.firstOrNull { it.startsWith("$n:", true) }?.substringAfter(":")?.trim()
        val len = header("Content-Length")?.toInt() ?: 0
        val bodyBytes = ByteArray(len); var got = 0
        while (got < len) { val n = inp.read(bodyBytes, got, len - got); if (n < 0) break; got += n }
        val (code, text) = route(method, target, form(target.substringAfter("?", "")), String(bodyBytes, Charsets.UTF_8), header("Check"))
        val b = text.toByteArray()
        so.getOutputStream().apply {
            write("HTTP/1.1 $code X\r\nContent-Type: text/html\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(b); flush()
        }
        Unit
    }

    private fun route(method: String, path: String, q: Map<String, String>, body: String, check: String?): Pair<Int, String> = when {
        path == "/" -> 200 to mainPage()
        q["_type"] == "menuView" -> 200 to "<html><script>var _sessionTmpToken = \"\\x30\\x30\\x30\";</script><script>var _sessionTmpToken = \"\\x41\\x42\\x43\";</script>" +
            "<input name=\"Frm_Name\" value=\"\"><input name=\"Frm_SrcMacAddr\" value=\"\"></html>"
        q["_type"] == "menuData" && method == "GET" -> when (q["_tag"]) { tag -> 200 to rulesXml(); switchTag -> 200 to switchXml()
            else -> 200 to "<ajax_response_xml_root><IF_ERRORSTR>ParaError</IF_ERRORSTR></ajax_response_xml_root>" }
        q["_type"] == "menuData" && method == "POST" -> {
            val f = form(body); synchronized(posts) { posts.add(f to check) }
            when {
                !validCheck(check, body) -> { synchronized(refused400) { refused400.add(q["_tag"] ?: "") }; 400 to badSyntax }
                f["_sessionTOKEN"] != "ABC" -> 200 to "<ajax_response_xml_root><IF_ERRORSTR>SessionTimeout</IF_ERRORSTR></ajax_response_xml_root>"
                !body.endsWith("_sessionTOKEN=ABC") -> 400 to badSyntax
                q["_tag"] == switchTag -> { f["MacFilterEnable"]?.let { switchOn = it }; 200 to ok }
                f.containsKey("MACAddress") || f.containsKey("Enable") -> 200 to "<ajax_response_xml_root><IF_ERRORSTR>ParaError</IF_ERRORSTR></ajax_response_xml_root>"
                f["IF_ACTION"] == "Apply" && f["_InstID"] == "-1" -> { rules["DEV.FW.MACFILTER.ENTRY${rules.size + 2}"] = f["SrcMacAddr"] ?: ""; 200 to ok }
                f["IF_ACTION"] == "Delete" -> { rules.remove(f["_InstID"]); 200 to ok }
                else -> 200 to "<ajax_response_xml_root><IF_ERRORSTR>ParaError</IF_ERRORSTR></ajax_response_xml_root>"
            }
        }
        else -> 404 to "no"
    }

    @Before fun start() {
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        Thread { while (!server.isClosed) { val so = runCatching { server.accept() }.getOrNull() ?: break; Thread { runCatching { answer(so) } }.start() } }.apply { isDaemon = true }.start()
        WebPoster.impl = { _, _, _, _ -> webPosterCalls++; "500|" }
    }

    @After fun stop() { server.close(); WebPoster.impl = null; ZteSign.builtInKey = ZteSign.ZTE_KEY }

    private fun adapter() = ZteH188aAdapter("http://127.0.0.1:${server.localPort}", true).also { it.testSignedIn(view, tag, "ABC") }

    /** His symptom: a change the router can't check against its key gets "400 Bad Request, bad syntax", while reads work. */
    @Test fun changeSignedWithAKeyTheRouterDoesNotHoldGetsTheSame400HeSees() = runBlocking {
        keyOnMainPage = false   // pages show no key, and ZTE's usual key is not this mock's
        val a = adapter()
        try { a.setBlocked("aa:bb:cc:dd:ee:ff", "Phone", true); fail("should not say done") } catch (e: RouterException) {
            assertTrue(e.detail ?: "", (e.detail ?: "").contains("400"))
            assertTrue("says how it was signed: ${e.detail}", (e.detail ?: "").contains("[ZTE key]"))
        }
        assertTrue("the router answered 400", refused400.isNotEmpty())
        assertFalse(Mac.normalize("aa:bb:cc:dd:ee:ff") in a.blockedMacs())
    }

    /** The router's pages don't show the key to the app: the change is still signed with the key ZTE pages carry. */
    @Test fun keyNotOnThePagesStillSignsWithTheUsualZteKey() = runBlocking {
        keyOnMainPage = false
        ZteSign.builtInKey = keyB64   // stands in for ZTE's usual key, whose private half only routers hold
        val a = adapter()
        a.setBlocked("aa:bb:cc:dd:ee:ff", "Phone", true)
        assertTrue("no 400: $refused400", refused400.isEmpty())
        assertTrue("every change signed", posts.all { it.second != null })
        assertTrue("read back", Mac.normalize("aa:bb:cc:dd:ee:ff") in a.blockedMacs())
        a.setBlocked("aa:bb:cc:dd:ee:ff", "Phone", false)
        assertFalse(Mac.normalize("aa:bb:cc:dd:ee:ff") in a.blockedMacs())
    }

    @Test fun signedOffAddsTheRuleAndTurnsTheFilterOn() = runBlocking {
        val a = adapter()
        a.setBlocked("aa:bb:cc:dd:ee:ff", "Phone", true)
        assertTrue("no 400: ${refused400}", refused400.isEmpty())
        assertTrue("every change signed", posts.all { it.second != null })
        val add = posts.first { it.first["IF_ACTION"] == "Apply" && it.first["_InstID"] == "-1" }.first
        assertEquals("AA:BB:CC:DD:EE:FF", add["SrcMacAddr"])
        assertNull("no old-style box", add["MACAddress"]); assertNull(add["Enable"])
        assertEquals("ALL", add["Protocol"]); assertEquals("Route", add["Type"])
        assertEquals("filter switch turned on", "1", switchOn)
        assertEquals("the router's own page isn't run after a yes", 0, webPosterCalls)
        assertTrue("read back", Mac.normalize("aa:bb:cc:dd:ee:ff") in a.blockedMacs())
    }

    @Test fun signedOnRemovesTheRule() = runBlocking {
        val a = adapter()
        a.setBlocked("aa:bb:cc:dd:ee:ff", "Phone", true)
        a.setBlocked("aa:bb:cc:dd:ee:ff", "Phone", false)
        assertTrue(refused400.isEmpty())
        assertEquals("Delete", posts.last().first["IF_ACTION"])
        assertFalse(Mac.normalize("aa:bb:cc:dd:ee:ff") in a.blockedMacs())
        assertTrue("the old rule stays", Mac.normalize("11:22:33:44:55:66") in a.blockedMacs())
    }

    @Test fun filterAlreadyOnIsLeftAlone() = runBlocking {
        switchOn = "1"
        val a = adapter()
        a.setBlocked("aa:bb:cc:dd:ee:ff", "Phone", true)
        assertEquals("only the rule was written", 1, posts.size)
    }

    @Test fun allowListFilterIsNotSwitchedOn() = runBlocking {
        switchTarget = "Permit"
        val a = adapter()
        try { a.setBlocked("aa:bb:cc:dd:ee:ff", "Phone", true); fail("should say why") } catch (e: RouterException) {
            assertTrue(e.detail ?: "", (e.detail ?: "").contains("يسمح"))
        }
        assertEquals("switch untouched", "0", switchOn)
        assertTrue(posts.none { it.first.containsKey("MacFilterEnable") })
    }
}
