package com.redonecollective.sitr.linux

import com.redonecollective.sitr.domain.VendorIeRecord
import com.redonecollective.sitr.domain.toHexUpper

/** One Wi-Fi frame heard in monitor mode, reduced to who, where and how strong. */
sealed interface Dot11 {
    /** Signal of the transmitter, dBm, or null when the card did not report it. */
    val rssi: Int?
    val freqMhz: Int

    data class Ap(
        val bssid: String,
        val ssid: String,
        val hidden: Boolean,
        /** Probe responses can carry the name a beacon hides. */
        val fromBeacon: Boolean,
        val channel: Int,
        val security: String,
        val vendorIes: List<VendorIeRecord>,
        val adhoc: Boolean,
        override val rssi: Int?,
        override val freqMhz: Int,
    ) : Dot11

    /** A client asking for a network. [ssid] is null for a wildcard request that names none. */
    data class Probe(
        val station: String,
        val ssid: String?,
        val vendorIes: List<VendorIeRecord>,
        override val rssi: Int?,
        override val freqMhz: Int,
    ) : Dot11

    /** A client and an access point exchanging frames. */
    data class Link(
        val station: String,
        val bssid: String,
        /** False when the access point sent it, so [rssi] is the access point's. */
        val fromStation: Boolean,
        /** Data or an accepted association, as opposed to an attempt to join. */
        val joined: Boolean,
        val ssid: String? = null,
        override val rssi: Int?,
        override val freqMhz: Int,
    ) : Dot11
}

/** Reads radiotap + 802.11 frames as they come from the radio helper. */
object Dot11Parser {
    private class Radio(val length: Int, val rssi: Int?, val freq: Int, val fcs: Boolean, val bad: Boolean)

    fun parse(b: ByteArray): Dot11? {
        val radio = radiotap(b) ?: return null
        if (radio.bad) return null
        val at = radio.length
        var end = b.size
        if (end < at + 24) return null
        val fc0 = u8(b, at)
        val fc1 = u8(b, at + 1)
        val type = fc0 shr 2 and 3
        val sub = fc0 shr 4
        val a1 = mac(b, at + 4)
        val a2 = mac(b, at + 10)
        val a3 = mac(b, at + 16)
        if (type == 2) return data(fc1, a1, a2, a3, radio)
        if (type != 0) return null
        // Only management frames arrive whole, so only they still end in a checksum.
        if (radio.fcs) end -= 4
        val body = at + 24 + if (fc1 and 0x80 != 0) 4 else 0
        return when (sub) {
            8, 5 -> beacon(b, body, end, a3, beacon = sub == 8, radio)
            4 -> {
                val ies = Ies(b, body, end)
                station(a2)?.let { Dot11.Probe(it, ies.ssid?.takeIf(String::isNotEmpty), ies.vendor, radio.rssi, radio.freq) }
            }
            0 -> request(b, body + 4, end, a1, a2, radio)
            2 -> request(b, body + 10, end, a1, a2, radio)
            // Association and reassociation responses. Status 0 is an accepted join.
            1, 3 -> {
                if (end < body + 4 || u16(b, body + 2) != 0) return null
                val sta = station(a1) ?: return null
                Dot11.Link(sta, a2, fromStation = false, joined = true, rssi = radio.rssi, freqMhz = radio.freq)
            }
            else -> null
        }
    }

    private fun request(b: ByteArray, ies: Int, end: Int, ap: String, sta: String, r: Radio): Dot11? {
        if (!isUnicast(ap)) return null
        return station(sta)?.let {
            Dot11.Link(it, ap, fromStation = true, joined = false, ssid = Ies(b, ies, end).ssid?.takeIf(String::isNotEmpty), rssi = r.rssi, freqMhz = r.freq)
        }
    }

    private fun data(fc1: Int, a1: String, a2: String, a3: String, r: Radio): Dot11? = when (fc1 and 3) {
        // To the access point: a1 is the BSSID, a2 the client.
        1 -> station(a2)?.takeIf { isUnicast(a1) && a1 != a2 }?.let { Dot11.Link(it, a1, true, true, rssi = r.rssi, freqMhz = r.freq) }
        // From the access point: a2 is the BSSID, a1 the client. Broadcasts name no client.
        2 -> station(a1)?.takeIf { isUnicast(a2) && a1 != a2 }?.let { Dot11.Link(it, a2, false, true, rssi = r.rssi, freqMhz = r.freq) }
        // Neither: peer to peer, a3 is the shared network id.
        0 -> station(a2)?.takeIf { isUnicast(a3) && a3 != a2 }?.let { Dot11.Link(it, a3, true, true, rssi = r.rssi, freqMhz = r.freq) }
        // Between access points. No client in it.
        else -> null
    }

    private fun beacon(b: ByteArray, body: Int, end: Int, bssid: String, beacon: Boolean, r: Radio): Dot11? {
        if (end < body + 12 || !isUnicast(bssid)) return null
        val caps = u16(b, body + 10)
        val ies = Ies(b, body + 12, end)
        val ssid = ies.ssid.orEmpty()
        return Dot11.Ap(
            bssid = bssid,
            ssid = ssid,
            hidden = ssid.isEmpty(),
            fromBeacon = beacon,
            channel = ies.channel ?: channelOf(r.freq),
            security = ies.security(privacy = caps and 0x10 != 0),
            vendorIes = ies.vendor,
            adhoc = caps and 0x02 != 0,
            rssi = r.rssi,
            freqMhz = r.freq,
        )
    }

