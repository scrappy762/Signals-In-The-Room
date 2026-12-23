package com.redonecollective.sitr.domain

/**
 * What a scan had found when the operator stopped it. The list stays put so it can be
 * worked through, however long ago each radio was last heard.
 */
data class ScanHold(
    val devices: List<Sighting>,
    val stoppedAt: Long,
) {
    private val keys: Set<String> = devices.mapTo(HashSet(devices.size)) { it.key }

    fun has(key: String): Boolean = key in keys

    /**
     * The held list, with a newer copy of a radio where one has been heard since. That happens
     * while Hunt runs the radios to locate a held device. Radios first heard after the stop stay out.
     */
    fun shown(live: List<Sighting>): List<Sighting> {
        val byKey = live.associateBy { it.key }
        return devices.map { held ->
            byKey[held.key]?.takeIf { it.lastSeen > held.lastSeen } ?: held
        }
    }

    companion object {
        /** Radios heard since [startedAt]. Older rows still in memory belong to an earlier scan. */
        fun of(live: List<Sighting>, startedAt: Long, now: Long): ScanHold =
            ScanHold(live.filter { it.lastSeen >= startedAt }, now)
    }
}
