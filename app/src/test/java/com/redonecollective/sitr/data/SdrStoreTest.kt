package com.redonecollective.sitr.data

import com.redonecollective.sitr.domain.ReceiverSource
import com.redonecollective.sitr.domain.sdr.SdrResults
import com.redonecollective.sitr.domain.sdr.SdrSweep
import com.redonecollective.sitr.domain.sound.SoundPeak
import kotlinx.coroutines.CoroutineScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext

class SdrStoreTest {
    private val rtl = ReceiverSource.SDR_24M_1_7G
    private val wide = ReceiverSource.SDR_1M_6G
    private val dir: File = Files.createTempDirectory("sdr").toFile()

    private fun store(open: String? = null) = SdrStore(dir, CoroutineScope(EmptyCoroutineContext)).apply { load(open) }

    private fun signal(mhz: Double, at: Long = 1_000L) =
        SdrSweep.Detection((mhz * 1e6).toLong(), -30f, -70f, at, at, 3, 12_000L)

    private fun SdrStore.hear(mhz: Double, at: Long = 1_000L, r: ReceiverSource = rtl) =
        update(r) { it.copy(raw = it.raw + signal(mhz, at), sweeps = 3, spectrum = listOf(-70f, -30f), lowHz = 24_000_000L, highHz = 1_700_000_000L, tuner = "R820T") }

    private fun SdrResults.mhz(r: ReceiverSource = rtl) = of(r).raw.map { it.hz / 1e6 }

    @Test
    fun resultsAndBaselineSurviveTheAppClosing() {
        val first = store()
        first.begin("a")
        first.update(rtl) { it.copy(baseline = listOf(signal(100.0))) }
        first.hear(433.92)
        first.hear(2414.0, r = wide)
        val printed = first.forSit("a").reportSections()
        assertTrue(first.flush())

        val again = store(open = "a")
        assertEquals(first.results(), again.results())
        assertEquals(2, printed.size)
        assertEquals(printed, again.forSit("a").reportSections())
        assertEquals(first.results().operatorInputs(), again.results().operatorInputs())
        assertEquals(first.results().csvFiles(), again.results().csvFiles())
    }

    @Test
    fun ultrasoundStaysWithItsSweepAndKeepsItsBaseline() {
        fun SdrStore.listen(hz: Int) = updateSound { it.heard(listOf(SoundPeak(hz, -60f, 30f)), 1_000L, 5f, "Mic", 23_000) }
        val s = store()
        s.begin("a")
        s.listen(18_000)
        s.updateSound { it.asBaseline() }
        s.listen(19_500)
        s.begin("b")
        assertFalse(s.results().sound.used)
        assertEquals(listOf(18_000), s.results().sound.baseline!!.map { it.hz })
        assertEquals(listOf(19_500), s.forSit("a").sound.raw.map { it.hz })
        assertEquals(s.results(), store(open = "b").results())
    }

    @Test
    fun eachSweepKeepsItsOwnSignals() {
        val s = store()
        s.begin("a")
        s.update(rtl) { it.copy(baseline = listOf(signal(100.0))) }
        s.hear(433.92)
        s.begin("b")
        assertTrue(s.results().mhz().isEmpty())
        assertNotNull(s.results().of(rtl).baseline)
        s.hear(915.0)
        s.flush()
        val again = store(open = "b")
        assertEquals(listOf(433.92), again.forSit("a").mhz())
        assertEquals(listOf(915.0), again.forSit("b").mhz())
        assertEquals(again.results(), again.forSit(null))
    }

    @Test
    fun aSweepWithoutSdrResultsDoesNotBorrowTheCurrentOnes() {
        val s = store()
        s.begin("b")
        s.hear(915.0)
        val old = s.forSit("older")
        assertTrue(old.reportSections().isEmpty())
        assertTrue(old.operatorInputs().isEmpty())
        assertEquals(2, old.unusedLabels().size)
    }

    @Test
    fun deletingASweepDeletesItsSignals() {
        val s = store()
        s.begin("a")
        s.hear(433.92)
        s.begin("b")
        s.hear(915.0)
        s.prune { it == "b" }
        assertFalse(s.forSit("a").used)
        assertTrue(s.forSit("b").used)
        s.prune { false }
        assertFalse(s.results().used)
        assertNull(store().results().sitId)
        assertFalse(store().results().used)
    }

    @Test
    fun aScanLongAfterAnEndedSweepStartsClean() {
        val later = 1_000L + SdrResults.SAME_JOB_MS + 1
        val s = store()
        s.begin("a")
        s.hear(433.92)
        s.beginScan(later, openSitId = "a")
        assertTrue("still recording", s.results().used)
        s.beginScan(2_000L, openSitId = null)
        assertTrue("same job", s.results().used)
        s.beginScan(later, openSitId = null)
        assertFalse(s.results().used)
        assertEquals(listOf(433.92), s.forSit("a").mhz())
    }

    @Test
    fun signalsOutsideAnySweepAreNotDroppedByAScan() {
        store().apply { hear(433.92); flush() }
        val again = store()
        again.beginScan(Long.MAX_VALUE, openSitId = null)
        assertEquals(listOf(433.92), again.results().mhz())
    }

    @Test
    fun aHalfWrittenFileLeavesTheLastGoodOne() {
        store().apply { hear(433.92); flush() }
        File(dir, "live.json.part").writeText("{torn")
        assertEquals(listOf(433.92), store().results().mhz())
    }

    @Test
    fun anUnreadableFileStartsEmpty() {
        File(dir, SdrStore.LIVE).writeText("{torn")
        val s = store()
        assertFalse(s.results().used)
        s.hear(433.92)
        assertTrue(s.flush())
        assertTrue(store().results().used)
    }

    @Test
    fun aFailedSaveIsReported() {
        val blocked = File(dir, "file").apply { writeText("x") }
        val s = SdrStore(File(blocked, "sub"), CoroutineScope(EmptyCoroutineContext)).apply { load(null) }
        s.hear(433.92)
        assertFalse(s.flush())
        assertTrue(s.status.value.saveFailed)
        assertTrue(s.results().used)
    }
}
