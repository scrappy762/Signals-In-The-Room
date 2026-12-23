package com.redonecollective.sitr.domain

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToInt

/** How sure a match is. [LOW] means more than one device fits, so it never carries a mark or a note. */
@Serializable
enum class RotationConfidence(val label: String) {
    HIGH("High"),
    MEDIUM("Medium"),
    LOW("Low"),
}

/** One Bluetooth address that went silent, and the new address that is likely the same device. */
@Serializable
data class RotationLink(
    val fromKey: String,
    val toKey: String,
    /** When the new address was first heard. */
    val at: Long,
    /** Silence between the two addresses. */
    val gapMs: Long,
    /** Average level of the old address before the change, and of the new one after it. */
    val beforeDbm: Int? = null,
    val afterDbm: Int? = null,
    val confidence: RotationConfidence,
    /** Other addresses that fit about as well. */
    val rivals: Int = 0,
    /** Every radio in the room changed level at the same time, so level was not used. */
    val moved: Boolean = false,
    /** What the two broadcasts have in common. */
    val clues: List<String> = emptyList(),
) {
    val likely: Boolean get() = confidence != RotationConfidence.LOW

    /** One line on why the two addresses were matched. */
    fun why(): String = buildList {
        val gap = (gapMs / 1000L).coerceAtLeast(0L)
        add(if (gap <= 1L) "new address appeared as the old one stopped" else "new address appeared $gap s after the old one stopped")
        when {
            moved -> add("signal level not used because the phone was moved")
            beforeDbm != null && afterDbm != null -> add("signal $beforeDbm then $afterDbm dBm")
        }
        addAll(clues)
        if (rivals > 0) add("$rivals other address${if (rivals == 1) "" else "es"} fit about as well")
    }.joinToString(", ").replaceFirstChar { it.uppercase() }
}

/** Reads a list of matches. Nothing here merges radios: every address stays its own row. */
object Rotations {
    /** Earlier addresses of this device, newest first. Low matches are not followed. */
    fun earlier(links: List<RotationLink>, key: String): List<String> {
        val out = LinkedHashSet<String>()
        var at = key
        while (true) {
            val from = links.firstOrNull { it.likely && it.toKey == at }?.fromKey ?: return out.toList()
            if (from == key || !out.add(from)) return out.toList()
            at = from
        }
    }

    /** The nearest earlier address the operator marked friendly. */
    fun friendlyFrom(links: List<RotationLink>, key: String, friendly: (String) -> Boolean): String? =
        earlier(links, key).firstOrNull(friendly)

    /** The nearest earlier address with a note, and that note. */
    fun noteFrom(links: List<RotationLink>, key: String, note: (String) -> String?): Pair<String, String>? =
        earlier(links, key).firstNotNullOfOrNull { k ->
            note(k)?.trim()?.takeIf { it.isNotEmpty() }?.let { k to it }
        }

    /** Likely matches joined end to end, one list per device, oldest change first. */
    fun chains(links: List<RotationLink>): List<List<RotationLink>> {
        val likely = links.filter { it.likely }
        val byFrom = likely.associateBy { it.fromKey }
        val targets = likely.mapTo(HashSet()) { it.toKey }
        return likely.filter { it.fromKey !in targets }.sortedBy { it.at }.map { head ->
            val chain = ArrayList<RotationLink>()
            val seen = HashSet<String>()
            var next: RotationLink? = head
            while (next != null && seen.add(next.fromKey)) {
                chain += next
                next = byFrom[next.toKey]
            }
            chain
        }
    }

    /** A chain is only as sure as its weakest change. */
    fun weakest(chain: List<RotationLink>): RotationConfidence =
        chain.maxByOrNull { it.confidence.ordinal }?.confidence ?: RotationConfidence.LOW

