package com.elgamal.wifimanager.core

import java.io.ByteArrayOutputStream

/** Minimal DNS / mDNS message builder and parser (RFC 1035 + RFC 6762). */
object DnsMessage {
    const val TYPE_A = 1
    const val TYPE_PTR = 12
    const val TYPE_TXT = 16
    const val TYPE_SRV = 33
    const val TYPE_ANY = 255

    data class Record(
        val name: String,
        val type: Int,
        /** PTR/SRV target, A address, or TXT strings joined by '\n' */
        val data: String
    )

    fun buildQuery(id: Int, name: String, qtype: Int, unicastResponse: Boolean = false): ByteArray =
        buildMultiQuery(id, listOf(name), qtype, unicastResponse)

    fun buildMultiQuery(id: Int, names: List<String>, qtype: Int, unicastResponse: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        out.write((id ushr 8) and 255); out.write(id and 255)
        // flags: standard query, recursion desired only for unicast DNS (id != 0)
        if (id != 0) { out.write(0x01); out.write(0x00) } else { out.write(0x00); out.write(0x00) }
        out.write(0); out.write(names.size)   // QDCOUNT
        repeat(6) { out.write(0) }            // AN, NS, AR
        for (name in names) {
            writeName(out, name)
            out.write(0); out.write(qtype)
            val qclass = if (unicastResponse) 0x8001 else 0x0001
            out.write((qclass ushr 8) and 255); out.write(qclass and 255)
        }
        return out.toByteArray()
    }

    private fun writeName(out: ByteArrayOutputStream, name: String) {
        for (label in name.trimEnd('.').split(".")) {
            if (label.isEmpty()) continue
            val bytes = label.toByteArray(Charsets.UTF_8)
            out.write(bytes.size.coerceAtMost(63))
            out.write(bytes, 0, bytes.size.coerceAtMost(63))
        }
        out.write(0)
    }

    /** Parses answer, authority and additional sections. Returns empty list on malformed packets. */
    fun parse(buf: ByteArray, len: Int = buf.size): List<Record> {
        try {
            if (len < 12) return emptyList()
            val qd = u16(buf, 4)
            val total = u16(buf, 6) + u16(buf, 8) + u16(buf, 10)
            var off = 12
            repeat(qd) {
                off = readName(buf, off, len).second
                off += 4
            }
            val out = ArrayList<Record>()
            repeat(total) {
                if (off >= len) return out
                val (name, next) = readName(buf, off, len)
                off = next
                if (off + 10 > len) return out
                val type = u16(buf, off)
                val rdLen = u16(buf, off + 8)
                val rdStart = off + 10
                if (rdStart + rdLen > len) return out
                val data: String? = when (type) {
                    TYPE_A -> if (rdLen == 4) Ipv4.fromBytes(buf.copyOfRange(rdStart, rdStart + 4)) else null
                    TYPE_PTR -> readName(buf, rdStart, len).first
                    TYPE_SRV -> if (rdLen > 6) readName(buf, rdStart + 6, len).first else null
                    TYPE_TXT -> readTxt(buf, rdStart, rdLen)
                    else -> null
                }
                if (data != null) out.add(Record(name, type, data))
                off = rdStart + rdLen
            }
            return out
        } catch (e: Exception) {
            return emptyList()
        }
    }

    private fun readTxt(buf: ByteArray, start: Int, len: Int): String {
        val parts = ArrayList<String>()
        var p = start
        while (p < start + len) {
            val l = buf[p].toInt() and 255
            p++
            if (p + l > start + len) break
            parts.add(String(buf, p, l, Charsets.UTF_8))
            p += l
        }
        return parts.joinToString("\n")
    }

    /** Returns (name, offset after the name in the original position). Handles compression pointers. */
    fun readName(buf: ByteArray, start: Int, len: Int): Pair<String, Int> {
        val labels = ArrayList<String>()
        var off = start
        var jumped = false
        var endOff = start
        var guard = 0
        while (off < len && guard++ < 128) {
            val l = buf[off].toInt() and 255
            if (l == 0) {
                off++
                if (!jumped) endOff = off
                break
            }
            if ((l and 0xC0) == 0xC0) {
                if (off + 1 >= len) break
                val ptr = ((l and 0x3F) shl 8) or (buf[off + 1].toInt() and 255)
                if (!jumped) endOff = off + 2
                jumped = true
                off = ptr
                continue
            }
            off++
            if (off + l > len) break
            labels.add(String(buf, off, l, Charsets.UTF_8))
            off += l
            if (!jumped) endOff = off
        }
        return labels.joinToString(".") to endOff
    }

