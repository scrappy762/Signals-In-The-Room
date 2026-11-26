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

    /** Where an entry comes from, so reports can say which list matched. */
    enum class Source(val label: String) {
        GUIDE("frequency guide"),
        RED_ONE("Red One list"),
    }

    /** Kinds of Red One additions, which change how a hit is scored. */
    enum class Kind {
        /** Phone-to-tower uplink: phones, and cellular bugs and trackers, transmit here in bursts. */
        CELL_UPLINK,
        /** Analog video and camera links. */
        VIDEO,
        /** DECT cordless audio: baby monitors and DECT bugs. */
        DECT,
        /** GPS/GNSS band: narrow is satellites, wide energy can be a jammer. */
        GNSS,
    }

    data class Band(
        /** The guide author's own band name (not ITU). */
        val name: String,
        val startHz: Long,
        val endHz: Long,
        val threat: Threat,
        val expect: String,
        val source: Source = Source.GUIDE,
        val kind: Kind? = null,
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

    data class InnocentSource(
        val startHz: Long,
        val endHz: Long,
        val source: String,
        val from: Source = Source.GUIDE,
    )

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
        // Red One Collective additions: common indoor emitters the guide does not list. US allocations.
        InnocentSource(mhz(0.110), mhz(0.205), "Qi wireless phone chargers", Source.RED_ONE),
        InnocentSource(mhz(0.124), mhz(0.135), "RFID badge and door readers (125/134 kHz)", Source.RED_ONE),
        InnocentSource(mhz(13.553), mhz(13.567), "NFC/RFID readers (13.56 MHz)", Source.RED_ONE),
        InnocentSource(mhz(216.0), mhz(217.0), "Assistive-listening systems", Source.RED_ONE),
        InnocentSource(mhz(319.4), mhz(319.6), "Interlogix/GE alarm sensors", Source.RED_ONE),
        InnocentSource(mhz(344.9), mhz(345.1), "Honeywell 5800 alarm sensors", Source.RED_ONE),
        InnocentSource(mhz(470.0), mhz(608.0), "Wireless microphones and digital TV", Source.RED_ONE),
        InnocentSource(mhz(941.0), mhz(960.0), "Licensed pro wireless microphones", Source.RED_ONE),
        InnocentSource(mhz(1435.0), mhz(1525.0), "Licensed pro wireless microphones, aeronautical telemetry", Source.RED_ONE),
        InnocentSource(mhz(1175.4), mhz(1177.5), "GPS/Galileo L5", Source.RED_ONE),
    )

    /**
     * Red One Collective additions: modern bug bands the guide predates (cellular uplinks, DECT,
     * 1.2 and 5.8 GHz video) and GPS jammer watch. Kept apart from [bands] so the guide stays as written.
     * US allocations from general knowledge; verify against the FCC tables.
     */
    val additions: List<Band> = listOf(
        Band("600 MHz cellular uplink (B71)", mhz(663.0), mhz(698.0), Threat.HIGH, "Phones and cellular bugs/trackers transmit here", Source.RED_ONE, Kind.CELL_UPLINK),
        Band("700 MHz cellular uplink (B12/B17)", mhz(699.0), mhz(716.0), Threat.HIGH, "Phones and cellular bugs/trackers transmit here", Source.RED_ONE, Kind.CELL_UPLINK),
        Band("700 MHz cellular uplink (B13)", mhz(777.0), mhz(787.0), Threat.HIGH, "Phones and cellular bugs/trackers transmit here", Source.RED_ONE, Kind.CELL_UPLINK),
        Band("700 MHz FirstNet uplink (B14)", mhz(788.0), mhz(798.0), Threat.HIGH, "Public-safety LTE and cellular devices transmit here", Source.RED_ONE, Kind.CELL_UPLINK),
        Band("850 MHz cellular uplink (B5)", mhz(824.0), mhz(849.0), Threat.HIGH, "Phones and cellular bugs/trackers transmit here, including older GSM bugs", Source.RED_ONE, Kind.CELL_UPLINK),
        Band("1.2 GHz analog video", mhz(1080.0), mhz(1360.0), Threat.HIGH, "Analog FPV and covert video transmitters", Source.RED_ONE, Kind.VIDEO),
        Band("AWS cellular uplink (B4/B66)", mhz(1710.0), mhz(1780.0), Threat.HIGH, "Phones and cellular bugs/trackers transmit here", Source.RED_ONE, Kind.CELL_UPLINK),
        Band("PCS cellular uplink (B2/B25)", mhz(1850.0), mhz(1915.0), Threat.HIGH, "Phones and cellular bugs/trackers transmit here, including older GSM bugs", Source.RED_ONE, Kind.CELL_UPLINK),
        Band("DECT 6.0", mhz(1920.0), mhz(1930.0), Threat.HIGH, "DECT cordless phones, baby monitors and DECT bugs", Source.RED_ONE, Kind.DECT),
        Band("2.5 GHz cellular (B41, shared up/down)", mhz(2496.0), mhz(2690.0), Threat.MODERATE, "5G/LTE; phones and towers share these frequencies", Source.RED_ONE, Kind.CELL_UPLINK),
        Band("C-band / CBRS 5G (shared up/down)", mhz(3450.0), mhz(3980.0), Threat.MODERATE, "5G; phones and towers share these frequencies", Source.RED_ONE, Kind.CELL_UPLINK),
        Band("5.8 GHz analog video", mhz(5645.0), mhz(5945.0), Threat.EXTREME, "Analog FPV and covert cameras, as common as 2.4 GHz video", Source.RED_ONE, Kind.VIDEO),
        Band("GPS L5 jammer watch", mhz(1164.0), mhz(1189.0), Threat.MODERATE, "Wide energy here can mean a GPS jammer", Source.RED_ONE, Kind.GNSS),
        Band("GPS L2 jammer watch", mhz(1215.0), mhz(1240.0), Threat.MODERATE, "Wide energy here can mean a GPS jammer", Source.RED_ONE, Kind.GNSS),
        Band("GPS L1 jammer watch", mhz(1559.0), mhz(1610.0), Threat.MODERATE, "Wide energy here can mean a GPS jammer", Source.RED_ONE, Kind.GNSS),
    )

    /** Red One additions covering [hz]. Several can overlap one guide band. */
    fun additionsAt(hz: Long): List<Band> = additions.filter { hz in it }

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
    fun harmonicsOf(hz: Long, ppm: Double = 50.0, maxMultiple: Long = 40): List<Pair<Harmonic, Long>> =
        harmonics.mapNotNull { h ->
            val n = Math.round(hz.toDouble() / h.baseHz)
            // Past a few dozen multiples almost any frequency "matches", so the note means nothing.
            if (n < 1 || n > maxMultiple) return@mapNotNull null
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
