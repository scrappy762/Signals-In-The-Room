package com.redonecollective.sitr.ui

import android.content.Context
import com.redonecollective.sitr.data.SdrStore
import com.redonecollective.sitr.domain.sound.SoundPeak
import com.redonecollective.sitr.domain.sound.SoundResults
import com.redonecollective.sitr.domain.sound.SoundView
import com.redonecollective.sitr.domain.sound.Ultrasound
import com.redonecollective.sitr.radio.UltrasoundMic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class UltrasoundUi(
    val listening: Boolean = false,
    val mic: String = "",
    /** Another app has the microphone, so only silence arrives. */
    val silenced: Boolean = false,
    val view: SoundView? = null,
    val results: SoundResults = SoundResults(),
    val message: String? = null,
)

/** Finds and follows sound above hearing with the microphone. Keeps frequencies and levels, never sound. */
class UltrasoundController(
    private val scope: CoroutineScope,
    private val context: Context,
    private val store: SdrStore,
    private val openSitId: () -> String?,
) {
    private var job: Job? = null
    @Volatile private var meter: Ultrasound? = null

    private val _ui = MutableStateFlow(UltrasoundUi())
    val ui: StateFlow<UltrasoundUi> = _ui.asStateFlow()

    init {
        // Saved results arriving at launch, and a new or deleted sweep, replace what is on screen.
        scope.launch { store.status.map { it.resets }.distinctUntilChanged().collect { show() } }
    }

    private fun show() = _ui.update { it.copy(results = store.results().sound) }

    fun start() {
        if (_ui.value.listening) return
        val before = job
        _ui.update { it.copy(listening = true, message = null, view = null, silenced = false) }
        job = scope.launch(Dispatchers.IO) {
            // The last run may still be letting go of the microphone.
            before?.cancelAndJoin()
            try {
                store.beginScan(System.currentTimeMillis(), openSitId())
                UltrasoundMic.open(context).use { mic -> listen(mic) { isActive } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(message = e.message ?: "The microphone stopped.") }
            } finally {
                meter = null
                store.flush()
                // A run started since then owns the screen.
                if (job === coroutineContext[Job]) _ui.update { it.copy(listening = false, view = null, silenced = false) }
            }
        }
    }

    private fun listen(mic: UltrasoundMic, active: () -> Boolean) {
        val u = Ultrasound(mic.rate, 1)
        meter = u
        _ui.update { it.copy(mic = mic.name) }
        val buf = FloatArray(mic.rate / 20)
        while (active()) {
            val n = mic.read(buf)
            val silenced = mic.silenced
            u.feed(buf, n) { peaks: List<SoundPeak> ->
                val v = u.view
                // Silence from a muted microphone must not count as listening.
                if (!silenced && !v.silent && !v.clipped) {
                    store.updateSound { it.heard(peaks, System.currentTimeMillis(), u.blockSec, mic.name, v.topHz) }
                }
            }
            _ui.update { it.copy(view = u.view, silenced = silenced, results = store.results().sound) }
        }
    }

    fun stop() {
        job?.cancel()
        _ui.update { it.copy(listening = false, view = null, silenced = false) }
    }

    /** Follows one sound to its source. Null stops following. */
    fun track(hz: Int?, wide: Boolean = false) {
        meter?.track(hz, wide)
    }

    /** What was heard so far, outside or in the hallway, becomes the reference for the room. */
    fun setBaseline() = change("Baseline saved. Now listen in the room.") { it.asBaseline() }

    fun clearBaseline() = change(null) { it.copy(baseline = null, baselineSeconds = 0f, baselineMic = "", baselineTopHz = 0) }

    fun clearResults() = change(null) { it.cleared() }

    private fun change(message: String?, f: (SoundResults) -> SoundResults) {
        store.updateSound(f)
        store.saveSoon()
        show()
        _ui.update { it.copy(message = message) }
    }
}