    private fun u16(b: ByteArray, o: Int): Int = ((b[o].toInt() and 255) shl 8) or (b[o + 1].toInt() and 255)

    /** "key=value" lines of a TXT record into a map (keys lower-cased). */
    fun txtToMap(txt: String): Map<String, String> = txt.split("\n").mapNotNull {
        val i = it.indexOf('=')
        if (i <= 0) null else it.substring(0, i).lowercase() to it.substring(i + 1)
    }.toMap()
}

/** NetBIOS node-status (NBSTAT) query on UDP 137: gives Windows/Samba computer name and often the MAC. */
object NetBios {
    fun buildStatusQuery(id: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write((id ushr 8) and 255); out.write(id and 255)
        out.write(0); out.write(0)        // flags
        out.write(0); out.write(1)        // QDCOUNT
        repeat(6) { out.write(0) }
        out.write(0x20)
        // "*" padded with 15 NULs, first-level encoded: each nibble + 'A'
        val raw = ByteArray(16)
        raw[0] = '*'.code.toByte()
        for (b in raw) {
            val v = b.toInt() and 255
            out.write('A'.code + (v ushr 4))
            out.write('A'.code + (v and 15))
        }
        out.write(0)
        out.write(0); out.write(0x21)     // NBSTAT
        out.write(0); out.write(0x01)     // IN
        return out.toByteArray()
    }

    data class Status(val name: String?, val group: String?, val mac: String?)

    fun parseStatus(buf: ByteArray, len: Int = buf.size): Status? {
        try {
            if (len < 57) return null
            var off = 12
            val first = buf[off].toInt() and 255
            off += when {
                first == 0x20 -> 34
                (first and 0xC0) == 0xC0 -> 2
                else -> return null
            }
            off += 10 // type, class, ttl, rdlength
            val count = buf[off].toInt() and 255
            off++
            var name: String? = null
            var group: String? = null
            for (i in 0 until count) {
                if (off + 18 > len) break
                val n = String(buf, off, 15, Charsets.US_ASCII).trim { it <= ' ' }
                val suffix = buf[off + 15].toInt() and 255
                val flags = ((buf[off + 16].toInt() and 255) shl 8) or (buf[off + 17].toInt() and 255)
                val isGroup = (flags and 0x8000) != 0
                if (suffix == 0x00 && !isGroup && name == null) name = n
                if (suffix == 0x00 && isGroup && group == null) group = n
                off += 18
            }
            val mac = if (off + 6 <= len) Mac.fromBytes(buf, off) else null
            return Status(name, group, mac)
        } catch (e: Exception) {
            return null
        }
    }
}

/** SSDP / UPnP discovery helpers. */
object Ssdp {
    const val ADDRESS = "239.255.255.250"
    const val PORT = 1900

    fun mSearch(target: String = "ssdp:all", mx: Int = 2): ByteArray = (
        "M-SEARCH * HTTP/1.1\r\n" +
            "HOST: 239.255.255.250:1900\r\n" +
            "MAN: \"ssdp:discover\"\r\n" +
            "MX: $mx\r\n" +
            "ST: $target\r\n\r\n"
        ).toByteArray(Charsets.US_ASCII)

    /** Header names are lower-cased. */
    fun parseHeaders(text: String): Map<String, String> = text.split("\r\n", "\n").mapNotNull { line ->
        val i = line.indexOf(':')
        if (i <= 0) null else line.substring(0, i).trim().lowercase() to line.substring(i + 1).trim()
    }.toMap()

    data class DeviceDescription(
        val friendlyName: String?,
        val manufacturer: String?,
        val modelName: String?,
        val modelDescription: String?,
        val deviceType: String?
    )