    /** Report section. Null when no address change was seen. */
    fun reportBody(
        links: List<RotationLink>,
        devices: List<Sighting>,
        customNames: Map<String, String> = emptyMap(),
        friendlyKeys: Set<String> = emptySet(),
        notes: Map<String, String> = emptyMap(),
    ): String? {
        val byKey = devices.associateBy { it.key }
        val shown = links.filter { it.fromKey in byKey && it.toKey in byKey }
        if (shown.isEmpty()) return null
        val chains = chains(shown)
        val unclear = shown.count { !it.likely }
        return buildString {
            appendLine(
                "Many Bluetooth devices change their address every few minutes. While the phone stayed in one " +
                    "place, SITR compared each address that went silent with the one that appeared next: timing, " +
                    "average signal level and broadcast details. These are likely matches, not proof, and every " +
                    "address is still listed and counted separately in this report.",
            )
            chains.forEach { chain ->
                val keys = listOf(chain.first().fromKey) + chain.map { it.toKey }
                val name = keys.mapNotNull { byKey[it] }
                    .firstNotNullOfOrNull { d -> d.reportName(customNames).takeIf { it != d.mac } }
                appendLine("  · Likely one device (${weakest(chain).label} confidence)" + (name?.let { ": $it" } ?: ""))
                appendLine("    " + keys.mapNotNull { byKey[it]?.mac }.joinToString(" → "))
                chain.forEach { appendLine("    ${it.why()}.") }
                keys.filter { it in friendlyKeys }.mapNotNull { byKey[it]?.mac }.takeIf { it.isNotEmpty() }?.let {
                    appendLine("    Marked friendly by the operator on ${it.joinToString(", ")}. The other addresses are likely friendly too.")
                }
                // A friendly device gets the standard wording above, not the operator's note.
                if (keys.none { it in friendlyKeys }) {
                    keys.mapNotNull { k -> notes[k]?.trim()?.takeIf { it.isNotEmpty() } }.distinct().forEach {
                        appendLine("    Note: $it")
                    }
                }
            }
            if (unclear > 0) {
                appendLine(
                    "  · $unclear address change${if (unclear == 1) "" else "s"} could not be matched, because more " +
                        "than one device fit about as well. Similar phones side by side usually cause this.",
                )
            }
        }.trimEnd()
    }
}

/**
 * Watches a sweep from a phone that stays in one place and links a Bluetooth address that went
 * silent to the new address that took over.
 *
 * Level alone is not enough: it swings several dB in a still room, and two devices can read the
 * same. A match needs the timing, the level averaged over about a minute, and the broadcast details
 * together, and has to beat every other address that could fit. A link is taken back when the old
 * address is heard again, since one device would not use both.
 */
