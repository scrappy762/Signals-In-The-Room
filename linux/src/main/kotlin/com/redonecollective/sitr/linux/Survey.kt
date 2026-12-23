package com.redonecollective.sitr.linux

import com.redonecollective.sitr.data.DeviceStore
import com.redonecollective.sitr.domain.DefaultCatalog
import com.redonecollective.sitr.domain.DeviceExplain
import com.redonecollective.sitr.domain.Fleet
import com.redonecollective.sitr.domain.MacUtil
import com.redonecollective.sitr.domain.Observation
import com.redonecollective.sitr.domain.OuiLookup
import com.redonecollective.sitr.domain.RadioDb
import com.redonecollective.sitr.domain.RadioFacts
import com.redonecollective.sitr.domain.RadioKind
import com.redonecollective.sitr.domain.Rssi
import com.redonecollective.sitr.domain.sdr.SdrResults

/**
 * Folds everything heard into one job. Signatures, vendors and Bluetooth decoding come from the code shared
 * with the Android app. All calls are made under one lock, held by this object.
 */
class Survey(job: Job) {
    private val fleets: List<Fleet> = CATALOG
    private val airStore = DeviceStore()
    /** Clients get their own store, so one is never taken for an access point. */
    private val clientStore = DeviceStore()

    private val aps = LinkedHashMap(job.aps)
    private val stations = LinkedHashMap(job.stations)
    private val ble = LinkedHashMap(job.ble)
    private var base = job
    private val pendingAir = ArrayList<Observation>()
    private val pendingClients = ArrayList<Observation>()

    var phase: Phase = Phase.ROOM

    @Synchronized
    fun job(): Job = base.copy(aps = LinkedHashMap(aps), stations = LinkedHashMap(stations), ble = LinkedHashMap(ble))

    /** Changes everything but the device lists, which only grow from captures. */
    @Synchronized
    fun edit(change: (Job) -> Job) {
        base = change(base)
    }

    @Synchronized
    fun editSdr(change: (SdrResults) -> SdrResults) {
        base = base.copy(sdr = change(base.sdr))
    }

    @Synchronized
    fun onWifi(frame: Dot11, now: Long) {
        when (frame) {
            is Dot11.Ap -> onAp(frame, now)
            is Dot11.Probe -> station(frame.station, frame.rssi, frame.freqMhz, now) { s ->
                val name = frame.ssid
                if (name == null) s.copy(wildcards = s.wildcards + 1)
                else if (name in s.probes || s.probes.size < MAX_PROBES) s.copy(probes = s.probes + (name to (s.probes[name] ?: 0) + 1))
                else s
            }
            is Dot11.Link -> onLink(frame, now)
        }
    }

    private fun onAp(f: Dot11.Ap, now: Long) {
        // An ad-hoc member can look like a client first.
        stations[f.bssid]?.takeIf { it.links.isEmpty() && it.probes.isEmpty() }?.let { stations.remove(f.bssid) }
        val old = aps[f.bssid] ?: ApRecord(f.bssid, vendor = OuiLookup.vendor(f.bssid), random = MacUtil.isRandomized(f.bssid), firstSeen = now)
        aps[f.bssid] = old.copy(
            ssid = f.ssid.ifEmpty { old.ssid },
            hidden = if (f.fromBeacon) f.hidden else old.hidden,
            channel = f.channel.takeIf { it > 0 } ?: old.channel,
            freqMhz = f.freqMhz.takeIf { it > 0 && Dot11Parser.channelOf(it) == f.channel } ?: old.freqMhz.takeIf { it > 0 } ?: f.freqMhz,
            security = f.security,
            adhoc = f.adhoc,
            levels = old.levels.with(phase, f.rssi),
            rssi = f.rssi ?: old.rssi,
            lastSeen = now,
            beacons = old.beacons + if (f.fromBeacon) 1 else 0,
            history = old.history.plusSample(now, f.rssi),
            phases = old.phases + phase,
            zones = zones(old.zones),
        )
        if (pendingAir.none { it.kind == RadioKind.WIFI && it.mac == f.bssid }) {
            pendingAir += Observation(
                kind = RadioKind.WIFI, mac = f.bssid, name = f.ssid, rssi = f.rssi ?: 127, channel = f.channel, frequencyMhz = f.freqMhz,
                hiddenSsid = f.hidden, serviceUuids = emptyList(), manufacturerId = null, manufacturerDataHex = "", rawHex = "",
                extras = "", at = now, vendorIeOuis = f.vendorIes.map { it.oui }.distinct(),
                facts = RadioFacts(security = f.security, vendorIes = f.vendorIes),
            )
        }
    }

    private fun onLink(f: Dot11.Link, now: Long) {
        // Repeaters and mesh units talk to each other. They are listed as access points already.
        if (f.station in aps && !f.joined) return
        // A name only appears in a hidden network's traffic when a client joins it.
        if (f.ssid != null) aps[f.bssid]?.takeIf { it.ssid.isEmpty() }?.let { aps[f.bssid] = it.copy(ssid = f.ssid) }
        // Traffic proves an access point is there even when its beacon was never caught.
        if (f.joined && f.bssid !in aps) {
            aps[f.bssid] = ApRecord(
                f.bssid, vendor = OuiLookup.vendor(f.bssid), random = MacUtil.isRandomized(f.bssid), channel = Dot11Parser.channelOf(f.freqMhz),
                freqMhz = f.freqMhz, firstSeen = now, lastSeen = now, phases = setOf(phase), zones = zones(emptySet()),
            )
        }
        if (f.joined && !f.fromStation) {
            aps[f.bssid]?.let { aps[f.bssid] = it.copy(levels = it.levels.with(phase, f.rssi), rssi = f.rssi ?: it.rssi, lastSeen = now) }
        }
        station(f.station, f.rssi.takeIf { f.fromStation }, f.freqMhz, now) { s ->
            if (!f.joined) {
                if (f.ssid != null && (f.ssid in s.probes || s.probes.size < MAX_PROBES)) s.copy(probes = s.probes + (f.ssid to (s.probes[f.ssid] ?: 0) + 1)) else s
            } else {
                s.copy(bssid = f.bssid, links = s.links + (f.bssid to (s.links[f.bssid] ?: 0) + 1))
            }
        }
    }

