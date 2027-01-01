package com.redonecollective.sitr.linux

import com.redonecollective.sitr.data.SdrSource
import com.redonecollective.sitr.domain.ReceiverSource
import com.redonecollective.sitr.domain.net.NetworkCheck
import com.redonecollective.sitr.domain.net.Wigle
import kotlinx.serialization.json.JsonPrimitive
import com.redonecollective.sitr.domain.sdr.SdrResults
import com.redonecollective.sitr.domain.sdr.SdrSweep
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.random.Random

/** Builds Wi-Fi and Bluetooth records byte for byte as the radio helper sends them. Used by the demo and the tests. */
object Frames {
    fun radiotap(freq: Int, rssi: Int): ByteArray =
        // Flags, rate, channel, antenna signal.
        byteArrayOf(0, 0, 15, 0, 0x2E, 0, 0, 0, 0, 2, freq.toByte(), (freq shr 8).toByte(), 0, 0, rssi.toByte())

    fun mac(s: String): ByteArray = s.split(':').map { it.toInt(16).toByte() }.toByteArray()

    private fun ie(id: Int, data: ByteArray) = byteArrayOf(id.toByte(), data.size.toByte()) + data

    private fun head(fc0: Int, fc1: Int, a1: String, a2: String, a3: String) = byteArrayOf(fc0.toByte(), fc1.toByte(), 0, 0) + mac(a1) + mac(a2) + mac(a3) + byteArrayOf(0, 0)

    /** [akms] are the key types: 2 is a WPA2 password, 8 is WPA3. Empty is an open network. */
    fun beacon(bssid: String, ssid: String, freq: Int, rssi: Int, akms: List<Int> = listOf(2), extra: ByteArray = ByteArray(0)): ByteArray {
        val rsn = if (akms.isEmpty()) ByteArray(0) else ie(
            48,
            byteArrayOf(1, 0, 0, 0x0F, 0xAC.toByte(), 4, 1, 0, 0, 0x0F, 0xAC.toByte(), 4, akms.size.toByte(), 0) +
                akms.flatMap { listOf(0, 0x0F, 0xAC.toByte(), it.toByte()) }.toByteArray() + byteArrayOf(0, 0),
        )
        return radiotap(freq, rssi) + head(0x80, 0, BROADCAST, bssid, bssid) + ByteArray(8) + byteArrayOf(100, 0, if (akms.isEmpty()) 1 else 0x11, 0) +
            ie(0, ssid.toByteArray()) + ie(3, byteArrayOf(Dot11Parser.channelOf(freq).toByte())) + rsn + extra
    }

    fun probe(station: String, ssid: String, freq: Int, rssi: Int) = radiotap(freq, rssi) + head(0x40, 0, BROADCAST, station, BROADCAST) + ie(0, ssid.toByteArray())

    fun toAp(station: String, bssid: String, freq: Int, rssi: Int) = radiotap(freq, rssi) + head(0x88, 1, bssid, station, bssid)
    fun fromAp(station: String, bssid: String, freq: Int, rssi: Int) = radiotap(freq, rssi) + head(0x88, 2, station, bssid, bssid)

    fun advert(mac: String, random: Boolean, rssi: Int, vararg fields: ByteArray): ByteArray =
        byteArrayOf(0x13, 0, if (random) 1 else 0) + mac(mac).reversedArray() + byteArrayOf(1, 0, 127, rssi.toByte()) + fields.fold(ByteArray(0)) { a, f -> a + (f.size.toByte()) + f }

    fun name(s: String) = byteArrayOf(0x09) + s.toByteArray()
    fun maker(id: Int, vararg data: Int) = byteArrayOf(0xFF.toByte(), id.toByte(), (id shr 8).toByte()) + data.map { it.toByte() }.toByteArray()
    fun services(vararg id: Int) = byteArrayOf(0x03) + id.flatMap { listOf(it.toByte(), (it shr 8).toByte()) }.toByteArray()

    const val BROADCAST = "FF:FF:FF:FF:FF:FF"
}

/** A made-up site, fed through the same path as real radios, for trying the app without hardware. */
class Demo(private val survey: () -> Survey) : RadioFeed {
    @Volatile override var state = RadioState()
        private set
    private var worker: Thread? = null
    @Volatile private var stop = false

    private class Net(val bssid: String, val ssid: String, val freq: Int, val room: Int, val outside: Int, val akms: List<Int> = listOf(2))
    private class Sta(val mac: String, val net: String?, val room: Int, val outside: Int?, val asks: List<String> = emptyList())
    private class Ble(val mac: String, val random: Boolean, val room: Int, val outside: Int?, val fields: List<ByteArray>)