class RotationTracker(
    links: List<RotationLink> = emptyList(),
    /** Addresses this sweep already holds. They are not new when heard again. */
    known: Collection<String> = emptyList(),
) {
    private class Track(var device: Sighting, val first: Long, val fresh: Boolean) {
        var last = first
        var hits = 0
        /** Level and packet count per [BUCKET_MS]. */
        val buckets = ArrayDeque<Bucket>()
    }

    private class Bucket(val start: Long, var sum: Long = 0L, var levels: Int = 0, var hits: Int = 0)

    private class Score(val total: Int, val gapMs: Long, val before: Int?, val after: Int?, val moved: Boolean, val clues: List<String>)

    private val tracks = HashMap<String, Track>()
    private val known = HashSet<String>(known)
    private val pending = LinkedHashMap<String, Track>()
    private val made = ArrayList(links)
    private var prunedAt = 0L

    /** Replaced, never changed in place, so a reader on another thread can keep it. */
    var links: List<RotationLink> = links.toList()
        private set

    /** One radio heard. Wi-Fi only helps to tell whether the phone was moved. */
    fun hear(device: Sighting) {
        val at = device.lastSeen
        val broken = made.filter { it.fromKey == device.key && at > it.at + OVERLAP_MS }
        if (broken.isNotEmpty()) {
            made.removeAll(broken)
            links = made.toList()
        }
        val old = tracks[device.key]
        if (old != null && at <= old.last && old.hits > 0) return
        val track = old ?: Track(device, minOf(device.firstSeen, at), device.key !in known).also {
            tracks[device.key] = it
            known += device.key
            if (it.fresh && rotates(device)) pending[device.key] = it
        }
        val heard = if (old == null) device.hitCount else device.hitCount - track.device.hitCount
        val count = heard.coerceIn(1, 200)
        track.device = device
        track.last = maxOf(track.last, at)
        track.hits += count
        val start = at - Math.floorMod(at, BUCKET_MS)
        val bucket = track.buckets.lastOrNull()?.takeIf { it.start == start }
            ?: Bucket(start).also {
                track.buckets.addLast(it)
                while (track.buckets.size > MAX_BUCKETS) track.buckets.removeFirst()
            }
        bucket.hits += count
        if (Rssi.measured(device.rssi)) {
            bucket.sum += device.rssi
            bucket.levels++
        }
    }

    /** Looks at new addresses that have been heard long enough. True when [links] changed. */
    fun match(now: Long): Boolean {
        prune(now)
        val due = pending.values.filter { now - it.first >= SETTLE_MS }.sortedBy { it.first }
        if (due.isEmpty()) return false
        var changed = false
        for (next in due) {
            if (next.hits < MIN_NEW_HITS && now - next.first < GIVE_UP_MS) continue
            pending.remove(next.device.key)
            if (next.hits < MIN_NEW_HITS || made.size >= MAX_LINKS) continue
            val link = best(next) ?: continue
            made += link
            changed = true
        }
        if (changed) links = made.toList()
        return changed
    }

    private fun best(next: Track): RotationLink? {
        val taken = made.filter { it.likely }.mapTo(HashSet()) { it.fromKey }
        val olds = tracks.values
            .filter { it.device.key !in taken && couldPrecede(it, next) }
            .mapNotNull { old -> score(old, next)?.let { old to it } }
            .sortedByDescending { it.second.total }
        val (old, top) = olds.firstOrNull() ?: return null
        if (top.total < MEDIUM_AT) return null
        val floor = top.total - MARGIN
        val claimed = made.filter { it.likely }.mapTo(HashSet()) { it.toKey }
        val otherOld = olds.count { it.second.total > floor } - 1
        val otherNew = tracks.values.count { rival ->
            rival !== next && rival.fresh && rival.device.key !in claimed && couldPrecede(old, rival) &&
                (score(old, rival)?.total ?: 0) > floor
        }
        val rivals = otherOld + otherNew
        return RotationLink(
            fromKey = old.device.key,
            toKey = next.device.key,
            at = next.first,
            gapMs = top.gapMs,
            beforeDbm = top.before,
            afterDbm = top.after,
            confidence = when {
                rivals > 0 -> RotationConfidence.LOW
                top.total >= HIGH_AT && !top.moved -> RotationConfidence.HIGH
                else -> RotationConfidence.MEDIUM
            },
            rivals = rivals,
            moved = top.moved,
            clues = top.clues,
        )
    }

    private fun couldPrecede(old: Track, next: Track): Boolean =
        old !== next && rotates(old.device) && rotates(next.device) &&
            old.hits >= MIN_OLD_HITS && old.last - old.first >= MIN_OLD_MS &&
            old.last <= next.first + OVERLAP_MS && next.first - old.last <= MAX_GAP_MS &&
            addressClass(old.device) == addressClass(next.device)

    /** Null when the two cannot be the same device. */
    private fun score(old: Track, next: Track): Score? {
        val gap = (next.first - old.last).coerceAtLeast(0L)
        val timing = when {
            gap <= 10_000L -> 25
            gap <= 20_000L -> 20
            gap <= 45_000L -> 12
            else -> 5
        }
        val before = level(old, old.last - WINDOW_MS, old.last)
        val after = level(next, next.first, next.first + WINDOW_MS)
        val moved = roomShift(old, next)?.let { it > MOVED_DB } ?: false
        val signal = if (moved || before == null || after == null) {
            0
        } else {
            val diff = abs(before - after)
            when {
                diff <= 3.0 -> 30
                diff <= 5.0 -> 24
                diff <= 8.0 -> 15
                diff <= 12.0 -> 5
                else -> return null
            }
        }
        val clues = ArrayList<String>()
        val print = fingerprint(old, next, clues) ?: return null
        return Score(timing + signal + print, gap, before?.roundToInt(), after?.roundToInt(), moved, clues)
    }

    private fun fingerprint(old: Track, next: Track, clues: MutableList<String>): Int? {
        val a = old.device
        val b = next.device
        var sum = 0

        val makersA = makers(a)
        val makersB = makers(b)
        if (makersA.isEmpty() != makersB.isEmpty()) return null
        if (makersA.isNotEmpty()) {
            if (makersA.none { it in makersB }) return null
            val kindsA = messageKinds(a)
            val kindsB = messageKinds(b)
            sum += when {
                kindsA == kindsB -> 15
                kindsA.any { it in kindsB } -> 12
                else -> 6
            }
            clues += "same manufacturer data"
        }

        val servicesA = services(a)
        val servicesB = services(b)
        if (servicesA.isNotEmpty() && servicesB.isNotEmpty()) {
            if (servicesA.none { it in servicesB }) return null
            sum += if (servicesA == servicesB) 10 else 5
            clues += "same services"
        } else if (servicesA.isNotEmpty() || servicesB.isNotEmpty()) {
            sum -= 5
        }

        val nameA = a.name.trim()
        val nameB = b.name.trim()
        if (nameA.isNotEmpty() && nameB.isNotEmpty()) {
            if (nameA != nameB) return null
            sum += 12
            clues += "same name"
        }

        if (a.manufacturerDataHex.length >= SAME_DATA_HEX && a.manufacturerDataHex == b.manufacturerDataHex) {
            sum += 10
            clues += "identical data"
        }

        val powerA = a.facts.txPowerDbm
        val powerB = b.facts.txPowerDbm
        if (powerA != null && powerB != null) {
            if (powerA == powerB) {
                sum += 4
                clues += "same transmit power"
            } else {
                sum -= 6
            }
        }
        if (a.facts.advFlags != null && a.facts.advFlags == b.facts.advFlags) sum += 2

        val rateA = packets(old, old.last - WINDOW_MS, old.last)
        val rateB = packets(next, next.first, next.first + WINDOW_MS)
        if (rateA > 0 && rateB > 0) {
            val ratio = rateB.toDouble() / rateA
            when {
                ratio in 0.5..2.0 -> {
                    sum += 4
                    clues += "similar broadcast rate"
                }
                ratio < 0.25 || ratio > 4.0 -> sum -= 4
            }
        }
        return sum.coerceAtMost(45)
    }

    /**
     * How far the radios heard on both sides of the change moved in level, in dB. In a still room it
     * is near zero. Null when too few were heard to tell.
     */
    private fun roomShift(old: Track, next: Track): Double? {
        val shifts = tracks.values.mapNotNull { t ->
            if (t === old || t === next || t.first > old.last - WINDOW_MS || t.last < next.first + BUCKET_MS) return@mapNotNull null
            val before = level(t, old.last - WINDOW_MS, old.last) ?: return@mapNotNull null
            val after = level(t, next.first, next.first + WINDOW_MS) ?: return@mapNotNull null
            abs(after - before)
        }.sorted()
        if (shifts.size < MIN_REFERENCES) return null
        return shifts[shifts.size / 2]
    }

    private fun level(track: Track, from: Long, to: Long): Double? {
        val used = track.buckets.filter { it.start > from - BUCKET_MS && it.start <= to && it.levels > 0 }
        if (used.isEmpty()) return null
        return used.sumOf { it.sum }.toDouble() / used.sumOf { it.levels }
    }

    private fun packets(track: Track, from: Long, to: Long): Int =
        track.buckets.filter { it.start > from - BUCKET_MS && it.start <= to }.sumOf { it.hits }

    private fun prune(now: Long) {
        if (now - prunedAt < BUCKET_MS) return
        prunedAt = now
        tracks.values.removeAll { now - it.last > KEEP_MS && it.device.key !in pending }
    }

    companion object {
        private const val BUCKET_MS = 15_000L
        private const val WINDOW_MS = 75_000L
        private const val MAX_BUCKETS = 24
        /** A new address is judged once it has been heard this long, and the old one stayed silent. */
        const val SETTLE_MS = 75_000L
        private const val GIVE_UP_MS = 4 * 60_000L
        private const val KEEP_MS = 6 * 60_000L
        private const val MAX_GAP_MS = 90_000L
        private const val OVERLAP_MS = 3_000L
        private const val MIN_OLD_MS = 60_000L
        private const val MIN_OLD_HITS = 5
        private const val MIN_NEW_HITS = 4
        private const val MIN_REFERENCES = 3
        private const val MOVED_DB = 6.0
        private const val MARGIN = 12
        private const val MEDIUM_AT = 60
        private const val HIGH_AT = 72
        private const val MAX_LINKS = 1_000
        private const val SAME_DATA_HEX = 12
        private const val APPLE = 0x004C

        /**
         * True for a Bluetooth address that can change. Before Android 15 the phone does not say, so an
         * address with no known maker counts too.
         */
        fun rotates(device: Sighting): Boolean {
            if (device.kind != RadioKind.BLE) return false
            if (device.randomBleAddress()) return true
            val type = device.facts.addressType
            return (type == null || type.equals("Unknown", ignoreCase = true)) && device.vendor == null
        }

        /** Top two bits: resolvable, non-resolvable or static. A device keeps to one of them. */
        private fun addressClass(device: Sighting): Int =
            (device.mac.substringBefore(":").toIntOrNull(16) ?: 0) shr 6

        private fun makers(device: Sighting): Set<Int> =
            device.facts.mfgRecords.mapTo(HashSet()) { it.companyId }.apply { device.manufacturerId?.let(::add) }

        /** Apple starts its data with a message type. Elsewhere only the length is comparable. */
        private fun messageKinds(device: Sighting): Set<String> =
            device.facts.mfgRecords.mapTo(HashSet()) {
                if (it.companyId == APPLE) "A${it.dataHex.take(2)}" else "${it.companyId}/${it.dataHex.length}"
            }

        private fun services(device: Sighting): Set<String> =
            (device.serviceUuids + device.facts.serviceData.map { it.uuid }).mapTo(HashSet()) { it.uppercase() }
    }
}
