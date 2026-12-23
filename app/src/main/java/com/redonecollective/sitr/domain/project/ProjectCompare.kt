package com.redonecollective.sitr.domain.project

import com.redonecollective.sitr.domain.ReceiverSource
import com.redonecollective.sitr.domain.sdr.SdrResults
import com.redonecollective.sitr.domain.sdr.SdrSweep

/** What changed between two sweeps, and how each device came and went over all of them. */
object ProjectCompare {
    /** A change smaller than this is people, doors and how the device was held. */
    const val STRONGER_DB = 10

    data class Change(val before: Heard?, val after: Heard?, val delta: Int? = null) {
        val device: Heard get() = after ?: before!!
        val stronger: Boolean get() = (delta ?: 0) >= STRONGER_DB
        val weaker: Boolean get() = (delta ?: 0) <= -STRONGER_DB
    }

    data class Signals(val receiver: ReceiverSource, val new: List<SdrSweep.Detection>, val gone: List<SdrSweep.Detection>)

    data class Between(
        val earlier: SweepView,
        val later: SweepView,
        val new: List<Change>,
        val gone: List<Change>,
        val both: List<Change>,
        /** Addresses that change, in the earlier and the later sweep. They are counted, never called new or gone. */
        val changing: Pair<Int, Int>,
        val signals: List<Signals>,
        /** What the comparison could not cover, in plain words. */
        val limits: List<String>,
    )

    fun between(a: SweepView, b: SweepView): Between {
        val (earlier, later) = if (a.start <= b.start) a to b else b to a
        val kinds = earlier.kinds intersect later.kinds
        fun fixed(s: SweepView) = s.heard.filter { it.kind in kinds && !it.random }
        val before = fixed(earlier).associateBy { it.key }
        val after = fixed(later).associateBy { it.key }
        // A phone and a laptop have different antennas, so only like is held against like.
        val sameGear = earlier.source == later.source
        val both = after.values.mapNotNull { n ->
            val o = before[n.key] ?: return@mapNotNull null
            Change(o, n, if (sameGear && o.level != null && n.level != null) n.level - o.level else null)
        }
        val signals = SdrResults.RECEIVERS.filter { earlier.sdr.of(it).used && later.sdr.of(it).used }.map { r ->
            val tol = SdrResults.baselineTolFor(SdrResults.cfgFor(r))
            fun heard(s: SweepView) = s.sdr.of(r).let { got -> got.raw.filter { d -> d.hits >= if (got.sweeps >= 2) 2 else 1 } }
            fun missing(x: SweepView, y: SweepView) = SdrSweep.compare(heard(x), y.sdr.of(r).raw, tol)
                .filter { it.versus == SdrSweep.Versus.NEW && !SdrSweep.classify(it, SdrResults.cfgFor(r).spurHz).spur }.sortedByDescending { it.snrDb }
            Signals(r, missing(later, earlier), missing(earlier, later))
        }
        return Between(
            earlier, later,
            new = after.values.filter { it.key !in before }.map { Change(null, it) }.sortedWith(ORDER),
            gone = before.values.filter { it.key !in after }.map { Change(it, null) }.sortedWith(ORDER),
            both = both.sortedWith(compareByDescending<Change> { it.device.flag }.thenByDescending { kotlin.math.abs(it.delta ?: 0) }.then(ORDER)),
            changing = earlier.heard.count { it.random && it.kind in kinds } to later.heard.count { it.random && it.kind in kinds },
            signals = signals,
            limits = buildList {
                for (k in HeardKind.entries) if ((k in earlier.kinds) != (k in later.kinds)) add("${plural(k)} were only listened for in ${if (k in earlier.kinds) earlier.name else later.name}, so they are left out.")
                if (!sameGear) add("One sweep was taken with a phone and the other with a laptop, so signal levels are not compared.")
                if (earlier.room.isNotBlank() && later.room.isNotBlank() && !sameRoom(earlier, later)) add("The sweeps were taken in different places, so a difference may only show the distance between them.")
                if (SdrResults.RECEIVERS.any { earlier.sdr.of(it).used != later.sdr.of(it).used }) add("A radio spectrum receiver was used in only one of the sweeps, so its signals are not compared.")
            },
        )
    }