    private val nets = listOf(
        Net("3C:62:F0:10:20:31", "Demo Office", 2462, -41, -68), Net("3C:62:F0:10:20:30", "Demo Office", 5220, -48, -80, listOf(2, 8)),
        Net("F0:09:0D:44:55:60", "Demo Office Guest", 2437, -57, -74), Net("84:70:D7:01:02:03", "Neighbor Cafe", 2437, -79, -62),
        Net("84:70:D7:01:02:04", "", 5785, -84, -70), Net("24:0A:C4:0A:0B:0C", "SETUP-0A0B", 2412, -52, -88, emptyList()),
    )
    private val clients = listOf(
        Sta("5C:B4:7E:00:11:01", nets[1].bssid, -44, null), Sta("74:DA:78:00:11:02", nets[0].bssid, -55, null), Sta("F6:E4:52:00:11:03", nets[1].bssid, -38, null),
        Sta("18:B4:30:00:11:04", nets[1].bssid, -51, null), Sta("3C:5C:C4:00:11:05", nets[0].bssid, -60, null), Sta("24:0A:C4:00:11:06", nets[0].bssid, -49, null),
        Sta("52:C6:9C:00:11:07", nets[2].bssid, -62, -75), Sta("D8:28:C9:00:11:08", nets[0].bssid, -64, null), Sta("28:DE:1C:00:11:09", nets[3].bssid, -83, -66),
        Sta("16:1A:57:00:11:0A", null, -35, null), Sta("7A:90:55:00:11:0B", null, -58, -60, listOf("Demo Office")),
        Sta("30:52:CB:00:11:0C", null, -61, null, listOf("Demo Office", "HomeNet-5G")), Sta("62:DD:76:00:11:0D", null, -72, -64, listOf("Airport Free WiFi")),
        Sta("B2:8B:07:00:11:0E", null, -80, -70),
    )
    private val adverts = listOf(
        Ble("E9:6B:9D:00:22:01", true, -58, null, listOf(Frames.services(0xFEED))),
        Ble("F1:72:D1:00:22:02", true, -88, -70, listOf(Frames.maker(0x4C, 0x12, 0x19, *IntArray(25) { it }))),
        Ble("5A:11:22:00:22:03", true, -47, null, listOf(Frames.maker(0x4C, 0x10, 5, 1, 0x18, 0, 0, 0))),
        Ble("6B:11:22:00:22:04", true, -66, -71, listOf(Frames.maker(0x4C, 0x10, 5, 1, 0x18, 0, 0, 0))),
        Ble("74:DA:78:00:11:03", false, -63, null, listOf(Frames.name("HP LaserJet Demo"))),
        Ble("C8:A6:EF:00:22:06", false, -70, null, listOf(Frames.name("[TV] Demo Lobby"), Frames.maker(0x75, 0x42, 4))),
    )

    override fun start(wifi: String?, bt: Int?) {
        if (worker?.isAlive == true) return
        stop = false
        state = RadioState(running = true, wifi = wifi != null, bt = bt != null, freqs = nets.map { it.freq }.distinct().sorted())
        worker = Thread({
            val rnd = Random(7)
            var tick = 0
            while (!stop) {
                step(tick++, rnd, System.currentTimeMillis(), wifi != null, bt != null)
                if (!state.locked) state = state.copy(freqMhz = state.freqs[tick % state.freqs.size], wifiQuietSec = 0, btQuietSec = 0)
                Thread.sleep(250)
            }
            state = RadioState()
        }, "demo").apply { isDaemon = true; start() }
    }

    fun step(tick: Int, rnd: Random, now: Long, wifi: Boolean = true, bt: Boolean = true) {
        val s = survey()
        val out = s.phase == Phase.BASELINE
        fun near(v: Int) = v + rnd.nextInt(-3, 4)
        if (wifi) {
            for (n in nets) hear(s, Frames.beacon(n.bssid, n.ssid, n.freq, near(if (out) n.outside else n.room), n.akms), now)
            for ((i, c) in clients.withIndex()) {
                val level = near((if (out) c.outside else c.room) ?: continue)
                if ((tick + i) % 4 != 0) continue
                val net = nets.firstOrNull { it.bssid == c.net }
                if (net != null) {
                    hear(s, Frames.toAp(c.mac, net.bssid, net.freq, level), now)
                    hear(s, Frames.fromAp(c.mac, net.bssid, net.freq, near(net.room)), now)
                } else if (c.asks.isEmpty()) hear(s, Frames.probe(c.mac, "", 2437, level), now)
                else hear(s, Frames.probe(c.mac, c.asks[tick / 4 % c.asks.size], 2437, level), now)
            }
        }
        if (bt) for (b in adverts) {
            val level = (if (out) b.outside else b.room) ?: continue
            BleAdvert.parse(Frames.advert(b.mac, b.random, near(level), *b.fields.toTypedArray()), now)?.let { s.onBle(it, now) }
        }
    }

