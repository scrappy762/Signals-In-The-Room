package com.redonecollective.sitr.domain.net

import com.redonecollective.sitr.domain.Geo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URLEncoder
import java.util.Locale

/**
 * Where else a network has been seen, from the public WiGLE database. This is the pure part: what to ask and
 * how to read the answer. data/WigleClient does the asking, only when the operator presses a button.
 *
 * WiGLE lists access points. It knows nothing about phones and laptops, so a client device's own address is
 * never sent: only the network names that the device asks for.
 */
object Wigle {
    const val HOST = "https://api.wigle.net"
    const val PROFILE = "/api/v2/profile/user"
    /** The most rows WiGLE gives in one answer. */
    const val PAGE = 100
    /** Sightings closer together than this are one place. */
    const val PLACE_M = 250.0
    /** A name on more networks than this is shared by strangers, so it does not point to one place. */
    const val COMMON = 20

    const val PRIVACY = "A lookup sends that network's name or address to wigle.net, an outside service, under your WiGLE account. " +
        "Nothing is sent until you press a lookup button."
    const val LICENSE = "WiGLE limits lookups per day, and requires a commercial license to use its data for profit. " +
        "Check with WiGLE before using it on paid work."

    /** The API Name and API Token from the operator's own WiGLE account page. */
    data class Key(val name: String, val token: String) {
        /** Kept out of logs and error messages. */
        override fun toString() = "Key(hidden)"
    }

    private val PART = Regex("[A-Za-z0-9_\\-]{6,128}")

    fun key(name: String, token: String): Key? {
        val n = name.trim()
        val t = token.trim()
        return if (PART.matches(n) && PART.matches(t)) Key(n, t) else null
    }

    enum class Kind { ADDRESS, NAME }

    data class Query(val kind: Kind, val text: String) {
        val path: String
            get() = when (kind) {
                Kind.ADDRESS -> "/api/v2/network/detail?netid=" + enc(text)
                Kind.NAME -> "/api/v2/network/search?resultsPerPage=$PAGE&ssid=" + enc(text)
            }
    }

    private val MAC = Regex("(?:[0-9A-F]{2}:){5}[0-9A-F]{2}")

    fun address(mac: String): Query? = mac.trim().uppercase(Locale.US).takeIf { MAC.matches(it) }?.let { Query(Kind.ADDRESS, it) }

    /** Names keep their spaces and capitals, since those are part of a network's name. */
    fun name(ssid: String): Query? = ssid.takeIf { it.isNotBlank() && it.length <= 64 }?.let { Query(Kind.NAME, it) }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** One spot where it was seen. [networks] counts different access points there, [sightings] the reports. */
    data class Place(
        val lat: Double,
        val lon: Double,
        val area: String,
        val networks: Int,
        val sightings: Int,
        val first: String,
        val last: String,
    ) {
        val coordinates: String get() = String.format(Locale.US, "%.5f, %.5f", lat, lon)

        fun seen(): String = when {
            last.isEmpty() -> ""
            first.isEmpty() || first == last -> "Seen $last"
            else -> "Seen $first to $last"
        }
    }

    /**
     * [total] is WiGLE's own count, which can be more than the [read] rows it sent and, for a name, includes other
     * capitals. [exact] is how many of those rows are spelled the way it was asked.
     */
    data class Found(val query: Query, val places: List<Place>, val total: Int, val read: Int, val exact: Int) {
        /** WiGLE has more than it sent, so a count of exact matches would be a guess. */
        private val partial: Boolean get() = total > read

        fun headline(): String = when {
            query.kind == Kind.NAME && partial ->
                "$total networks use this name, in any capitals. Of the first $read, ${if (exact == 0) "none is" else if (exact == 1) "1 is" else "$exact are"} spelled exactly like this"
            places.isEmpty() -> if (read > exact) "Not in WiGLE with these capitals" else "Not in WiGLE"
            query.kind == Kind.ADDRESS -> if (places.size == 1) "Seen in one place" else "Seen in ${places.size} places"
            else -> "$exact network${if (exact == 1) "" else "s"} with this name, in ${places.size} place${if (places.size == 1) "" else "s"}"
        }

        fun meaning(): String = when {
            query.kind == Kind.NAME && (if (partial) total else exact) > COMMON -> "Many unrelated networks use this name, so it says little about where the device has been."
            places.isEmpty() && read > exact -> "It only lists the name with other capitals, which devices treat as a different network."
            places.isEmpty() -> "Nobody has reported it. That is common for new, private or rarely passed networks, and is not a warning by itself."
            query.kind == Kind.ADDRESS && places.size == 1 -> "WiGLE volunteers reported this access point here."
            query.kind == Kind.ADDRESS -> "An access point that moves may be a hotspot, a vehicle or equipment brought from elsewhere. Addresses can also be copied."
            else -> "A device that asks for this name has probably joined a network called that. It may not be one of these."
        }

        /** Nearest first when the operator's own position is known. */
        fun from(lat: Double?, lon: Double?): List<Pair<Place, Double?>> =
            if (lat == null || lon == null) places.map { it to null }
            else places.map { it to Geo.meters(lat, lon, it.lat, it.lon) }.sortedBy { it.second }
    }

