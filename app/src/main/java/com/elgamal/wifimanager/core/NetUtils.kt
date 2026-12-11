package com.elgamal.wifimanager.core

/**
 * Pure helpers (no Android imports) so they can be unit-tested on the JVM.
 */
object Ipv4 {

    fun toInt(ip: String): Int? {
        val parts = ip.trim().split(".")
        if (parts.size != 4) return null
        var result = 0
        for (part in parts) {
            val v = part.toIntOrNull() ?: return null
            if (v !in 0..255) return null
            result = (result shl 8) or v
        }
        return result
    }

    fun fromInt(v: Int): String =
        "${(v ushr 24) and 255}.${(v ushr 16) and 255}.${(v ushr 8) and 255}.${v and 255}"

    fun fromBytes(b: ByteArray): String? {
        if (b.size != 4) return null
        return "${b[0].toInt() and 255}.${b[1].toInt() and 255}.${b[2].toInt() and 255}.${b[3].toInt() and 255}"
    }

    fun isPrivate(ip: String): Boolean {
        val v = toInt(ip) ?: return false
        val a = (v ushr 24) and 255
        val b = (v ushr 16) and 255
        return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
    }

    /**
     * All usable host addresses of the subnet that [ip] belongs to.
     * Very large subnets are narrowed to the /22 around [ip] (1022 hosts) so a scan stays fast.
     */
    fun hostsInSubnet(ip: String, prefix: Int): List<String> {
        val addr = toInt(ip) ?: return emptyList()
        val eff = prefix.coerceIn(22, 30)
        val mask = -1 shl (32 - eff)
        val network = addr and mask
        val broadcast = network or mask.inv()
        val out = ArrayList<String>()
        var h = network + 1
        while (h < broadcast) {
            out.add(fromInt(h))
            h++
        }
        return out
    }

    /** "1.2.3.4" -> "4.3.2.1.in-addr.arpa" */
    fun reverseName(ip: String): String = ip.split(".").reversed().joinToString(".") + ".in-addr.arpa"

    /** Sort key so 192.168.1.10 comes after 192.168.1.9 */
    fun sortKey(ip: String): Long = (toInt(ip)?.toLong() ?: 0L) and 0xFFFFFFFFL
}

object Mac {
    private const val HEX = "0123456789ABCDEF"

    fun normalize(mac: String?): String? {
        if (mac == null) return null
        val hex = mac.filter { it.isLetterOrDigit() }.uppercase()
        if (hex.length != 12 || hex.any { it !in HEX }) return null
        if (hex == "000000000000" || hex == "FFFFFFFFFFFF") return null
        return hex.chunked(2).joinToString(":")
    }

    /** Locally administered bit set -> phone "private / random MAC" feature. */
    fun isRandomized(mac: String?): Boolean {
        val n = normalize(mac) ?: return false
        val first = n.substring(0, 2).toInt(16)
        return (first and 0x02) != 0
    }

    fun ouiKey(mac: String?): String? = normalize(mac)?.replace(":", "")?.substring(0, 6)

    fun toBytes(mac: String): ByteArray? {
        val n = normalize(mac) ?: return null
        return n.split(":").map { it.toInt(16).toByte() }.toByteArray()
    }

    fun fromBytes(b: ByteArray, offset: Int = 0): String? {
        if (b.size < offset + 6) return null
        val s = (0 until 6).joinToString(":") { String.format("%02X", b[offset + it].toInt() and 255) }
        return normalize(s)
    }

    /** Wake-on-LAN magic packet: 6 x 0xFF + 16 x MAC */
    fun magicPacket(mac: String): ByteArray? {
        val m = toBytes(mac) ?: return null
        val out = ByteArray(6 + 16 * 6)
        for (i in 0 until 6) out[i] = 0xFF.toByte()
        for (r in 0 until 16) System.arraycopy(m, 0, out, 6 + r * 6, 6)
        return out
    }
}

enum class Band { GHZ_2_4, GHZ_5, GHZ_6, OTHER }

object WifiMath {
    /** Wi-Fi channel number from centre frequency (MHz). */
    fun channelOf(freq: Int): Int? = when {
        freq == 2484 -> 14
        freq in 2412..2472 -> (freq - 2407) / 5
        freq in 5160..5885 -> (freq - 5000) / 5
        freq in 5955..7115 -> (freq - 5950) / 5
        else -> null
    }

    fun bandOf(freq: Int): Band = when {
        freq in 2400..2500 -> Band.GHZ_2_4
        freq in 4900..5900 -> Band.GHZ_5
        freq in 5925..7125 -> Band.GHZ_6
        else -> Band.OTHER
    }

    /** 0..4 bars, same thresholds most phones use. */
    fun bars(rssi: Int): Int = when {
        rssi >= -55 -> 4
        rssi >= -67 -> 3
        rssi >= -75 -> 2
        rssi >= -85 -> 1
        else -> 0
    }

    /** 0..100 signal quality */
    fun quality(rssi: Int): Int = ((rssi + 95).coerceIn(0, 60) * 100) / 60

    fun dbmToMw(dbm: Double): Double = Math.pow(10.0, dbm / 10.0)
}
