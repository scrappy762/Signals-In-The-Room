package com.redonecollective.sitr.domain

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RotationMatchTest {
    private val phoneA = "41:00:00:00:00:01"
    private val phoneB = "52:00:00:00:00:02"
    private val phoneC = "63:00:00:00:00:03"
    private val minute = 60_000L

    /** One radio on the air from [from] to [to], heard every 5 s, level swinging by [swing] dB. */
    private data class Air(
        val mac: String,
        val from: Long,
        val to: Long,
        val rssi: Int = -60,
        val swing: Int = 4,
        val company: Int? = 0x004C,
        val data: String = "1005",
        val name: String = "",
        val kind: RadioKind = RadioKind.BLE,
        val random: Boolean = true,
        /** Level change from [shiftAt] on, for a phone that was picked up. */
        val shiftAt: Long = Long.MAX_VALUE,
        val shift: Int = 0,
    ) {
        val key get() = "$kind:$mac"
    }

    private fun play(until: Long, vararg air: Air, tracker: RotationTracker = RotationTracker()): RotationTracker {
        var t = 0L
        while (t <= until) {
            for (a in air) {
                if (t < a.from || t > a.to) continue
                val n = ((t - a.from) / 5_000L).toInt()
                val wobble = if (n % 2 == 0) a.swing else -a.swing
                val level = a.rssi + wobble + if (t >= a.shiftAt) a.shift else 0
                tracker.hear(sighting(a, t, n + 1, level))
            }
            tracker.match(t)
            t += 5_000L
        }
        return tracker
    }

    @Test
    fun oneRotationInAQuietRoomIsMatchedWithHighConfidence() {
        val t = play(
            20 * minute,
            Air(phoneA, 0L, 15 * minute),
            Air(phoneB, 15 * minute + 5_000L, 20 * minute, rssi = -61),
        )
        val link = t.links.single()
        assertEquals("BLE:$phoneA", link.fromKey)
        assertEquals("BLE:$phoneB", link.toKey)
        assertEquals(RotationConfidence.HIGH, link.confidence)
        assertEquals(5_000L, link.gapMs)
        assertTrue(link.why(), link.why().contains("same manufacturer data"))
    }

    @Test
    fun fortyFiveMinutesOfRotationsBecomeOneChain() {
        val t = play(
            50 * minute,
            Air(phoneA, 0L, 15 * minute),
            Air(phoneB, 15 * minute + 5_000L, 30 * minute),
            Air(phoneC, 30 * minute + 5_000L, 50 * minute),
        )
        val chain = Rotations.chains(t.links).single()
        assertEquals(listOf("BLE:$phoneB", "BLE:$phoneC"), chain.map { it.toKey })
        assertEquals(listOf("BLE:$phoneB", "BLE:$phoneA"), Rotations.earlier(t.links, "BLE:$phoneC"))
    }

    @Test
    fun aFarLevelOrADifferentMakerIsNotMatched() {
        val old = Air(phoneA, 0L, 15 * minute)
        val from = 15 * minute + 5_000L
        assertTrue(play(20 * minute, old, Air(phoneB, from, 20 * minute, rssi = -85)).links.isEmpty())
        assertTrue(play(20 * minute, old, Air(phoneB, from, 20 * minute, company = 0x0075)).links.isEmpty())
        assertTrue(play(20 * minute, old, Air(phoneB, from, 20 * minute, company = null)).links.isEmpty())
    }

    @Test
    fun differentNamesAreNotMatched() {
        val t = play(
            20 * minute,
            Air(phoneA, 0L, 15 * minute, name = "Watch"),
            Air(phoneB, 15 * minute + 5_000L, 20 * minute, name = "Buds"),
        )
        assertTrue(t.links.isEmpty())
    }

    @Test
    fun anAddressStillOnTheAirIsNotMatched() {
        val t = play(
            20 * minute,
            Air(phoneA, 0L, 20 * minute),
            Air(phoneB, 15 * minute, 20 * minute),
        )
        assertTrue(t.links.isEmpty())
    }

    @Test
    fun aLateNewcomerIsNotMatched() {
        val t = play(
            22 * minute,
            Air(phoneA, 0L, 15 * minute),
            Air(phoneB, 17 * minute, 22 * minute),
        )
        assertTrue(t.links.isEmpty())
    }

    @Test
    fun twoAlikePhonesChangingTogetherAreLeftUnclear() {
        val t = play(
            20 * minute,
            Air(phoneA, 0L, 15 * minute),
            Air("44:00:00:00:00:04", 0L, 15 * minute),
            Air(phoneB, 15 * minute + 5_000L, 20 * minute),
            Air(phoneC, 15 * minute + 5_000L, 20 * minute),
        )
        assertTrue(t.links.isNotEmpty())
        assertTrue(t.links.all { it.confidence == RotationConfidence.LOW && it.rivals > 0 })
        assertTrue(Rotations.chains(t.links).isEmpty())
        assertTrue(Rotations.earlier(t.links, "BLE:$phoneB").isEmpty())
    }

    @Test
    fun levelTellsTwoAlikePhonesApart() {
        val t = play(
            20 * minute,
            Air(phoneA, 0L, 15 * minute, rssi = -50),
            Air("44:00:00:00:00:04", 0L, 15 * minute, rssi = -80),
            Air(phoneB, 15 * minute + 5_000L, 20 * minute, rssi = -80),
            Air(phoneC, 15 * minute + 5_000L, 20 * minute, rssi = -50),
        )
        assertEquals(
            setOf("BLE:$phoneA" to "BLE:$phoneC", "BLE:44:00:00:00:00:04" to "BLE:$phoneB"),
            t.links.filter { it.likely }.map { it.fromKey to it.toKey }.toSet(),
        )
    }

    @Test
    fun aMatchIsTakenBackWhenTheOldAddressReturns() {
        val a = Air(phoneA, 0L, 15 * minute)
        val b = Air(phoneB, 15 * minute + 5_000L, 20 * minute)
        val t = play(20 * minute, a, b)
        assertEquals(1, t.links.size)
        t.hear(sighting(a, 21 * minute, 400, -60))
        assertTrue(t.links.isEmpty())
    }

    @Test
    fun aMovedPhoneDoesNotUseSignalLevel() {
        val change = 15 * minute
        val wifi = (1..4).map {
            Air("00:11:22:33:44:0$it", 0L, 20 * minute, kind = RadioKind.WIFI, random = false, company = null, shiftAt = change, shift = -15)
        }
        val plain = play(20 * minute, Air(phoneA, 0L, change), Air(phoneB, change + 5_000L, 20 * minute), *wifi.toTypedArray())
        assertTrue(plain.links.isEmpty())
        val data = "0123456789ABCDEF"
        val named = play(
            20 * minute,
            Air(phoneA, 0L, change, name = "Watch", data = data),
            Air(phoneB, change + 5_000L, 20 * minute, name = "Watch", data = data, rssi = -75),
            *wifi.toTypedArray(),
        )
        val link = named.links.single()
        assertTrue(link.moved)
        assertEquals(RotationConfidence.MEDIUM, link.confidence)
    }

    @Test
    fun fixedAddressesAndRadiosAlreadyInTheSweepAreNotNew() {
        val from = 15 * minute + 5_000L
        val fixed = play(
            20 * minute,
            Air("00:11:22:33:44:01", 0L, 15 * minute, random = false),
            Air("00:11:22:33:44:02", from, 20 * minute, random = false),
        )
        assertTrue(fixed.links.isEmpty())
        val resumed = play(
            20 * minute,
            Air(phoneA, 0L, 15 * minute),
            Air(phoneB, from, 20 * minute),
            tracker = RotationTracker(known = listOf("BLE:$phoneA", "BLE:$phoneB")),
        )
        assertTrue(resumed.links.isEmpty())
    }

    @Test
    fun marksAndNotesComeFromTheNearestLikelyAddress() {
        val links = listOf(
            link("BLE:$phoneA", "BLE:$phoneB", 1L),
            link("BLE:$phoneB", "BLE:$phoneC", 2L, RotationConfidence.MEDIUM),
        )
        assertEquals("BLE:$phoneA", Rotations.friendlyFrom(links, "BLE:$phoneC") { it == "BLE:$phoneA" })
        assertEquals("BLE:$phoneA" to "Lobby phone", Rotations.noteFrom(links, "BLE:$phoneC") { if (it == "BLE:$phoneA") "Lobby phone" else null })
        assertEquals(RotationConfidence.MEDIUM, Rotations.weakest(links))
        val unclear = listOf(link("BLE:$phoneA", "BLE:$phoneB", 1L, RotationConfidence.LOW))
        assertNull(Rotations.friendlyFrom(unclear, "BLE:$phoneB") { true })
    }

    @Test
    fun onlyAStationarySweepMatchesAndItSavesTheResult() {
        fun sweep(stationary: Boolean): SitFile {
            val s = SitSession.start("room", 0L, emptyList(), emptyList(), emptySet(), emptySet(), stationary = stationary)
            s.setFriendly("BLE:$phoneA", true)
            s.setNote("BLE:$phoneA", "Lobby phone")
            s.setFriendly("BLE:never-heard", true)
            for (a in listOf(Air(phoneA, 0L, 15 * minute), Air(phoneB, 15 * minute + 5_000L, 20 * minute))) {
                var t = a.from
                while (t <= a.to) {
                    s.ingest(sighting(a, t, ((t - a.from) / 5_000L).toInt() + 1, -60), emptyList(), emptySet(), emptySet())
                    s.matchRotations(t)
                    t += 5_000L
                }
            }
            return s.end(20 * minute, emptyList())
        }
        assertTrue(sweep(stationary = false).rotations.isEmpty())
        val saved = Json.decodeFromString<SitFile>(Json.encodeToString(sweep(stationary = true)))
        assertEquals("BLE:$phoneB", saved.rotations.single().toKey)
        assertEquals(setOf("BLE:$phoneA"), saved.friendly)
        assertEquals(mapOf("BLE:$phoneA" to "Lobby phone"), saved.notes)
        assertEquals(2, saved.radios.size)

        val devices = saved.radios.map { it.toSighting() }
        val body = Rotations.reportBody(saved.rotations, devices, friendlyKeys = saved.friendly, notes = saved.notes)
        assertNotNull(body)
        assertTrue(body!!.contains("$phoneA → $phoneB"))
        assertTrue(body.contains("likely friendly"))
        assertFalse(body.contains("Lobby phone"))
        val unmarked = Rotations.reportBody(saved.rotations, devices, notes = saved.notes)
        assertTrue(unmarked!!.contains("Note: Lobby phone"))
        assertNull(Rotations.reportBody(emptyList(), devices))
        val report = DebriefReport.build(
            devices, emptyList(), AppSettings(), emptyList(), now = 20 * minute,
            window = DebriefWindow(0L, 20 * minute, "room"), rotations = saved.rotations,
        )
        assertTrue(report.uppercase().contains("BLUETOOTH ADDRESS CHANGES"))
    }

    @Test
    fun aSweepSavedBeforeThisStillOpens() {
        val old = """{"summary":{"id":"a","name":"old","startAt":1,"endAt":2}}"""
        val file = Json.decodeFromString<SitFile>(old)
        assertFalse(file.summary.stationary)
        assertTrue(file.rotations.isEmpty() && file.friendly.isEmpty() && file.notes.isEmpty())
    }

    private fun link(from: String, to: String, at: Long, confidence: RotationConfidence = RotationConfidence.HIGH) =
        RotationLink(fromKey = from, toKey = to, at = at, gapMs = 1_000L, confidence = confidence)

    private fun sighting(a: Air, at: Long, hits: Int, rssi: Int) = Sighting(
        key = a.key,
        kind = a.kind,
        mac = a.mac,
        name = a.name,
        rssi = rssi,
        rssiMin = rssi,
        rssiMax = rssi,
        channel = 0,
        frequencyMhz = 0,
        vendor = if (a.random) null else "Maker",
        randomized = false,
        hiddenSsid = false,
        serviceUuids = emptyList(),
        manufacturerId = a.company,
        manufacturerDataHex = if (a.company != null) a.data else "",
        rawHex = "",
        extras = "",
        firstSeen = a.from,
        lastSeen = at,
        hitCount = hits,
        fleetIds = emptySet(),
        rssiHistory = emptyList(),
        presence = emptyList(),
        facts = RadioFacts(
            addressType = if (a.random) "Random" else "Public",
            mfgRecords = a.company?.let { listOf(MfgRecord(it, a.data)) }.orEmpty(),
        ),
    )
}