    /** Information elements of a management frame. */
    private class Ies(b: ByteArray, start: Int, end: Int) {
        var ssid: String? = null
        var channel: Int? = null
        val vendor = ArrayList<VendorIeRecord>()
        private var rsn: ByteArray? = null
        private var wpa = false

        init {
            var i = start
            while (i + 2 <= end) {
                val id = u8(b, i)
                val len = u8(b, i + 1)
                val from = i + 2
                val to = from + len
                if (to > end) break
                when (id) {
                    0 -> if (ssid == null && len <= 32) ssid = cleanSsid(b.copyOfRange(from, to))
                    3 -> if (len >= 1) channel = u8(b, from)
                    61 -> if (len >= 1 && channel == null) channel = u8(b, from)
                    48 -> rsn = b.copyOfRange(from, to)
                    221 -> if (len >= 4) {
                        val oui = "%02X:%02X:%02X".format(b[from], b[from + 1], b[from + 2])
                        val type = u8(b, from + 3)
                        if (oui == "00:50:F2" && type == 1) wpa = true
                        if (vendor.size < 12) vendor += VendorIeRecord(oui, type, b.copyOfRange(from + 4, to).toHexUpper())
                    }
                }
                i = to
            }
        }

        fun security(privacy: Boolean): String {
            val akms = rsn?.let(::akmTypes)
            if (akms != null) {
                val three = akms.any { it in setOf(8, 9, 12, 13, 24, 25) }
                val two = akms.any { it in setOf(1, 2, 3, 4, 5, 6) }
                val enterprise = akms.any { it in setOf(1, 3, 5, 11, 12, 13) }
                return when {
                    18 in akms -> "Enhanced Open"
                    three && two -> "WPA2/WPA3"
                    three -> "WPA3"
                    else -> "WPA2"
                } + if (enterprise) " Enterprise" else ""
            }
            return if (wpa) "WPA" else if (privacy) "WEP" else "Open"
        }

        /** Key types in an RSN element: version, group cipher, pairwise list, then these. */
        private fun akmTypes(e: ByteArray): Set<Int>? {
            if (e.size < 8) return emptySet()
            var i = 6
            i += 2 + 4 * u16(e, i)
            if (i + 2 > e.size) return emptySet()
            val n = u16(e, i)
            i += 2
            return (0 until n).mapNotNull { k ->
                val at = i + 4 * k
                if (at + 4 <= e.size && u8(e, at) == 0 && u8(e, at + 1) == 0x0F && u8(e, at + 2) == 0xAC) u8(e, at + 3) else null
            }.toSet()
        }
    }

    /** Signal, frequency and flags from the radiotap header. Fields come in a fixed order, each aligned to its size. */
    private fun radiotap(b: ByteArray): Radio? {
        if (b.size < 8 || b[0].toInt() != 0) return null
        val len = u16(b, 2)
        if (len < 8 || len > b.size) return null
        val present = u32(b, 4)
        var i = 8
        var word = present
        while (word and 0x80000000L != 0L) {
            if (i + 4 > len) return null
            word = u32(b, i)
            i += 4
        }
        var rssi: Int? = null
        var freq = 0
        var flags = 0
        // bit -> (alignment, size)
        val layout = arrayOf(8 to 8, 1 to 1, 1 to 1, 2 to 4, 1 to 2, 1 to 1)
        for (bit in layout.indices) {
            if (present shr bit and 1L == 0L) continue
            val (align, size) = layout[bit]
            i = (i + align - 1) / align * align
            if (i + size > len) break
            when (bit) {
                1 -> flags = u8(b, i)
                3 -> freq = u16(b, i)
                5 -> rssi = b[i].toInt()
            }
            i += size
        }
        // 0 and -128 are drivers saying "not measured".
        return Radio(len, rssi?.takeIf { it in -127..-1 }, freq, fcs = flags and 0x10 != 0, bad = flags and 0x40 != 0)
    }

    private fun cleanSsid(raw: ByteArray): String {
        if (raw.all { it.toInt() == 0 }) return ""
        return raw.toString(Charsets.UTF_8).map { if (it.isISOControl()) '\uFFFD' else it }.joinToString("")
    }

    private fun station(mac: String): String? = mac.takeIf(::isUnicast)

    fun isUnicast(mac: String): Boolean = mac != "00:00:00:00:00:00" && mac.substring(0, 2).toInt(16) and 1 == 0

    fun channelOf(freq: Int): Int = when (freq) {
        2484 -> 14
        in 2412..2472 -> (freq - 2407) / 5
        in 5160..5895 -> (freq - 5000) / 5
        in 5955..7115 -> (freq - 5950) / 5
        else -> 0
    }

    fun bandOf(freq: Int): String = when (freq) {
        in 2400..2500 -> "2.4 GHz"
        in 5000..5900 -> "5 GHz"
        in 5925..7125 -> "6 GHz"
        else -> ""
    }

    private fun mac(b: ByteArray, at: Int): String =
        "%02X:%02X:%02X:%02X:%02X:%02X".format(b[at], b[at + 1], b[at + 2], b[at + 3], b[at + 4], b[at + 5])

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
    private fun u16(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8)
    private fun u32(b: ByteArray, i: Int) = u16(b, i).toLong() or (u16(b, i + 2).toLong() shl 16)
}