    private fun station(mac: String, rssi: Int?, freq: Int, now: Long, change: (StationRecord) -> StationRecord) {
        val known = stations[mac]
        val old = known ?: StationRecord(mac, vendor = OuiLookup.vendor(mac), random = MacUtil.isRandomized(mac), firstSeen = now)
        stations[mac] = change(old).copy(
            levels = old.levels.with(phase, rssi),
            rssi = rssi ?: old.rssi,
            freqMhz = freq.takeIf { it > 0 } ?: old.freqMhz,
            lastSeen = now,
            frames = old.frames + 1,
            history = old.history.plusSample(now, rssi),
            phases = old.phases + phase,
            zones = zones(old.zones),
        )
        if (known == null) {
            pendingClients += Observation(
                kind = RadioKind.WIFI, mac = mac, name = "", rssi = rssi ?: 127, channel = 0, frequencyMhz = freq, hiddenSsid = false,
                serviceUuids = emptyList(), manufacturerId = null, manufacturerDataHex = "", rawHex = "", extras = "", at = now,
            )
        }
    }

    @Synchronized
    fun onBle(o: Observation, now: Long) {
        val rssi = o.rssi.takeIf { it != 127 && Rssi.measured(it) }
        val old = ble[o.mac] ?: BleRecord(o.mac, firstSeen = now)
        val findMy = o.facts.mfgRecords.firstOrNull { it.companyId == APPLE }?.dataHex
        ble[o.mac] = old.copy(
            name = o.name.ifBlank { old.name },
            random = o.facts.addressType == "Random",
            separated = when {
                findMy == null -> old.separated
                findMy.startsWith("1219") -> true
                findMy.startsWith("1202") -> false
                else -> old.separated
            },
            vendor = old.vendor ?: vendorOf(o),
            levels = old.levels.with(phase, rssi),
            rssi = rssi ?: old.rssi,
            lastSeen = now,
            adverts = old.adverts + 1,
            history = old.history.plusSample(now, rssi),
            phases = old.phases + phase,
            zones = zones(old.zones),
        )
        if (pendingAir.size < MAX_PENDING) pendingAir += o
    }

    /** A random address has no maker, so the company in the advertisement is used instead. */
    private fun vendorOf(o: Observation): String? =
        (if (o.facts.addressType == "Random") null else OuiLookup.vendor(o.mac)) ?: o.manufacturerId?.let { RadioDb.company(it) }

    /** Runs what was heard since the last call through the signature matcher. Called about once a second. */
    @Synchronized
    fun match() {
        if (pendingAir.isNotEmpty()) {
            val rows = airStore.ingestBatch(pendingAir, fleets, 30).associateBy { it.key }
            pendingAir.clear()
            for (s in rows.values) {
                val names = names(s.fleetIds)
                if (s.kind == RadioKind.WIFI) {
                    aps[s.mac]?.let { aps[s.mac] = it.copy(signatures = s.fleetIds.toList()) }
                } else {
                    ble[s.mac]?.let {
                        val guess = DeviceExplain.guess(s, names)
                        ble[s.mac] = it.copy(signatures = s.fleetIds.toList(), type = if (guess.generic) names.firstOrNull().orEmpty() else guess.bare.removePrefix("a ").removePrefix("an ").let { t -> if (t.startsWith("iP")) t else t.replaceFirstChar(Char::uppercase) })
                    }
                }
            }
        }
        if (pendingClients.isNotEmpty()) {
            for (s in clientStore.ingestBatch(pendingClients, fleets, 30)) {
                stations[s.mac]?.let { stations[s.mac] = it.copy(signatures = s.fleetIds.toList()) }
            }
            pendingClients.clear()
        }
    }

    private fun zones(old: Set<String>): Set<String> = base.zone.takeIf { it.isNotBlank() && phase == Phase.ROOM && it !in old }?.let { old + it } ?: old

    companion object {
        private const val APPLE = 0x004C
        private const val MAX_PROBES = 40
        private const val MAX_PENDING = 4000
        private const val SAMPLE_MS = 3_000L
        private const val MAX_SAMPLES = 400

        val CATALOG: List<Fleet> = DefaultCatalog.fleets()
        private val BY_ID = CATALOG.associateBy { it.id }

        fun fleet(id: String): Fleet? = BY_ID[id]
        fun names(ids: Collection<String>): List<String> = ids.mapNotNull { BY_ID[it]?.name }

        /** Keeps the strongest reading per few seconds. A long session is thinned evenly, not cut off. */
        fun List<Sample>.plusSample(now: Long, rssi: Int?): List<Sample> {
            if (rssi == null) return this
            val last = lastOrNull()
            if (last != null && now - last.at < SAMPLE_MS) return if (rssi > last.rssi) dropLast(1) + last.copy(rssi = rssi) else this
            val next = this + Sample(now, rssi)
            return if (next.size > MAX_SAMPLES) next.filterIndexed { i, _ -> i % 2 == 0 || i == next.lastIndex } else next
        }
    }
}
