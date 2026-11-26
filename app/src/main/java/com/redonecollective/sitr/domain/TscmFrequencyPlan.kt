package com.redonecollective.sitr.domain

/**
 * TSCM frequency plan for the future external SDR sweep (24 MHz–1.7 GHz and 1 MHz–6 GHz receivers).
 *
 * Source: Red One Collective's "Reading the TSCM 'Low Threat' Bug Frequency Table: A Practical
 * Guide" (Nov 2026), which summarizes the tscm.com low-threat bug frequency table. Only the bands,
 * flagged channels, harmonic patterns, innocent-source notes and scan method from that guide are
 * here. The full ~2,500-channel table is not included.
 *
 * Nothing reads this yet. It is the lookup table the SDR sweep will use to rank and explain hits.
 * A hit on a listed channel is a lead, not an identification: most hits are legitimate devices.
 */
object TscmFrequencyPlan {

    /** How hard the guide says to look at a band. Wording mapped from the guide, not measured. */
    enum class Threat { EXTREME, HIGH, MODERATE, LOW }

    data class Band(
        /** The guide author's own band name (not ITU). */
        val name: String,
        val startHz: Long,
        val endHz: Long,
        val threat: Threat,
        val expect: String,
    ) {
        operator fun contains(hz: Long): Boolean = hz in startHz until endHz
    }

    enum class ChannelNote {
        /** Bare list frequency. */
        LISTED,
        /** Repeatedly found devices here. */
        HOSTILE,
        /** NTSC/PAL video timing: a camera is probably close. */
        VIDEO_TIMING,
        /** Clock or digital crystal: digital electronics, not by itself a transmitter. */
        DIGITAL_CLOCK,
        /** Known audio bug channel at L-band. */
        AUDIO_BUG,
    }

    data class Channel(
        val hz: Long,
        val note: ChannelNote = ChannelNote.LISTED,
        val label: String = "",
        /** Non-zero for a listed range, e.g. 32.6–32.8 kHz. */
        val widthHz: Long = 0,
    )

    /** A crystal and its harmonics. A hit near n × [baseHz] points at the circuit named. */
    data class Harmonic(val baseHz: Long, val name: String, val meaning: String)

    data class InnocentSource(val startHz: Long, val endHz: Long, val source: String)

    enum class Demod { NFM, WFM, WIDE_AM }

    data class Pass(val demod: Demod, val catches: String)

    data class ReceiverSlice(val startHz: Long, val endHz: Long, val note: String)

    private fun mhz(v: Double): Long = Math.round(v * 1_000_000.0)