    private fun hear(s: Survey, frame: ByteArray, now: Long) {
        Dot11Parser.parse(frame)?.let { s.onWifi(it, now) }
    }

    /** One made-up spectrum pass. */
    fun spectrum(now: Long) {
        val s = survey()
        val floor = -48f
        val town = listOf(97_100_000L to 34f, 162_550_000L to 18f, 460_225_000L to 15f, 751_000_000L to 22f, 881_500_000L to 24f)
        val room = listOf(433_920_000L to 31f, 418_000_000L to 27f)
        val outside = s.phase == Phase.BASELINE
        val peaks = (town + if (outside) emptyList() else room).map { (hz, snr) -> SdrSweep.Peak(hz, floor + snr, floor, 14_000) }
        val chart = MutableList(720) { floor - 2 + (it * 7919 % 13) / 4f }
        for (p in peaks) chart[((p.hz - 24_000_000L) * 719 / 1_742_000_000L).toInt()] = p.db
        s.editSdr { all ->
            val r = ReceiverSource.SDR_24M_1_7G
            val old = all.of(r)
            all.with(
                r,
                if (outside) old.copy(baseline = SdrSweep.merge(old.baseline.orEmpty(), peaks, now), tuner = "R820T")
                else old.copy(raw = SdrSweep.merge(old.raw, peaks, now), sweeps = old.sweeps + 1, spectrum = chart, lowHz = 24_000_000L, highHz = 1_766_000_000L, tuner = "R820T"),
            )
        }
    }

    override fun stop() {
        stop = true
        worker?.join(2_000)
        worker = null
    }

    override fun lock(freq: Int?) {
        state = state.copy(locked = freq != null, freqMhz = freq ?: state.freqMhz)
    }

    companion object {
        val CLIENT_NETWORKS = listOf("Demo Office", "Demo Office Guest")
        val NETWORK = JoinedNetwork("demo1", wifi = true, ssid = "Demo Office", ip = "192.168.50.23", prefix = 24, gateway = "192.168.50.1", mac = "5C:B4:7E:00:33:01")

        /** Made-up lookup results, at sea so that no real address is shown. Read by the same code as WiGLE's own answers. */
        fun wigle(q: Wigle.Query): Wigle.Found {
            fun row(lat: Double, road: String, first: String, last: String, mac: String) =
                """{"trilat":$lat,"trilong":-140.0,"ssid":${JsonPrimitive(q.text)},"netid":"$mac","road":"$road","city":"Demo City","firsttime":"$first","lasttime":"$last"}"""
            val rows = when (q.text) {
                "HomeNet-5G" -> listOf(row(45.0, "Made-up Street", "2024-03-02", "2026-09-14", "02:00:00:00:00:01"))
                "Demo Office" -> listOf(row(45.1, "Example Avenue", "2023-06-11", "2026-10-02", "02:00:00:00:00:02"), row(45.3, "Sample Road", "2022-01-20", "2022-08-05", "02:00:00:00:00:03"))
                "Airport Free WiFi" -> (1..60).map { row(40 + it / 10.0, "Terminal $it", "2021-05-01", "2026-07-${10 + it % 20}", "02:00:00:00:01:%02X".format(it)) }
                "24:0A:C4:0A:0B:0C" -> return Wigle.parse(
                    q, """{"success":true,"results":[{"locationData":[{"latitude":45.0,"longitude":-140.0,"time":"2025-02-03"},{"latitude":45.6,"longitude":-140.0,"time":"2026-08-19"}]}]}""",
                )
                else -> emptyList()
            }
            return Wigle.parse(q, """{"success":true,"totalResults":${rows.size},"results":[${rows.joinToString(",")}]}""")
        }

        /** A made-up scan of the made-up client network. */
        fun lan(now: Long): LanScan {
            fun h(n: Int, mac: String, name: String = "", ports: Set<Int> = emptySet(), rtsp: String = "", onvif: String = "") = LanScanner.host(
                NetworkCheck.Host(
                    "192.168.50.$n", ports, rtspServer = rtsp, isGateway = n == 1,
                    onvif = if (onvif.isEmpty()) null else NetworkCheck.OnvifReply(emptyList(), listOf("onvif://www.onvif.org/name/$onvif")),
                ), mac, name,
            )
            return LanScan(
                NETWORK.label, NETWORK.wifi, NETWORK.iface, NETWORK.ip, NETWORK.prefix, NETWORK.gateway, NETWORK.mac, now, 14,
                LanScanner.rank(
                    listOf(
                        h(1, "3C:62:F0:10:20:2F", ports = setOf(80, 443)), h(12, "5C:B4:7E:00:11:01", "front-desk"), h(14, "74:DA:78:00:11:02", "HP-LASERJET", setOf(80, 443)),
                        h(17, "F6:E4:52:00:11:03"), h(20, "18:B4:30:00:11:04"), h(31, "24:0A:C4:00:11:06"), h(44, "3C:5C:C4:00:44:10", ports = setOf(80, 554), rtsp = "RTSP", onvif = "Demo%20Camera"),
                    ),
                ),
            )
        }
    }
}