    /** A lookup that failed, with a line to show. [offline] when WiGLE was never reached. */
    class Problem(message: String, val offline: Boolean = false) : Exception(message)

    private class Spot(val id: String, val lat: Double, val lon: Double, val area: String, val first: String, val last: String)

    fun parse(query: Query, body: String): Found {
        val root = obj(body)
        refuse(root)
        val results = root.list("results")
        val spots = when (query.kind) {
            Kind.ADDRESS -> results.flatMap { net ->
                val area = area(net)
                // The single reports show movement. Without them, the average position is all there is.
                net.list("locationData").mapNotNull { spot(it, query.text, "latitude", "longitude", area, "time", "lastupdt") }
                    .ifEmpty { listOfNotNull(spot(net, query.text, "trilat", "trilong", area, "firsttime", "lasttime")) }
            }
            // WiGLE ignores capitals, but a device that asks for "Cafe" does not want "CAFE".
            Kind.NAME -> results.filter { it.text("ssid") == query.text }
                .mapNotNull { spot(it, it.text("netid"), "trilat", "trilong", area(it), "firsttime", "lasttime") }
        }
        val exact = if (query.kind == Kind.NAME) results.count { it.text("ssid") == query.text } else results.size
        val total = maxOf(root.text("totalResults").toIntOrNull() ?: results.size, results.size)
        return Found(query, group(spots, query.kind), total, results.size, exact)
    }

    /** What an HTTP status means for the operator, or null when the answer can be read. */
    fun status(code: Int, query: Query?): String? = when (code) {
        200 -> null
        404 -> if (query == null) "WiGLE did not answer as expected (404)." else null
        401, 403 -> "WiGLE did not accept the key. Check it in Settings."
        429 -> LIMIT
        in 500..599 -> "WiGLE is having trouble. Try again later."
        else -> "WiGLE did not answer as expected ($code)."
    }

    fun nothing(query: Query) = Found(query, emptyList(), 0, 0, 0)

    /** The account the key belongs to. */
    fun account(body: String): String {
        val root = obj(body)
        refuse(root)
        return root.text("userid").ifEmpty { root.text("user") }
    }

    private const val LIMIT = "WiGLE's daily lookup limit for this key is used up. Try again tomorrow."

    private fun refuse(root: JsonObject) {
        if (root.text("success") != "false") return
        val why = root.text("message")
        throw Problem(if (why.contains("too many", ignoreCase = true)) LIMIT else "WiGLE refused: " + why.take(160).ifEmpty { "no reason given" })
    }

    private fun obj(body: String): JsonObject = runCatching { Json.parseToJsonElement(body) as JsonObject }.getOrNull()
        ?: throw Problem("WiGLE's answer could not be read. A sign-in page on this network may be in the way.")

    private fun JsonObject.text(k: String): String = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.list(k: String): List<JsonObject> = (this[k] as? JsonArray).orEmpty().mapNotNull { e: JsonElement -> e as? JsonObject }

    private fun area(o: JsonObject): String {
        val street = listOf(o.text("housenumber"), o.text("road")).filter { it.isNotBlank() }.joinToString(" ")
        return listOf(street, o.text("city"), o.text("region"), o.text("country")).filter { it.isNotBlank() }.joinToString(", ")
    }

    private fun day(s: String): String = s.take(10).takeIf { Regex("\\d{4}-\\d{2}-\\d{2}").matches(it) && !it.startsWith("0") && !it.startsWith("1970") }.orEmpty()

    private fun spot(o: JsonObject, id: String, latKey: String, lonKey: String, area: String, first: String, last: String): Spot? {
        val lat = o.text(latKey).toDoubleOrNull() ?: return null
        val lon = o.text(lonKey).toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || (lat == 0.0 && lon == 0.0)) return null
        val a = day(o.text(first))
        val b = day(o.text(last))
        return Spot(id, lat, lon, area, a.ifEmpty { b }, b.ifEmpty { a })
    }

    private fun group(spots: List<Spot>, kind: Kind): List<Place> {
        val groups = ArrayList<MutableList<Spot>>()
        for (s in spots) {
            val near = groups.firstOrNull { Geo.meters(it[0].lat, it[0].lon, s.lat, s.lon) <= PLACE_M }
            if (near != null) near += s else groups += mutableListOf(s)
        }
        // WiGLE gives one street for the address as a whole, so it only fits when there is one place.
        val named = kind == Kind.NAME || groups.size == 1
        return groups.map { g ->
            Place(
                lat = g.map { it.lat }.average(),
                lon = g.map { it.lon }.average(),
                area = if (named) g.firstOrNull { it.area.isNotEmpty() }?.area.orEmpty() else "",
                networks = g.map { it.id }.distinct().size,
                sightings = g.size,
                first = g.map { it.first }.filter { it.isNotEmpty() }.minOrNull().orEmpty(),
                last = g.map { it.last }.filter { it.isNotEmpty() }.maxOrNull().orEmpty(),
            )
        }.sortedByDescending { it.last }
    }
}