    val bands: List<Band> = listOf(
        Band("ELF", mhz(0.015), mhz(0.1), Threat.MODERATE, "Ultrasonic audio shifting, video sync, digital recorder clocks; carrier current starts at 75 kHz"),
        Band("VLF", mhz(0.1), mhz(0.5), Threat.EXTREME, "Carrier-current bugs riding power, phone, HVAC and cable lines"),
        Band("MF", mhz(0.5), mhz(3.0), Threat.MODERATE, "More carrier current; often interferes with AM radio"),
        Band("HF-1", mhz(3.0), mhz(10.0), Threat.MODERATE, "Signals start radiating into free space; Phonex phone extenders; camera color burst"),
        Band("HF-2", mhz(10.0), mhz(20.0), Threat.MODERATE, "Busy 12–15 MHz; carrier-current video"),
        Band("HF-3", mhz(20.0), mhz(45.0), Threat.MODERATE, "Older devices; drifting wide-FM bugs at 36–39 MHz"),
        Band("HF-4", mhz(45.0), mhz(50.0), Threat.HIGH, "Most hostile at 49.500–49.875 MHz"),
        Band("VHF-1", mhz(50.0), mhz(88.0), Threat.EXTREME, "Extremely hostile 54–88 MHz, hiding near old TV channels"),
        Band("VHF-2 / FM", mhz(88.0), mhz(108.0), Threat.MODERATE, "Mostly free-running bugs; check gaps between stations for off-channel, unmodulated or no-subcarrier signals"),
        Band("VHF-3", mhz(108.0), mhz(135.0), Threat.MODERATE, "Cheap illicit bugs in the aviation band; easy to find because the band is kept quiet"),
        Band("VHF-4", mhz(135.0), mhz(150.0), Threat.HIGH, "Thousands of devices, kit bugs and ham toys"),
        Band("VHF-5", mhz(150.0), mhz(174.0), Threat.HIGH, "Very hot; wireless-mic and body-wire channels"),
        Band("VHF-6", mhz(175.0), mhz(200.0), Threat.MODERATE, "Moderately hostile; wireless mics"),
        Band("VHF-7", mhz(200.0), mhz(225.0), Threat.MODERATE, "Popular; many devices built for it"),
        Band("UHF-1", mhz(225.0), mhz(300.0), Threat.MODERATE, "Low-power SAW-resonator devices among military traffic"),
        Band("UHF-2", mhz(300.0), mhz(365.0), Threat.HIGH, "Dense with SAW devices"),
        Band("UHF-3", mhz(365.0), mhz(400.0), Threat.HIGH, "Swamped with newer, widely available devices"),
        Band("UHF-4", mhz(400.0), mhz(420.0), Threat.HIGH, "Major bug band; also command channel for 700 MHz hoppers"),
        Band("UHF-5", mhz(420.0), mhz(450.0), Threat.HIGH, "Heavy use around 433–434 MHz"),
        Band("UHF-6", mhz(450.0), mhz(500.0), Threat.MODERATE, "Busy; repeaters for long-range eavesdropping"),
        Band("UHF-7", mhz(500.0), mhz(700.0), Threat.LOW, "Less popular; low-power wireless mics"),
        Band("UHF-8", mhz(700.0), mhz(800.0), Threat.MODERATE, "Spread-spectrum and hopping devices; many wireless mics"),
        Band("UHF-9", mhz(800.0), mhz(902.0), Threat.MODERATE, "Gaps around cellular allocations; CDPD and digital modes"),
        Band("MW-1", mhz(902.0), mhz(928.0), Threat.EXTREME, "Spy-shop toys"),
        Band("MW-2", mhz(930.0), mhz(1000.0), Threat.MODERATE, "Broadcast-grade video gear"),
        Band("MW-3", mhz(1000.0), mhz(1350.0), Threat.MODERATE, "L-band video bugs; sub-milliwatt audio"),
        Band("MW-4", mhz(1350.0), mhz(1500.0), Threat.LOW, "Moderate use, easy to detect"),
        Band("MW-5", mhz(1500.0), mhz(1700.0), Threat.LOW, "Light; many scanners stop at 1.5 GHz"),
        Band("MW-6", mhz(1700.0), mhz(2000.0), Threat.MODERATE, "Wide-FM video and digital devices"),
        Band("MW-7", mhz(2000.0), mhz(2300.0), Threat.MODERATE, "Wide-FM video; news-crew gear reused for spying; 9 V cameras"),
        Band("MW-8", mhz(2400.0), mhz(2500.0), Threat.EXTREME, "Millions of video bugs with two audio subcarriers; treat the whole band as hostile"),
    )

    /** Segments the guide singles out as hottest. The 36 MHz–1.5 GHz span is the greatest audio threat. */
    val hottest: List<Pair<Long, Long>> = listOf(
        mhz(49.5) to mhz(49.9),
        mhz(135.0) to mhz(174.0),
        mhz(300.0) to mhz(320.0),
        mhz(400.0) to mhz(434.0),
        mhz(902.0) to mhz(928.0),
        mhz(2400.0) to mhz(2500.0),
    )
    val greatestAudioThreat: Pair<Long, Long> = mhz(36.0) to mhz(1500.0)

