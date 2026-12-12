package com.redonecollective.sitr.domain

import java.util.UUID

/**
 * Can this phone make a tracker play its sound, and over which protocol.
 *
 * Ringing is the one place SITR transmits: it opens a Bluetooth LE connection
 * and writes one command. A tag only accepts a stranger's ring while it is
 * separated from its owner. Near its owner, every ring below is refused by the tag.
 *
 * Protocols, from published specs or the open-source AirGuard app (Apache-2.0):
 *  - DULT: IETF draft-ietf-dult-accessory-protocol. Non-owner service
 *    15190001-12F4-C226-88ED-2AC5579F2A85, characteristic 8E0C0001-1D68-FB92-BF61-48377421680E,
 *    Sound_Start 0x0300 / Sound_Stop 0x0301, little endian. Google Find Hub tags use the same service.
 *  - AirTag: service 7DFC9000-7D1C-4951-86AA-8D9728F8D66C, characteristic 7DFC9001-…, write 0xAF.
 *  - Find My accessory (third party): service FD44, characteristic 4F860003-943B-49EF-BED4-2F730304427A,
 *    start 01 00 03, stop 01 01 03.
 *  - Pebblebee: service FA25, characteristic 2C02, start 01, stop 02.
 */
object TrackerRing {
    enum class Family { APPLE_FIND_MY, GOOGLE_FIND_HUB, DULT, SMARTTAG, TILE, CHIPOLO, PEBBLEBEE }

    enum class Protocol { DULT, AIRTAG, FINDMY, PEBBLEBEE }

    /** What the Locate card says about one radio. */
    data class Verdict(
        val family: Family,
        /** Protocols to try, best first. Empty when this phone cannot ring it. */
        val protocols: List<Protocol>,
        /** True when the advert says the tag is near its owner, so a ring will be refused. */
        val nearOwner: Boolean,
    ) {
        val canTry: Boolean get() = protocols.isNotEmpty() && !nearOwner
    }

    data class Command(val service: UUID, val characteristic: UUID, val start: ByteArray, val stop: ByteArray?)

    val DULT_SERVICE: UUID = UUID.fromString("15190001-12F4-C226-88ED-2AC5579F2A85")
    val DULT_CHAR: UUID = UUID.fromString("8E0C0001-1D68-FB92-BF61-48377421680E")
    val AIRTAG_SERVICE: UUID = UUID.fromString("7DFC9000-7D1C-4951-86AA-8D9728F8D66C")
    val AIRTAG_CHAR: UUID = UUID.fromString("7DFC9001-7D1C-4951-86AA-8D9728F8D66C")
    val FINDMY_SERVICE: UUID = sig16(0xFD44)
    val FINDMY_CHAR: UUID = UUID.fromString("4F860003-943B-49EF-BED4-2F730304427A")
    val PEBBLEBEE_SERVICE: UUID = sig16(0xFA25)
    val PEBBLEBEE_CHAR: UUID = sig16(0x2C02)
    val CCCD: UUID = sig16(0x2902)

    /** DULT opcodes, as the accessory sends them back (Uint16). */
    const val OP_SOUND_START = 0x0300
    const val OP_SOUND_STOP = 0x0301
    const val OP_COMMAND_RESPONSE = 0x0302
    const val OP_SOUND_COMPLETED = 0x0303

    /** DULT asks for 5–30 s of sound. Give up waiting for the tag after this. */
    const val RING_MAX_MS = 30_000L
    const val CONNECT_TIMEOUT_MS = 15_000L

    fun command(protocol: Protocol): Command = when (protocol) {
        Protocol.DULT -> Command(DULT_SERVICE, DULT_CHAR, byteArrayOf(0x00, 0x03), byteArrayOf(0x01, 0x03))
        Protocol.AIRTAG -> Command(AIRTAG_SERVICE, AIRTAG_CHAR, byteArrayOf(0xAF.toByte()), null)
        Protocol.FINDMY -> Command(FINDMY_SERVICE, FINDMY_CHAR, byteArrayOf(0x01, 0x00, 0x03), byteArrayOf(0x01, 0x01, 0x03))
        Protocol.PEBBLEBEE -> Command(PEBBLEBEE_SERVICE, PEBBLEBEE_CHAR, byteArrayOf(0x01), byteArrayOf(0x02))
    }

