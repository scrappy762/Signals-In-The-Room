package com.redonecollective.sitr.data

import android.content.Context
import com.redonecollective.sitr.domain.DebriefPlaces
import com.redonecollective.sitr.domain.GpsSample
import com.redonecollective.sitr.domain.LanguageText
import com.redonecollective.sitr.domain.Rssi
import com.redonecollective.sitr.domain.Sighting

/**
 * Street names for reports. This app is offline-only, so there is no reverse geocoder:
 * every lookup returns coordinates only. The fix list ([collect]) is still used by reports.
 */
object PlaceLookup {
    data class Fix(
        val label: String,
        val lat: Double,
        val lon: Double,
        val namedOnly: Boolean = false,
    )

    /** Always false: the app never uses the internet. */
    @Suppress("UNUSED_PARAMETER")
    fun online(context: Context): Boolean = false

    @Suppress("UNUSED_PARAMETER")
    suspend fun lookup(
        context: Context,
        path: List<GpsSample>,
        devices: List<Sighting>,
        now: Long = System.currentTimeMillis(),
        extra: List<Fix> = emptyList(),
        onProgress: ((String) -> Unit)? = null,
    ): DebriefPlaces = DebriefPlaces(
        attempted = false,
        available = false,
        note = "Street names are off: this app works offline. Coordinates only.",
    )

    /** No street names offline. */
    @Suppress("UNUSED_PARAMETER")
    suspend fun namesAt(context: Context, points: List<Pair<Double, Double>>): Map<String, String> = emptyMap()

    fun collect(path: List<GpsSample>, devices: List<Sighting>, now: Long = System.currentTimeMillis()): List<Fix> {
        val out = ArrayList<Fix>(8)
        val seen = HashSet<String>()
        fun add(label: String, lat: Double, lon: Double) {
            if (lat == 0.0 && lon == 0.0) return
            val key = com.redonecollective.sitr.domain.Geo.cellKey(lat, lon)
            if (!seen.add(key)) return
            out += Fix(label, lat, lon)
        }
        val legs = com.redonecollective.sitr.domain.Geo.legs(path, now = now)
        var stayN = 0
        legs.forEach { leg ->
            if (leg.stay) {
                stayN++
                add(LanguageText.text("report.place.stay", mapOf("n" to "$stayN")), leg.lat, leg.lon)
            } else {
                add(LanguageText.text("report.place.from"), leg.lat, leg.lon)
                add(LanguageText.text("report.place.to"), leg.endLat, leg.endLon)
            }
        }
        if (out.isEmpty() && path.isNotEmpty()) {
            add(LanguageText.text("report.place.start"), path.first().lat, path.first().lon)
            if (path.size > 1) add(LanguageText.text("report.place.end"), path.last().lat, path.last().lon)
        }
        if (out.size < 8) {
            devices.filter { it.gpsTrail.isNotEmpty() && Rssi.measured(it.rssi) && it.rssi >= -70 }
                .sortedByDescending { it.rssi }
                .take(4)
                .forEach { d ->
                    val p = d.gpsTrail.last()
                    add(d.listTitle().take(28), p.lat, p.lon)
                }
        }
        return out.take(8)
    }
}