    private val ORDER = compareByDescending<Change> { it.device.flag }.thenByDescending { it.device.level ?: -200 }.thenBy { it.device.mac }

    fun plural(k: HeardKind): String = when (k) { HeardKind.AP -> "Access points"; HeardKind.CLIENT -> "Wi-Fi devices"; HeardKind.BLE -> "Bluetooth devices" }

    fun sameRoom(a: SweepView, b: SweepView): Boolean = roomKey(a.room) == roomKey(b.room)
    private fun roomKey(s: String) = s.trim().lowercase().replace(Regex("\\s+"), " ")

    enum class Trend(val label: String) {
        NEW("New in the latest sweep"), GONE("Not in the latest sweep"), ALWAYS("In every sweep"), RETURNED("Came back"), SOMETIMES("In some sweeps")
    }

    data class Row(val device: Heard, /** One per sweep. Null where it was not heard. */ val heard: List<Heard?>, val trend: Trend)

    /** One place over time, or every sweep when no place was swept twice. */
    data class Timeline(val room: String, val sweeps: List<SweepView>, val rows: List<Row>) {
        /** Without a second visit to one place, coming and going says nothing about time. */
        val repeated: Boolean get() = sweeps.size > 1 && sweeps.drop(1).all { sameRoom(it, sweeps[0]) } && room.isNotEmpty()
    }

    /** Room sweeps only: the outside reference is not a visit. */
    fun timelines(all: List<SweepView>): List<Timeline> {
        val rooms = all.filterNot { it.outside }.sortedBy { it.start }
        if (rooms.size < 2) return emptyList()
        val repeats = rooms.filter { it.room.isNotBlank() }.groupBy { roomKey(it.room) }.values.filter { it.size > 1 }
        return if (repeats.isEmpty()) listOf(timeline("", rooms)) else repeats.map { timeline(it.last().room.trim(), it) }
    }

    private fun timeline(room: String, sweeps: List<SweepView>): Timeline {
        val last = sweeps.lastIndex
        val rows = sweeps.flatMap { s -> s.heard.filterNot { it.random } }.groupBy { it.key }.map { (key, seen) ->
            val row = sweeps.map { it.byKey[key] }
            // A sweep that did not listen for this kind of device cannot say it was missing.
            val asked = sweeps.indices.filter { seen[0].kind in sweeps[it].kinds }
            val on = asked.filter { row[it] != null }
            val trend = when {
                asked.size < 2 -> Trend.SOMETIMES
                on.size == asked.size -> Trend.ALWAYS
                last in asked && row[last] == null -> Trend.GONE
                last in on && on.size == 1 -> Trend.NEW
                last in on && row[asked[asked.indexOf(last) - 1]] == null -> Trend.RETURNED
                else -> Trend.SOMETIMES
            }
            val named = seen.lastOrNull { it.name.isNotBlank() } ?: seen.last()
            Row(named.copy(flag = seen.any { it.flag }, cleared = seen.any { it.cleared }, maker = seen.last().maker.ifBlank { named.maker }), row, trend)
        }
        return Timeline(room, sweeps, rows.sortedWith(compareByDescending<Row> { it.device.flag }.thenBy { it.trend }.thenByDescending { r -> r.heard.maxOf { it?.level ?: -200 } }.thenBy { it.device.mac }))
    }

    /** The pair a person most likely means: the latest sweep and the visit before it to the same place. */
    fun suggested(all: List<SweepView>): Pair<SweepView, SweepView>? {
        val rooms = all.filterNot { it.outside }.sortedBy { it.start }
        for (later in rooms.reversed()) rooms.lastOrNull { it.start < later.start && it.room.isNotBlank() && sameRoom(it, later) }?.let { return it to later }
        return if (rooms.size < 2) null else rooms[rooms.size - 2] to rooms.last()
    }
}