    val channels: List<Channel> = listOf(
        // ELF
        Channel(mhz(0.0157), ChannelNote.VIDEO_TIMING, "NTSC horizontal line rate"),
        Channel(mhz(0.0315), ChannelNote.VIDEO_TIMING, "NTSC line rate, 2nd harmonic"),
        Channel(mhz(0.0326), ChannelNote.DIGITAL_CLOCK, "32.768 kHz watch crystal (digital recorders)", widthHz = 200),
        Channel(mhz(0.0440)),
        Channel(mhz(0.0472), ChannelNote.VIDEO_TIMING, "NTSC line rate, 3rd harmonic"),
        Channel(mhz(0.0750), ChannelNote.LISTED, "Start of carrier current"),
        // VLF carrier current ("extremely hostile")
        Channel(mhz(0.140), ChannelNote.HOSTILE, "Carrier current"),
        Channel(mhz(0.150), ChannelNote.HOSTILE, "Carrier current"),
        Channel(mhz(0.180), ChannelNote.HOSTILE, "Carrier current"),
        Channel(mhz(0.200), ChannelNote.HOSTILE, "Carrier current"),
        Channel(mhz(0.230), ChannelNote.HOSTILE, "Carrier current"),
        Channel(mhz(0.270), ChannelNote.HOSTILE, "Carrier current"),
        Channel(mhz(0.310), ChannelNote.HOSTILE, "Carrier current"),
        Channel(mhz(0.355), ChannelNote.HOSTILE, "Carrier current"),
        // HF
        Channel(mhz(3.5795), ChannelNote.VIDEO_TIMING, "NTSC color burst"),
        Channel(mhz(37.600)),
        Channel(mhz(49.830), ChannelNote.HOSTILE),
        Channel(mhz(49.855), ChannelNote.HOSTILE),
        Channel(mhz(49.890), ChannelNote.HOSTILE),
        // VHF-4
        Channel(mhz(139.600)), Channel(mhz(140.000)), Channel(mhz(140.850)),
        Channel(mhz(143.500)), Channel(mhz(146.535)), Channel(mhz(148.005)),
        // VHF-5 wireless mic / body wire
        Channel(mhz(169.445)), Channel(mhz(169.505)), Channel(mhz(170.245)), Channel(mhz(170.305)),
        Channel(mhz(170.975)), Channel(mhz(171.045)), Channel(mhz(171.105)), Channel(mhz(171.845)),
        Channel(mhz(171.905)), Channel(mhz(173.350)),
        // VHF-6, VHF-7
        Channel(mhz(175.020)), Channel(mhz(184.850)), Channel(mhz(190.600)),
        Channel(mhz(203.000)), Channel(mhz(221.500)), Channel(mhz(224.500)),
        // UHF-2 SAW devices
        Channel(mhz(303.615)), Channel(mhz(303.825)), Channel(mhz(304.245)), Channel(mhz(304.2614)),
        Channel(mhz(310.000)), Channel(mhz(314.375)), Channel(mhz(314.850)), Channel(mhz(315.000)),
        Channel(mhz(321.985)),
        // UHF-3
        Channel(mhz(391.205)), Channel(mhz(392.728)), Channel(mhz(398.605)), Channel(mhz(399.030)),
        Channel(mhz(399.455)),
        // UHF-4
        Channel(mhz(414.980)), Channel(mhz(416.250)), Channel(mhz(416.845)), Channel(mhz(418.000)),
        // UHF-5
        Channel(mhz(420.544)), Channel(mhz(423.125)), Channel(mhz(427.125)), Channel(mhz(427.475)),
        Channel(mhz(427.825)), Channel(mhz(428.635)), Channel(mhz(429.505)), Channel(mhz(433.920)),
        Channel(mhz(439.250)),
        // UHF-6, UHF-7
        Channel(mhz(499.970)), Channel(mhz(499.975)), Channel(mhz(673.935)),
        // L-band
        Channel(mhz(1310.000)), Channel(mhz(1350.000)),
        Channel(mhz(1521.3068), ChannelNote.AUDIO_BUG, "Audio bug"),
        Channel(mhz(1572.035), ChannelNote.AUDIO_BUG, "Audio bug"),
    )

    val harmonics: List<Harmonic> = listOf(
        Harmonic(15_734, "NTSC horizontal line rate", "A video camera is running nearby"),
        Harmonic(3_579_545, "NTSC color burst", "Color video circuitry, covert video transmitter or camera"),
        Harmonic(4_433_619, "PAL color subcarrier", "Video gear built for PAL markets"),
        Harmonic(32_768, "Watch crystal", "Clock in a digital voice recorder or other digital device"),
        Harmonic(1_843_200, "Serial/UART crystal", "Digital electronics in a device"),
        Harmonic(4_096_000, "Audio/digital clock crystal", "Digital audio processing"),
    )

    /** US allocations from the guide's caveats. Verify locally. */
    val innocentSources: List<InnocentSource> = listOf(
        InnocentSource(mhz(49.83), mhz(49.89), "Baby monitors, older cordless phones, toy walkie-talkies"),
        InnocentSource(mhz(72.0), mhz(76.0), "Radio-control models, assistive listening systems"),
        InnocentSource(mhz(88.0), mhz(108.0), "FM broadcast"),
        InnocentSource(mhz(108.0), mhz(137.0), "Aircraft navigation and voice"),
        InnocentSource(mhz(144.0), mhz(148.0), "Amateur (ham) 2-meter band"),
        InnocentSource(mhz(150.0), mhz(174.0), "Business radio, public safety, marine (156.8 = channel 16), NOAA weather (162.40–162.55)"),
        InnocentSource(mhz(303.8), mhz(303.85), "Garage-door openers, car key fobs, tire-pressure sensors"),
        InnocentSource(mhz(309.9), mhz(315.1), "Garage-door openers, car key fobs, tire-pressure sensors"),
        InnocentSource(mhz(389.9), mhz(390.1), "Garage-door openers, car key fobs"),
        InnocentSource(mhz(417.9), mhz(418.1), "Key fobs, tire-pressure sensors"),
        InnocentSource(mhz(433.05), mhz(434.79), "Key fobs, weather stations, ISM devices"),
        InnocentSource(mhz(462.5), mhz(467.75), "FRS/GMRS walkie-talkies"),
        InnocentSource(mhz(470.0), mhz(800.0), "Digital TV, and since reallocation, LTE/5G cellular"),
        InnocentSource(mhz(800.0), mhz(900.0), "Cellular, trunked public-safety radio"),
        InnocentSource(mhz(902.0), mhz(928.0), "Smart meters, cordless phones, IoT sensors"),
        InnocentSource(mhz(1227.0), mhz(1228.2), "GPS L2"),
        InnocentSource(mhz(1574.4), mhz(1576.4), "GPS L1"),
        InnocentSource(mhz(2400.0), mhz(2500.0), "Wi-Fi, Bluetooth, microwave ovens"),
    )

