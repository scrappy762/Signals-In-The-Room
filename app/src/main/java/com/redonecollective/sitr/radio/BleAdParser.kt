package com.redonecollective.sitr.radio

import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import android.os.Build
import android.util.SparseArray
import com.redonecollective.sitr.domain.AdvPayloadDecoder
import com.redonecollective.sitr.domain.BleAdBytes
import com.redonecollective.sitr.domain.Bthome
import com.redonecollective.sitr.domain.Matter
import com.redonecollective.sitr.domain.MfgRecord
import com.redonecollective.sitr.domain.RadioFacts
import com.redonecollective.sitr.domain.ServiceDataRecord
import com.redonecollective.sitr.domain.Sidewalk
import com.redonecollective.sitr.domain.toHexUpper

object BleAdParser {
    fun facts(result: ScanResult): RadioFacts {
        val record = result.scanRecord
        val parsed = parse(record?.bytes)
        val mfg = parsed.mfg.ifEmpty { manufacturerRecords(record) }
        val serviceData = parsed.serviceData.ifEmpty { serviceDataRecords(record) }
        val flags = parsed.flags ?: record?.advertiseFlags?.takeIf { it >= 0 }
        val txAdv = parsed.txPower ?: record?.txPowerLevel?.takeIf { it != Integer.MIN_VALUE }
        val txScan = if (Build.VERSION.SDK_INT >= 26) {
            result.txPower.takeIf { it != ScanResult.TX_POWER_NOT_PRESENT }
        } else null
        val interval = parsed.advertisingIntervalMs
        val periodic = if (Build.VERSION.SDK_INT >= 26) {
            val raw = result.periodicAdvertisingInterval
            if (raw > 0) raw * 1.25 else null
        } else null
        val deviceClass = parsed.deviceClass ?: result.device?.bluetoothClass?.let { btClass24(it) }
        return RadioFacts(
            txPowerDbm = txScan ?: txAdv,
            advFlags = flags,
            appearance = parsed.appearance,
            addressType = addressTypeOf(result.device),
            advertisingIntervalMs = interval,
            periodicIntervalMs = periodic,
            connectable = if (Build.VERSION.SDK_INT >= 26) result.isConnectable else null,
            primaryPhy = if (Build.VERSION.SDK_INT >= 26) phyName(result.primaryPhy) else null,
            secondaryPhy = if (Build.VERSION.SDK_INT >= 26) phyName(result.secondaryPhy) else null,
            deviceClass = deviceClass,
            mfgRecords = mfg,
            serviceData = serviceData,
            homekit = AdvPayloadDecoder.homekitFacts(mfg),
            matter = Matter.read(serviceData),
            sidewalk = Sidewalk.read(mfg, parsed.uuids),
            bthome = Bthome.read(serviceData),
        )
    }

    fun parse(bytes: ByteArray?): BleAdBytes.Parsed = BleAdBytes.parse(bytes)

    fun flagsLabel(flags: Int): String = buildList {
        if (flags and 0x01 != 0) add("LE Limited Discoverable")
        if (flags and 0x02 != 0) add("LE General Discoverable")
        if (flags and 0x04 != 0) add("BR/EDR not supported")
        if (flags and 0x08 != 0) add("Simultaneous LE + BR/EDR (Controller)")
        if (flags and 0x10 != 0) add("Simultaneous LE + BR/EDR (Host)")
        if (isEmpty()) add("0x%02X".format(flags))
    }.joinToString(", ")

    fun mfgDecodedFields(record: MfgRecord): List<Pair<String, String>> =
        com.redonecollective.sitr.domain.AdvPayloadDecoder.decodeManufacturer(record).map { it.label to it.value }

    private fun manufacturerRecords(record: ScanRecord?): List<MfgRecord> {
        val data: SparseArray<ByteArray> = record?.manufacturerSpecificData ?: return emptyList()
        if (data.size() == 0) return emptyList()
        val out = ArrayList<MfgRecord>(data.size())
        for (i in 0 until data.size()) {
            val id = data.keyAt(i)
            val bytes = data.valueAt(i) ?: ByteArray(0)
            out += MfgRecord(id, bytes.toHexUpper())
        }
        return out
    }

    private fun serviceDataRecords(record: ScanRecord?): List<ServiceDataRecord> {
        val map = record?.serviceData ?: return emptyList()
        if (map.isEmpty()) return emptyList()
        return map.map { (uuid, bytes) ->
            ServiceDataRecord(uuid.toString().uppercase(), (bytes ?: ByteArray(0)).toHexUpper())
        }
    }

    private fun btClass24(cls: BluetoothClass): Int? {
        val major = cls.majorDeviceClass
        val device = cls.deviceClass
        if (major == 0 && device == 0) return null
        var service = 0
        val bits = intArrayOf(
            BluetoothClass.Service.LIMITED_DISCOVERABILITY,
            BluetoothClass.Service.POSITIONING,
            BluetoothClass.Service.NETWORKING,
            BluetoothClass.Service.RENDER,
            BluetoothClass.Service.CAPTURE,
            BluetoothClass.Service.OBJECT_TRANSFER,
            BluetoothClass.Service.AUDIO,
            BluetoothClass.Service.TELEPHONY,
            BluetoothClass.Service.INFORMATION,
        )
        val shifts = intArrayOf(13, 16, 17, 18, 19, 20, 21, 22, 23)
        for (i in bits.indices) {
            if (cls.hasService(bits[i])) service = service or (1 shl shifts[i])
        }
        // Android deviceClass already includes major+minor in the low bits used by the stack.
        return (device and 0x1FFC) or service
    }

    private fun phyName(phy: Int): String? = when (phy) {
        ScanResult.PHY_UNUSED -> null
        1 -> "LE 1M"
        2 -> "LE 2M"
        3 -> "LE Coded"
        else -> "PHY $phy"
    }

    private fun addressTypeOf(device: BluetoothDevice?): String? {
        if (device == null) return null
        // BluetoothDevice.getAddressType() is API 35. The ADDRESS_TYPE_*
        // constants exist earlier; calling the getter on 12–14 is a
        // NoSuchMethodError on the scan callback and kills the process.
        if (Build.VERSION.SDK_INT < 35) return null
        return when (device.addressType) {
            BluetoothDevice.ADDRESS_TYPE_PUBLIC -> "Public"
            BluetoothDevice.ADDRESS_TYPE_RANDOM -> "Random"
            BluetoothDevice.ADDRESS_TYPE_UNKNOWN -> "Unknown"
            BluetoothDevice.ADDRESS_TYPE_ANONYMOUS -> "Anonymous"
            else -> "Type ${device.addressType}"
        }
    }
}
