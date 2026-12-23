package com.redonecollective.sitr.data

import com.redonecollective.sitr.domain.sdr.Locate
import com.redonecollective.sitr.domain.sdr.LocateTarget
import com.redonecollective.sitr.domain.sdr.LocateView
import com.redonecollective.sitr.domain.sdr.SignalLocator

/** Keeps a receiver on one signal and reads its strength until told to stop. Used by both apps. */
class SdrLocator(private val radio: SdrSource, hackRf: Boolean, first: LocateTarget) {
    private val setup = Locate.setup(hackRf, first)
    private val locator = SignalLocator(setup, first)
    @Volatile private var next: LocateTarget? = null
    val view: LocateView get() = locator.view

    /** Follows another signal without stopping. The same receiver setup is kept, so use it for clicks on the live view. */
    fun follow(t: LocateTarget) { next = t }

    fun run(active: () -> Boolean, onView: (LocateView) -> Unit = {}) {
        val buf = ByteArray(setup.blockBytes)
        val scratch = ByteArray(64 * 1024)
        // Samples from before the tuner settled: a twentieth of a second.
        val settle = setup.cfg.sampleRate / 20 * 2
        var center = 0L
        var gain = -1
        radio.setSampleRate(setup.cfg.sampleRate)
        while (active()) {
            next?.let { next = null; locator.aim(it) }
            if (locator.centerHz != center || locator.gainTenthDb != gain) {
                center = locator.centerHz
                gain = locator.gainTenthDb
                radio.setFrequency(center)
                radio.setGain(false, gain)
                radio.skip(settle, scratch)
            }
            radio.readFully(buf)
            if (!active()) return
            locator.feed(buf)
            onView(locator.view)
        }
    }
}