/**
 * A made-up receiver. It answers to tuning and gain like a real one, so locating in the demo goes through the real
 * path. [walk] is how much nearer the room's transmitters are at a given second, in dB.
 */
class DemoReceiver(private val realTime: Boolean = true, private val walk: (Double) -> Double = { 14 * kotlin.math.sin(2 * PI * it / 40) }) : SdrSource {
    private class Tx(val hz: Long, val db: Double, val room: Boolean, val swing: Double, val burst: Boolean = false)

    override val name = "Demo receiver"
    override val connected = true
    private val on = listOf(
        Tx(97_100_000L, -52.0, false, 60_000.0), Tx(97_900_000L, -66.0, false, 60_000.0), Tx(162_550_000L, -72.0, false, 4_000.0), Tx(460_225_000L, -74.0, false, 4_000.0),
        Tx(751_000_000L, -66.0, false, 40_000.0), Tx(881_500_000L, -64.0, false, 40_000.0), Tx(418_000_000L, -63.0, true, 5_000.0), Tx(433_920_000L, -58.0, true, 5_000.0),
        Tx(434_420_000L, -70.0, true, 1_000.0, burst = true),
    )
    private val noise = FloatArray(1 shl 16).also { a -> java.util.Random(5).let { r -> for (i in a.indices) a[i] = r.nextGaussian().toFloat() } }
    private val phase = DoubleArray(on.size)
    private var rate = 2_400_000
    private var center = 100_000_000L
    private var gain = 0.0
    private var at = 0L
    private var seconds = 0.0
    private var due = 0L

    override fun setSampleRate(rate: Int) { this.rate = rate }
    override fun setFrequency(hz: Long) { center = hz }
    override fun setGain(auto: Boolean, tenthDb: Int) { gain = tenthDb / 10.0 }
    override fun skip(bytes: Int, scratch: ByteArray) { seconds += bytes / 2.0 / rate }
    override fun close() {}

    override fun readFully(buf: ByteArray, len: Int) {
        val n = len / 2
        val re = FloatArray(n)
        val im = FloatArray(n)
        // What the receiver adds itself, before and after its amplifier.
        val hiss = (10.0.pow((gain - 85) / 20) + 0.004).toFloat()
        val from = (at * 7919 % noise.size).toInt()
        for (i in 0 until n) {
            re[i] = noise[(from + i) and 0xFFFF] * hiss + 0.01f
            im[i] = noise[(from + i * 3 + 9_001) and 0xFFFF] * hiss + 0.01f
        }
        on.forEachIndexed { k, t ->
            if (kotlin.math.abs(t.hz - center) > rate / 2) return@forEachIndexed
            if (t.burst && (seconds * 10).toInt() % 7 != 0) return@forEachIndexed
            val amp = 10.0.pow((t.db + gain + if (t.room) walk(seconds) else 0.0) / 20)
            for (i in 0 until n) {
                val voice = kotlin.math.sin(2 * PI * 700 * (seconds + i.toDouble() / rate))
                phase[k] = (phase[k] + (t.hz - center + t.swing * voice) / rate) % 1.0
                re[i] += (amp * kotlin.math.cos(2 * PI * phase[k])).toFloat()
                im[i] += (amp * kotlin.math.sin(2 * PI * phase[k])).toFloat()
            }
        }
        for (i in 0 until n) {
            buf[2 * i] = (127.5f + 127.5f * re[i]).roundToInt().coerceIn(0, 255).toByte()
            buf[2 * i + 1] = (127.5f + 127.5f * im[i]).roundToInt().coerceIn(0, 255).toByte()
        }
        at++
        seconds += n.toDouble() / rate
        if (realTime) {
            val now = System.nanoTime()
            due = maxOf(due, now - 200_000_000L) + n * 1_000_000_000L / rate
            if (due > now) Thread.sleep((due - now) / 1_000_000)
        }
    }
}
