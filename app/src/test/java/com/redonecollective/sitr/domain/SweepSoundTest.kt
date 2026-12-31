package com.redonecollective.sitr.domain

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SweepSoundTest {
    private fun sweep(stationary: Boolean = false, mobile: Boolean = false) =
        SitSession.start("s", 0L, emptyList(), emptyList(), emptySet(), emptySet(), stationary = stationary, mobile = mobile).summary

    @Test
    fun onlyARecordingMobileSurveySoundsAlerts() {
        assertTrue(sweep(mobile = true).soundsAlerts)
        assertFalse(sweep(stationary = true).soundsAlerts)
        assertFalse(sweep().soundsAlerts)
        assertFalse(sweep(mobile = true).copy(endAt = 5L).soundsAlerts)
    }

    @Test
    fun theKindOfSweepIsSavedAndOldFilesStaySilent() {
        val saved = Json.encodeToString(sweep(mobile = true))
        assertTrue(Json.decodeFromString<SitSummary>(saved).soundsAlerts)
        assertFalse(Json.decodeFromString<SitSummary>("""{"id":"a","name":"old","startAt":1}""").soundsAlerts)
    }
}
