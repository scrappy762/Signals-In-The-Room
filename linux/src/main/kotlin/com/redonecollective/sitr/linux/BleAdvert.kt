package com.redonecollective.sitr.linux

import com.redonecollective.sitr.domain.AdvPayloadDecoder
import com.redonecollective.sitr.domain.BleAdBytes
import com.redonecollective.sitr.domain.Bthome
import com.redonecollective.sitr.domain.Matter
import com.redonecollective.sitr.domain.Observation
import com.redonecollective.sitr.domain.RadioFacts
import com.redonecollective.sitr.domain.RadioKind
import com.redonecollective.sitr.domain.Sidewalk
import com.redonecollective.sitr.domain.toHexUpper

/** Turns the helper's Bluetooth records into the same observation the Android app feeds its signature matcher. */
object BleAdvert {
    private const val HEAD = 13

    fun parse(b: ByteArray, now: Long): Observation? {
        if (b.size < HEAD) return null
        val flags = (b[0].toInt() and 0xFF) or ((b[1].toInt() and 0xFF) shl 8)
        val addressType = b[2].toInt() and 0xFF
        if (addressType == 0xFF) return null // An anonymous advertisement has no address to list.
        val mac = (8 downTo 3).joinToString(":") { "%02X".format(b[it]) }
        val txPower = b[11].toInt()
        val rssi = b[12].toInt()
        val data = b.copyOfRange(HEAD, b.size)
        val ad = BleAdBytes.parse(data)
        val facts = RadioFacts(
            txPowerDbm = txPower.takeIf { it != 127 } ?: ad.txPower,
            advFlags = ad.flags,
            appearance = ad.appearance,
            addressType = if (addressType and 1 == 0) "Public" else "Random",
            advertisingIntervalMs = ad.advertisingIntervalMs,
            connectable = flags and 0x01 != 0,
            primaryPhy = phy(b[9].toInt()),
            secondaryPhy = phy(b[10].toInt()),
            deviceClass = ad.deviceClass,
            mfgRecords = ad.mfg,
            serviceData = ad.serviceData,
            homekit = AdvPayloadDecoder.homekitFacts(ad.mfg),
            matter = Matter.read(ad.serviceData),
            sidewalk = Sidewalk.read(ad.mfg, ad.uuids),
            bthome = Bthome.read(ad.serviceData),
        )
        val mfg = ad.mfg.firstOrNull()
        return Observation(
            kind = RadioKind.BLE,
            mac = mac,
            name = ad.localName.orEmpty(),
            rssi = rssi,
            channel = 0,
            frequencyMhz = 0,
            hiddenSsid = false,
            serviceUuids = (ad.uuids + ad.serviceData.map { it.uuid }).distinct(),
            manufacturerId = mfg?.companyId,
            manufacturerDataHex = mfg?.dataHex.orEmpty(),
            rawHex = data.toHexUpper().take(1024),
            extras = "",
            at = now,
            facts = facts,
        )
    }

    private fun phy(n: Int): String? = when (n) {
        1 -> "LE 1M"
        2 -> "LE 2M"
        3 -> "LE Coded"
        else -> null
    }
}
