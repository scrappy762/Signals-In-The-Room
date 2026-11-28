package com.redonecollective.sitr.ui

import android.content.Context
import com.redonecollective.sitr.data.NetworkScanner
import com.redonecollective.sitr.domain.NetReport
import com.redonecollective.sitr.domain.net.NetworkCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class NetUi(
    val joined: NetworkCheck.NetInfo? = null,
    val running: Boolean = false,
    val progress: Float = 0f,
    val phase: String = "",
    val results: List<Pair<NetworkCheck.Host, NetworkCheck.Verdict>> = emptyList(),
    /** Network the last finished check ran on. */
    val ranOn: NetworkCheck.NetInfo? = null,
    val ranAtMs: Long = 0L,
    val seconds: Int = 0,
    val message: String? = null,
)

/**
 * Network Check for the current Sweep. Results stay in memory with the session and go into the
 * report and the emailed raw data, like the SDR sweeps.
 */
class NetworkCheckController(private val scope: CoroutineScope, context: Context) {
    private val scanner = NetworkScanner(context.applicationContext)
    private val _ui = MutableStateFlow(NetUi())
    val ui: StateFlow<NetUi> = _ui.asStateFlow()
    private var job: Job? = null
    private var hosts: List<NetworkCheck.Host> = emptyList()

    /** Re-reads the joined Wi-Fi network for the screen. */
    fun refresh() {
        _ui.update { it.copy(joined = scanner.joinedWifi()?.info) }
    }

    fun start() {
        if (job?.isActive == true) return
        val joined = scanner.joinedWifi()
        if (joined == null) {
            _ui.update { it.copy(joined = null, message = "Join the site's Wi-Fi network first, then run the check.") }
            return
        }
        val started = System.currentTimeMillis()
        _ui.update { it.copy(joined = joined.info, running = true, progress = 0f, phase = "Starting…", message = null) }
        job = scope.launch {
            try {
                val found = scanner.scan(joined) { f, phase -> _ui.update { it.copy(progress = f, phase = phase) } }
                hosts = found
                val secs = ((System.currentTimeMillis() - started) / 1000L).toInt()
                _ui.update {
                    it.copy(
                        running = false,
                        progress = 1f,
                        phase = "",
                        results = NetworkCheck.ranked(found),
                        ranOn = joined.info,
                        ranAtMs = started,
                        seconds = secs,
                        message = if (found.isEmpty()) "No other devices answered. The network may keep guests apart." else null,
                    )
                }
            } catch (e: CancellationException) {
                _ui.update { it.copy(running = false, phase = "", message = "Check stopped.") }
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(running = false, phase = "", message = "Check failed: ${e.message ?: e.javaClass.simpleName}") }
            }
        }
    }

    fun stop() {
        job?.cancel()
    }

    /** A new Sweep starts with no network results. */
    fun newSession() {
        job?.cancel()
        hosts = emptyList()
        _ui.update { NetUi(joined = it.joined) }
    }

    private fun stamp(ms: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))

    /** (title, text body, structured table) when a check has finished in this Sweep. */
    fun reportSections(): List<Triple<String, String, NetReport>> {
        val u = _ui.value
        val info = u.ranOn ?: return emptyList()
        val (text, model) = NetworkCheck.reportModel(hosts, info, stamp(u.ranAtMs), u.seconds)
        return listOf(Triple("Network Check", text, model))
    }

    /** What the Network Check contributes to the operator summary, or null when it didn't run. */
    fun operatorInput(): com.redonecollective.sitr.domain.OperatorSummary.NetInput? {
        val u = _ui.value
        val info = u.ranOn ?: return null
        return com.redonecollective.sitr.domain.OperatorSummary.NetInput(
            network = info.ssid?.takeIf { it.isNotBlank() } ?: "the joined Wi-Fi",
            devices = u.results.size,
            cameraLike = u.results.filter { it.second.camera }.map { (h, _) -> "${h.ip} \u00b7 ${NetworkCheck.nameOf(h)}" },
        )
    }

    /** Raw results for the email, or null when no check has run. */
    fun csv(): String? {
        val info = _ui.value.ranOn ?: return null
        return NetworkCheck.csv(hosts, info)
    }
}