    /** Null when the radio is not a known tracker. */
    fun verdict(device: Sighting): Verdict? {
        if (device.kind != RadioKind.BLE) return null
        val services = device.facts.serviceData.mapNotNull { rec -> uuid16(rec.uuid)?.let { it to rec.dataHex } }
        val listed = device.serviceUuids.mapNotNull { uuid16(it) }.toSet()
        val has = { id: Int -> services.any { it.first == id } || id in listed }

        // Google Find Hub (FMDN): Eddystone FEAA frame 0x40 normal, 0x41 separated.
        services.firstOrNull { it.first == 0xFEAA }?.let { (_, hex) ->
            val frame = firstByte(hex)
            if (frame == 0x40 || frame == 0x41) {
                return Verdict(Family.GOOGLE_FIND_HUB, listOf(Protocol.DULT), nearOwner = frame == 0x40)
            }
        }
        apple(device)?.let { return it }
        if (has(0xFCB2)) return Verdict(Family.DULT, listOf(Protocol.DULT), nearOwner = false)
        if (has(0xFA25)) return Verdict(Family.PEBBLEBEE, listOf(Protocol.PEBBLEBEE), nearOwner = false)
        if (services.any { it.first == 0xFD5A } || 0xFD5A in listed) {
            return Verdict(Family.SMARTTAG, emptyList(), nearOwner = SmartTag.read(device)?.separated == false)
        }
        if (has(0xFEED) || has(0xFEDD) || has(0xFEEC)) return Verdict(Family.TILE, emptyList(), nearOwner = false)
        if (has(0xFE33)) return Verdict(Family.CHIPOLO, emptyList(), nearOwner = false)
        return null
    }

    /**
     * Apple Find My (manufacturer 0x004C, TLV type 0x12). A 25-byte body is the
     * separated / offline-finding key. A 2-byte body is a tag near its owner.
     */
    private fun apple(device: Sighting): Verdict? {
        val records = device.facts.mfgRecords.ifEmpty {
            device.manufacturerId?.let { listOf(MfgRecord(it, device.manufacturerDataHex)) } ?: emptyList()
        }
        for (rec in records) {
            if (rec.companyId != 0x004C) continue
            val bytes = hexBytes(rec.dataHex) ?: continue
            var i = 0
            while (i + 1 < bytes.size) {
                val type = bytes[i].toInt() and 0xFF
                val len = bytes[i + 1].toInt() and 0xFF
                if (type == 0x12) {
                    val protocols = listOf(Protocol.AIRTAG, Protocol.FINDMY, Protocol.DULT)
                    return Verdict(Family.APPLE_FIND_MY, protocols, nearOwner = len <= 0x02)
                }
                i += 2 + len
            }
        }
        return null
    }

    /** Pick the first protocol whose service the tag really has, in the verdict's order. */
    fun pick(order: List<Protocol>, services: Set<UUID>): Protocol? =
        order.firstOrNull { command(it).service in services }

    /** Read a DULT indication. Null when it is not one of ours. */
    fun dultIndication(value: ByteArray): Pair<Int, Int?>? {
        if (value.size < 2) return null
        val op = (value[0].toInt() and 0xFF) or ((value[1].toInt() and 0xFF) shl 8)
        val status = if (value.size >= 6) {
            (value[4].toInt() and 0xFF) or ((value[5].toInt() and 0xFF) shl 8)
        } else {
            null
        }
        return op to status
    }

    private fun sig16(id: Int): UUID = UUID.fromString("%08X-0000-1000-8000-00805F9B34FB".format(id))

    private fun firstByte(hex: String): Int? = hexBytes(hex)?.firstOrNull()?.toInt()?.and(0xFF)

    private fun uuid16(uuid: String): Int? {
        val hex = uuid.filter { it.isLetterOrDigit() }.uppercase()
        return when {
            hex.length == 4 -> hex.toIntOrNull(16)
            hex.length == 8 && hex.startsWith("0000") -> hex.substring(4, 8).toIntOrNull(16)
            hex.length == 32 && hex.startsWith("0000") && hex.endsWith("00001000800000805F9B34FB") ->
                hex.substring(4, 8).toIntOrNull(16)
            else -> null
        }
    }

    private fun hexBytes(hex: String): ByteArray? {
        val h = hex.filter { it.isLetterOrDigit() }
        if (h.isEmpty() || h.length % 2 != 0) return null
        return runCatching { ByteArray(h.length / 2) { i -> h.substring(i * 2, i * 2 + 2).toInt(16).toByte() } }.getOrNull()
    }
}
