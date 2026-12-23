package com.redonecollective.sitr.domain

import java.util.UUID

/** Reads the raw bytes of a Bluetooth LE advertisement. Shared by the Android and Linux apps. */
object BleAdBytes {
    data class Parsed(
        val flags: Int? = null,
        val txPower: Int? = null,
        val appearance: Int? = null,
        val advertisingIntervalMs: Double? = null,
        val deviceClass: Int? = null,
        val localName: String? = null,
        val mfg: List<MfgRecord> = emptyList(),
        val serviceData: List<ServiceDataRecord> = emptyList(),
        val uuids: List<String> = emptyList(),
    )

    fun parse(bytes: ByteArray?): Parsed {
        if (bytes == null || bytes.isEmpty()) return Parsed()
        var flags: Int? = null
        var txPower: Int? = null
        var appearance: Int? = null
        var interval: Double? = null
        var deviceClass: Int? = null
        var localName: String? = null
        val mfg = ArrayList<MfgRecord>(2)
        val serviceData = ArrayList<ServiceDataRecord>(2)
        val uuids = ArrayList<String>(4)
        var i = 0
        while (i < bytes.size) {
            val len = bytes[i].toInt() and 0xFF
            if (len == 0) break
            if (i + len >= bytes.size) break
            val type = bytes[i + 1].toInt() and 0xFF
            val start = i + 2
            val end = i + 1 + len
            val data = bytes.copyOfRange(start, end)
            when (type) {
                0x01 -> if (data.isNotEmpty()) flags = data[0].toInt() and 0xFF
                0x02, 0x03, 0x14 -> uuids += uuid16List(data)
                0x04, 0x05, 0x1F -> uuids += uuid32List(data)
                0x06, 0x07, 0x15 -> uuids += uuid128List(data)
                0x08, 0x09 -> {
                    val n = utf8Name(data)
                    if (n.isNotEmpty() && (type == 0x09 || localName == null)) localName = n
                }
                0x0A -> if (data.isNotEmpty()) txPower = data[0].toByte().toInt()
                0x0D -> if (data.size >= 3) {
                    deviceClass = (data[0].toInt() and 0xFF) or
                        ((data[1].toInt() and 0xFF) shl 8) or
                        ((data[2].toInt() and 0xFF) shl 16)
                }
                0x16 -> if (data.size >= 2) {
                    val uuid = "%02X%02X".format(data[1].toInt() and 0xFF, data[0].toInt() and 0xFF)
                    serviceData += ServiceDataRecord(uuid, data.copyOfRange(2, data.size).toHexUpper())
                }
                0x19 -> if (data.size >= 2) {
                    appearance = (data[0].toInt() and 0xFF) or ((data[1].toInt() and 0xFF) shl 8)
                }
                0x1A -> if (data.size >= 2) {
                    val units = (data[0].toInt() and 0xFF) or ((data[1].toInt() and 0xFF) shl 8)
                    interval = units * 0.625
                }
                0x20 -> if (data.size >= 4) {
                    val uuid = "%02X%02X%02X%02X".format(
                        data[3].toInt() and 0xFF, data[2].toInt() and 0xFF,
                        data[1].toInt() and 0xFF, data[0].toInt() and 0xFF,
                    )
                    serviceData += ServiceDataRecord(uuid, data.copyOfRange(4, data.size).toHexUpper())
                }
                0x21 -> if (data.size >= 16) {
                    val uuid = uuidFromLe(data.copyOfRange(0, 16))
                    serviceData += ServiceDataRecord(uuid, data.copyOfRange(16, data.size).toHexUpper())
                }
                0xFF -> if (data.size >= 2) {
                    val id = (data[0].toInt() and 0xFF) or ((data[1].toInt() and 0xFF) shl 8)
                    mfg += MfgRecord(id, data.copyOfRange(2, data.size).toHexUpper())
                }
            }
            i += len + 1
        }
        return Parsed(flags, txPower, appearance, interval, deviceClass, localName, mfg, serviceData, uuids.distinct())
    }

    private fun utf8Name(data: ByteArray): String {
        if (data.isEmpty()) return ""
        return data.toString(Charsets.UTF_8)
            .trim()
            .trim('\u0000')
            .map { if (it.isISOControl()) ' ' else it }
            .joinToString("")
            .trim()
            .take(48)
    }

    private fun uuid16List(data: ByteArray): List<String> =
        data.toList().chunked(2).mapNotNull { pair ->
            if (pair.size < 2) null
            else "%02X%02X".format(pair[1].toInt() and 0xFF, pair[0].toInt() and 0xFF)
        }

    private fun uuid32List(data: ByteArray): List<String> =
        data.toList().chunked(4).mapNotNull { pair ->
            if (pair.size < 4) null
            else "%02X%02X%02X%02X".format(
                pair[3].toInt() and 0xFF, pair[2].toInt() and 0xFF,
                pair[1].toInt() and 0xFF, pair[0].toInt() and 0xFF,
            )
        }

    private fun uuid128List(data: ByteArray): List<String> =
        data.toList().chunked(16).mapNotNull { pair ->
            if (pair.size < 16) null else uuidFromLe(pair.toByteArray())
        }

    private fun uuidFromLe(le: ByteArray): String {
        val be = ByteArray(16)
        for (i in 0 until 16) be[i] = le[15 - i]
        val hi = ((be[0].toLong() and 0xFF) shl 56) or ((be[1].toLong() and 0xFF) shl 48) or
            ((be[2].toLong() and 0xFF) shl 40) or ((be[3].toLong() and 0xFF) shl 32) or
            ((be[4].toLong() and 0xFF) shl 24) or ((be[5].toLong() and 0xFF) shl 16) or
            ((be[6].toLong() and 0xFF) shl 8) or (be[7].toLong() and 0xFF)
        val lo = ((be[8].toLong() and 0xFF) shl 56) or ((be[9].toLong() and 0xFF) shl 48) or
            ((be[10].toLong() and 0xFF) shl 40) or ((be[11].toLong() and 0xFF) shl 32) or
            ((be[12].toLong() and 0xFF) shl 24) or ((be[13].toLong() and 0xFF) shl 16) or
            ((be[14].toLong() and 0xFF) shl 8) or (be[15].toLong() and 0xFF)
        return UUID(hi, lo).toString().uppercase()
    }
}
