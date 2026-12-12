package com.redonecollective.sitr.radio

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.redonecollective.sitr.domain.TrackerRing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Makes a separated tracker play its sound. This is the only code in SITR that
 * transmits: it opens one Bluetooth LE connection to the tag, writes one
 * command, and closes the connection when the tag is done or after 30 s.
 *
 * One ring at a time. Scanning keeps running.
 */
class TrackerRinger(private val context: Context) {
    enum class Phase { IDLE, CONNECTING, RINGING, DONE, REFUSED, NO_SERVICE, FAILED, NO_PERMISSION }

    data class State(
        val key: String? = null,
        val phase: Phase = Phase.IDLE,
        val protocol: TrackerRing.Protocol? = null,
    ) {
        val busy: Boolean get() = phase == Phase.CONNECTING || phase == Phase.RINGING
    }

    private val main = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private var gatt: BluetoothGatt? = null
    private var order: List<TrackerRing.Protocol> = emptyList()
    private var picked: TrackerRing.Protocol? = null
    private var characteristic: BluetoothGattCharacteristic? = null
    private val timeout = Runnable { finish(if (_state.value.phase == Phase.RINGING) Phase.DONE else Phase.FAILED) }

    @SuppressLint("MissingPermission")
    fun ring(key: String, mac: String, protocols: List<TrackerRing.Protocol>) {
        if (_state.value.busy) return
        if (!RadioPermissions.canConnect(context)) {
            _state.value = State(key, Phase.NO_PERMISSION)
            return
        }
        val adapter: BluetoothAdapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)
            ?.adapter ?: run {
            _state.value = State(key, Phase.FAILED)
            return
        }
        val device: BluetoothDevice = runCatching { adapter.getRemoteDevice(mac.uppercase()) }.getOrNull() ?: run {
            _state.value = State(key, Phase.FAILED)
            return
        }
        order = protocols
        picked = null
        characteristic = null
        _state.value = State(key, Phase.CONNECTING)
        main.postDelayed(timeout, TrackerRing.CONNECT_TIMEOUT_MS)
        gatt = runCatching {
            device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        }.getOrNull()
        if (gatt == null) finish(Phase.FAILED)
    }

    /** Stop the sound where the protocol has a stop command, then close. */
    @SuppressLint("MissingPermission")
    fun stop() {
        val g = gatt
        val c = characteristic
        val p = picked
        val stop = p?.let { TrackerRing.command(it).stop }
        if (g != null && c != null && stop != null && _state.value.phase == Phase.RINGING) {
            write(g, c, stop)
            main.postDelayed({ finish(Phase.DONE) }, 600)
        } else {
            finish(if (_state.value.phase == Phase.RINGING) Phase.DONE else Phase.IDLE)
        }
    }

    fun clear() {
        if (!_state.value.busy) _state.value = State()
    }

    @SuppressLint("MissingPermission")
    private fun finish(phase: Phase) {
        main.removeCallbacks(timeout)
        val g = gatt
        gatt = null
        characteristic = null
        runCatching { g?.disconnect() }
        runCatching { g?.close() }
        val key = _state.value.key
        _state.value = State(key, phase, picked)
    }

    @SuppressLint("MissingPermission")
    private fun write(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray): Boolean {
        val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeCharacteristic(c, value, type) == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run {
                c.writeType = type
                c.value = value
                g.writeCharacteristic(c)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendStart(g: BluetoothGatt) {
        val p = picked ?: return finish(Phase.NO_SERVICE)
        val c = characteristic ?: return finish(Phase.NO_SERVICE)
        if (!write(g, c, TrackerRing.command(p).start)) finish(Phase.FAILED)
    }

    private val callback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            main.post {
                if (g != gatt) return@post
                when {
                    newState == BluetoothProfile.STATE_CONNECTED -> {
                        if (!g.discoverServices()) finish(Phase.FAILED)
                    }
                    newState == BluetoothProfile.STATE_DISCONNECTED -> {
                        // An AirTag hangs up when its sound ends.
                        finish(if (_state.value.phase == Phase.RINGING) Phase.DONE else Phase.FAILED)
                    }
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            main.post {
                if (g != gatt) return@post
                val services = g.services.map { it.uuid }.toSet()
                val p = TrackerRing.pick(order, services) ?: return@post finish(Phase.NO_SERVICE)
                val cmd = TrackerRing.command(p)
                val c = g.getService(cmd.service)?.getCharacteristic(cmd.characteristic)
                    ?: return@post finish(Phase.NO_SERVICE)
                picked = p
                characteristic = c
                val cccd = c.getDescriptor(TrackerRing.CCCD)
                val indicate = c.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0
                if (cccd != null && indicate && g.setCharacteristicNotification(c, true)) {
                    // Ask for Command_Response before the start, so a refusal can be read.
                    val on = BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                    val queued = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        g.writeDescriptor(cccd, on) == BluetoothGatt.GATT_SUCCESS
                    } else {
                        @Suppress("DEPRECATION")
                        run {
                            cccd.value = on
                            g.writeDescriptor(cccd)
                        }
                    }
                    if (!queued) sendStart(g)
                } else {
                    sendStart(g)
                }
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            main.post { if (g == gatt) sendStart(g) }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            main.post {
                if (g != gatt) return@post
                if (status != BluetoothGatt.GATT_SUCCESS) return@post finish(Phase.FAILED)
                if (_state.value.phase == Phase.CONNECTING) {
                    _state.value = _state.value.copy(phase = Phase.RINGING, protocol = picked)
                    main.removeCallbacks(timeout)
                    main.postDelayed(timeout, TrackerRing.RING_MAX_MS)
                }
            }
        }

        @Deprecated("Android 12 and older")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val value = c.value ?: return
            onIndication(g, value)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            onIndication(g, value)
        }

        private fun onIndication(g: BluetoothGatt, value: ByteArray) {
            main.post {
                if (g != gatt) return@post
                val (op, status) = TrackerRing.dultIndication(value) ?: return@post
                when (op) {
                    TrackerRing.OP_COMMAND_RESPONSE -> if (status != null && status != 0) finish(Phase.REFUSED)
                    TrackerRing.OP_SOUND_COMPLETED -> finish(Phase.DONE)
                }
            }
        }
    }
}