    fun parseDescription(xml: String): DeviceDescription = DeviceDescription(
        friendlyName = Xml.firstTag(xml, "friendlyName"),
        manufacturer = Xml.firstTag(xml, "manufacturer"),
        modelName = Xml.firstTag(xml, "modelName"),
        modelDescription = Xml.firstTag(xml, "modelDescription"),
        deviceType = Xml.firstTag(xml, "deviceType")
    )

    data class Service(val serviceType: String, val controlUrl: String)

    fun parseServices(xml: String): List<Service> {
        val out = ArrayList<Service>()
        val re = Regex("<service>(.*?)</service>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        for (m in re.findAll(xml)) {
            val body = m.groupValues[1]
            val type = Xml.firstTag(body, "serviceType") ?: continue
            val ctrl = Xml.firstTag(body, "controlURL") ?: continue
            out.add(Service(type, ctrl))
        }
        return out
    }
}

/** Tiny tolerant XML helpers; routers often send slightly broken XML so regex is more forgiving than a parser. */
object Xml {
    fun firstTag(xml: String, tag: String): String? {
        val re = Regex("<(?:\\w+:)?${Regex.escape(tag)}(?:\\s[^>]*)?>(.*?)</(?:\\w+:)?${Regex.escape(tag)}>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        return re.find(xml)?.groupValues?.get(1)?.let { unescape(it.trim()) }
    }

    fun unescape(s: String): String = s
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&apos;", "'").replace("&#39;", "'").replace("&amp;", "&")

    fun escape(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")

    /**
     * ZTE "lua" web UI data format:
     * <ajax_response_xml_root><OBJ_ACCESSDEV_ID><Instance><ParaName>MACAddress</ParaName><ParaValue>..</ParaValue>...
     * Returns object id -> list of instances (name -> value).
     */
    fun parseZteObjects(xml: String): Map<String, List<Map<String, String>>> {
        val result = LinkedHashMap<String, MutableList<Map<String, String>>>()
        val objRe = Regex("<(OBJ_[A-Z0-9_]+)>(.*?)</\\1>", RegexOption.DOT_MATCHES_ALL)
        val instRe = Regex("<Instance>(.*?)</Instance>", RegexOption.DOT_MATCHES_ALL)
        val pairRe = Regex("<ParaName>(.*?)</ParaName>\\s*<ParaValue>(.*?)</ParaValue>", RegexOption.DOT_MATCHES_ALL)
        for (o in objRe.findAll(xml)) {
            val list = result.getOrPut(o.groupValues[1]) { ArrayList() }
            for (inst in instRe.findAll(o.groupValues[2])) {
                val map = LinkedHashMap<String, String>()
                for (p in pairRe.findAll(inst.groupValues[1])) {
                    map[p.groupValues[1].trim()] = unescape(p.groupValues[2].trim())
                }
                if (map.isNotEmpty()) list.add(map)
            }
        }
        return result
    }

    /** Error code inside a ZTE response, e.g. <IF_ERRORSTR>SessionTimeout</IF_ERRORSTR> */
    fun zteError(xml: String): String? {
        val err = firstTag(xml, "IF_ERRORSTR") ?: firstTag(xml, "IF_ERRORID") ?: return null
        return if (err.isBlank() || err == "SUCC" || err == "0") null else err
    }
}

/** Parses the IEEE oui.csv or Wireshark "manuf" file into prefix(6 hex) -> vendor. */
object OuiParser {
    fun parse(text: String): Map<String, String> {
        val out = HashMap<String, String>(40000)
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (line.startsWith("MA-L,") || line.startsWith("MA-M,") || line.startsWith("MA-S,")) {
                val f = csvFields(line)
                if (f.size >= 3 && f[1].length >= 6) out[f[1].substring(0, 6).uppercase()] = f[2].trim()
            } else if (line.contains('\t')) {
                // Wireshark manuf: "00:00:0C\tCisco\tCisco Systems, Inc"
                val parts = line.split('\t')
                val prefix = parts[0].replace(":", "").replace("-", "").uppercase()
                if (prefix.length == 6 && parts.size >= 2) {
                    out[prefix] = (if (parts.size >= 3) parts[2] else parts[1]).trim()
                }
            }
        }
        return out
    }

    fun csvFields(line: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && quoted && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> { out.add(sb.toString()); sb.setLength(0) }
                else -> sb.append(c)
            }
            i++
        }
        out.add(sb.toString())
        return out
    }
}
