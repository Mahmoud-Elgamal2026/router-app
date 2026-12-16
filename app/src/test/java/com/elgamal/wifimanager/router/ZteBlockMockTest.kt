package com.elgamal.wifimanager.router

import com.elgamal.wifimanager.core.Mac
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

/**
 * A stand-in for the ZTE H188A pages the app uses to block a device:
 * the view page (with its key as \xNN text), the MAC filter data (XML), and the write that adds or deletes a rule.
 * It checks the app's own steps. Whether the real router takes the same form is only known on the real router.
 */
class ZteBlockMockTest {
    private val view = "firewall_macfilter_t.lua"
    private val tag = "firewall_macfilter_lua.lua"
    private lateinit var server: ServerSocket
    private var mode = "accept"
    private val posts = ArrayList<Map<String, String>>()
    private val rules = linkedMapOf("DEV.MACFILTER.ENTRY1" to "11:22:33:44:55:66")
    private var webPosterCalls = 0

    private fun form(s: String) = s.split("&").filter { it.contains("=") }.associate {
        URLDecoder.decode(it.substringBefore("="), "UTF-8") to URLDecoder.decode(it.substringAfter("="), "UTF-8")
    }

    private fun dataXml(): String = buildString {
        append("<ajax_response_xml_root><IF_ERRORSTR>SUCC</IF_ERRORSTR><IF_ERRORPARAM>SUCC</IF_ERRORPARAM><IF_ERRORTYPE>SUCC</IF_ERRORTYPE><OBJ_FWMACFILTER_ID>")
        for ((id, mac) in rules) append("<Instance><ParaName>_InstID</ParaName><ParaValue>$id</ParaValue><ParaName>MACAddress</ParaName><ParaValue>$mac</ParaValue>" +
            "<ParaName>Name</ParaName><ParaValue>old</ParaValue><ParaName>Enable</ParaName><ParaValue>1</ParaValue></Instance>")
        append("</OBJ_FWMACFILTER_ID></ajax_response_xml_root>")
    }

    /** Answers one request per connection, then closes it (enough for the app's HTTP client). */
    private fun answer(sock: Socket): Unit = sock.use { so ->
        val inp = so.getInputStream()
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) { val c = inp.read(); if (c < 0) return@use; head.append(c.toChar()) }
        val lines = head.lines()
        val (method, target) = lines[0].split(" ").let { it[0] to it[1] }
        val len = lines.firstOrNull { it.startsWith("Content-Length:", true) }?.substringAfter(":")?.trim()?.toInt() ?: 0
        val bodyBytes = ByteArray(len); var got = 0
        while (got < len) { val n = inp.read(bodyBytes, got, len - got); if (n < 0) break; got += n }
        val q = form(target.substringAfter("?", ""))
        val (code, text) = route(method, q, String(bodyBytes, Charsets.UTF_8))
        val b = text.toByteArray()
        so.getOutputStream().apply {
            write("HTTP/1.1 $code X\r\nContent-Type: text/html\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(b); flush()
        }
        Unit
    }

    private fun route(method: String, q: Map<String, String>, body: String): Pair<Int, String> = when {
        q["_type"] == "menuView" -> 200 to "<html><script>var _sessionTmpToken = \"\\x41\\x42\\x43\";</script><input name=\"Frm_MACAddress\" value=\"\"></html>"
        q["_type"] == "menuData" && method == "GET" -> 200 to dataXml()
        q["_type"] == "menuData" && method == "POST" -> {
            val f = form(body); synchronized(posts) { posts.add(f) }
            when {
                mode == "reject" -> 400 to "<HTML><HEAD><TITLE>400 Bad Request</TITLE></HEAD><BODY><H2>400 Bad Request</H2>Your request has bad syntax or is inherently impossible to satisfy.</BODY></HTML>"
                f["_sessionTOKEN"] != "ABC" -> 200 to "<ajax_response_xml_root><IF_ERRORSTR>SessionTimeout</IF_ERRORSTR></ajax_response_xml_root>"
                f["IF_ACTION"] == "Apply" && f["_InstID"] == "-1" -> { rules["DEV.MACFILTER.ENTRY${rules.size + 2}"] = f["MACAddress"] ?: ""
                    200 to "<ajax_response_xml_root><IF_ERRORSTR>SUCC</IF_ERRORSTR><IF_ERRORID>0</IF_ERRORID></ajax_response_xml_root>" }
                f["IF_ACTION"] == "Delete" -> { rules.remove(f["_InstID"])
                    200 to "<ajax_response_xml_root><IF_ERRORSTR>SUCC</IF_ERRORSTR><IF_ERRORID>0</IF_ERRORID></ajax_response_xml_root>" }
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

    @After fun stop() { server.close(); WebPoster.impl = null }

    private fun adapter() = ZteH188aAdapter("http://127.0.0.1:${server.localPort}", true).also { it.testSignedIn(view, tag, "ABC") }

    @Test fun offAddsOneRuleWithOneWriteAndIsReadBack() = runBlocking {
        val a = adapter()
        val t0 = System.currentTimeMillis()
        a.setBlocked("aa:bb:cc:dd:ee:ff", "Phone", true)
        val took = System.currentTimeMillis() - t0
        assertEquals("one write only (a yes from the router isn't sent again)", 1, posts.size)
        assertEquals("Apply", posts[0]["IF_ACTION"]); assertEquals("ABC", posts[0]["_sessionTOKEN"])
        assertEquals("AA:BB:CC:DD:EE:FF", posts[0]["MACAddress"])
        assertEquals("the router's own page isn't run after a yes", 0, webPosterCalls)
        assertTrue("read back", Mac.normalize("aa:bb:cc:dd:ee:ff") in a.blockedMacs())
        assertTrue("took ${took}ms", took < 5_000)
    }

    @Test fun offTwiceDoesNotAddTwice() = runBlocking {
        val a = adapter()
        a.setBlocked("aa:bb:cc:dd:ee:ff", "Phone", true)
        a.setBlocked("aa:bb:cc:dd:ee:ff", "Phone", true)
        assertEquals(1, posts.size); assertEquals(2, rules.size)
    }

    @Test fun onRemovesTheRule() = runBlocking {
        val a = adapter()
        a.setBlocked("aa:bb:cc:dd:ee:ff", "Phone", true)
        a.setBlocked("aa:bb:cc:dd:ee:ff", "Phone", false)
        assertEquals("Delete", posts.last()["IF_ACTION"])
        assertFalse(Mac.normalize("aa:bb:cc:dd:ee:ff") in a.blockedMacs())
    }

    @Test fun routerSaying400EndsQuicklyWithItsAnswer() = runBlocking {
        mode = "reject"
        val a = adapter()
        val t0 = System.currentTimeMillis()
        try { a.setBlocked("aa:bb:cc:dd:ee:ff", "Phone", true); fail("should not say done") } catch (e: RouterException) {
            assertTrue(e.detail ?: "", (e.detail ?: "").contains("400"))
        }
        val took = System.currentTimeMillis() - t0
        assertTrue("took ${took}ms", took < 20_000)
        assertFalse(Mac.normalize("aa:bb:cc:dd:ee:ff") in a.blockedMacs())
    }
}