    /** The guide's method: the same list three times, then confirm on a spectrum analyzer and sweep everything. */
    val passes: List<Pass> = listOf(
        Pass(Demod.NFM, "Most crystal-controlled audio bugs and body wires"),
        Pass(Demod.WFM, "Wide-deviation bugs and FM-band devices"),
        Pass(Demod.WIDE_AM, "Covert analog video"),
    )

    /** Up to eight receivers, each on a slice. With one radio, cover 30 MHz–1.3 GHz. */
    val receiverSplit: List<ReceiverSlice> = listOf(
        ReceiverSlice(mhz(0.0), mhz(0.5), "AC/mains carrier current"),
        ReceiverSlice(mhz(0.5), mhz(54.0), "HF"),
        ReceiverSlice(mhz(54.0), mhz(108.0), "Old VHF TV and FM broadcast; extremely dangerous segment"),
        ReceiverSlice(mhz(108.0), mhz(300.0), "Aviation and the 135–174 MHz hot zone"),
        ReceiverSlice(mhz(300.0), mhz(600.0), "SAW devices and the 400–434 MHz hot zone"),
        ReceiverSlice(mhz(600.0), mhz(902.0), "Wireless mics, cellular gaps"),
        ReceiverSlice(mhz(902.0), mhz(928.0), "Spy-shop toys"),
        ReceiverSlice(mhz(928.0), mhz(1500.0), "L-band video, sub-mW audio"),
    )
    val singleReceiverSpan: Pair<Long, Long> = mhz(30.0) to mhz(1300.0)

      /** What a phone-attached SDR can tune without extra hardware. */
    enum class Sdr(val minHz: Long, val maxHz: Long) {
        /** External SDR, 24 MHz – 1.7 GHz. */
        RANGE_24M_1_7G(mhz(24.0), mhz(1766.0)),
        /** External SDR, 1 MHz – 6 GHz. */
        RANGE_1M_6G(mhz(1.0), mhz(6000.0)),
    }

    fun bandAt(hz: Long): Band? = bands.firstOrNull { hz in it }

    /** Listed channels within [toleranceHz] of [hz]. */
    fun channelsNear(hz: Long, toleranceHz: Long = 12_500): List<Channel> =
        channels.filter { c ->
            val lo = c.hz - toleranceHz
            val hi = c.hz + c.widthHz + toleranceHz
            hz in lo..hi
        }

    fun innocentAt(hz: Long): List<InnocentSource> = innocentSources.filter { hz in it.startHz..it.endHz }

    /** Harmonic families [hz] falls on (n ≥ 1), within [ppm] parts per million. */
    fun harmonicsOf(hz: Long, ppm: Double = 50.0): List<Pair<Harmonic, Long>> =
        harmonics.mapNotNull { h ->
            val n = Math.round(hz.toDouble() / h.baseHz)
            if (n < 1) return@mapNotNull null
            val expected = n * h.baseHz
            val tol = expected * ppm / 1_000_000.0
            // Past the point where the tolerance covers the spacing, every frequency would "match".
            if (tol >= h.baseHz / 4.0) return@mapNotNull null
            if (kotlin.math.abs(hz - expected) <= tol) h to n else null
        }

    fun isHottest(hz: Long): Boolean = hottest.any { (lo, hi) -> hz in lo..hi }

    /** Bands and channels this SDR can reach. Bands below its range need an upconverter. */
    fun reachable(sdr: Sdr): List<Band> = bands.filter { it.endHz > sdr.minHz && it.startHz < sdr.maxHz }
}
