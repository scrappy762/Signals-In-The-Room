package com.redonecollective.sitr.domain.assist

/**
 * What each kind of flag means, in everyday words. A small model asked to explain "ONVIF" from memory is vague or
 * wrong, so it is given this to put into sentences.
 */
object PlainNotes {
    class Note(val meaning: String, val ordinary: String, val check: String)

    /** The first match wins, so the more specific come first. */
    private val NOTES = listOf(
        "ONVIF|RTSP|camera company|camera signature|live video" to Note(
            "It behaves like a network camera: it answers the way cameras do when asked for video.",
            "a security camera, video doorbell or baby monitor in or near the building",
            "Ask who looks after the cameras for a list and compare. Look for a lens facing the room, on shelves, in smoke detectors, clocks and chargers. Unplug a suspect and see whether it leaves the network.",
        ),
        "Find My tracker" to Note(
            "It is a small location tracker, such as an AirTag, that is not near its owner's phone.",
            "keys, a bag or luggage left behind by a visitor or a member of staff",
            "Walk toward the stronger signal and check bags, coats, furniture and vehicles. An iPhone held against an AirTag shows its serial number.",
        ),
        "tracker signature" to Note(
            "It is a small location tracker of the kind put on keys and bags.",
            "a tracker on someone's keys, wallet or bag",
            "Ask who carries one. Then walk toward the stronger signal and check bags, coats, furniture and vehicles.",
        ),
        "surveillance equipment signature" to Note(
            "Its broadcast matches equipment made for surveillance.",
            "equipment used by the building's own security staff or by police nearby",
            "Ask building security what they use. Then walk toward the stronger signal and search that spot by hand.",
        ),
        "attack tool signature" to Note(
            "Its broadcast matches a tool used to test or attack wireless networks.",
            "a gadget owned by a hobbyist or a security tester",
            "Ask whether a security test is under way. Then walk toward the stronger signal and look for a small gadget with a battery or USB power.",
        ),
        "drone signature" to Note("Its broadcast matches a drone or its controller.", "a hobby drone nearby or in storage", "Look outside and near windows, then ask whether anyone on site owns one."),
        "Wearable that can record|can record or relay" to Note(
            "It is a wearable, such as smart glasses or a body camera, that can record.",
            "smart glasses or a camera worn by someone on site", "Ask the people present, then repeat the capture after they have left the room.",
        ),
        "Long-range data radio" to Note(
            "It is a radio that can send small amounts of data a long way without Wi-Fi.",
            "a sensor, a meter or a hobby radio", "Walk toward the stronger signal and look for a small box with an antenna.",
        ),
        "beacon" to Note("It sends out a fixed signal, as beacons in shops and offices do.", "a beacon used for navigation, stock or room booking", "Walk toward the stronger signal and find what it is built into."),
        "near copy of the client network|impostor" to Note(
            "Its network name imitates the client's own network, which can trick people into joining it.",
            "a wrongly set up or replaced access point",
            "Ask the IT contact for a list of access points and compare. Walk toward the stronger signal and find the box.",
        ),
        "bare Wi-Fi module" to Note(
            "It is built on a cheap Wi-Fi part sold to makers of gadgets.",
            "a smart plug, light, sensor or other home gadget",
            "Walk toward the stronger signal and look at plugs, lights and anything on USB power. Unplug a suspect and see whether the signal stops.",
        ),
        "hides its name" to Note("It is a strong Wi-Fi network that does not show its name.", "a printer, a staff network or a neighbor's equipment", "Ask the IT contact whether it is theirs, then walk toward the stronger signal."),
        "Peer-to-peer" to Note("Devices are linked to each other directly and not through a normal access point.", "a printer or an older device set up that way", "Check printers and older equipment first, then walk toward the stronger signal."),
        "Knows the client network" to Note(
            "It is looking for the client's network by name, so it has probably joined it before, but it did not join during the survey.",
            "a laptop or phone of a member of staff that is asleep or out of range", "Ask the IT contact whether it is one of theirs, then walk toward the stronger signal.",
        ),
        "Maker could not be identified" to Note(
            "Every device sends an address that normally shows which company made it. This one matches no known company.",
            "a newer or lesser-known phone, computer or gadget",
            "Ask the IT contact to look it up in the router's list of devices. If nobody knows it, walk toward the stronger signal.",
        ),
        "kHz|pest repellers|tones" to Note(
            "It is a steady sound too high for people to hear.",
            "a pest repeller, a motion sensor, a power supply or a screen", "Switch off chargers, screens and repellers one at a time and see whether the sound stops.",
        ),
    ).map { (p, n) -> Regex(p, RegexOption.IGNORE_CASE) to n }

    private val RADIO = Note(
        "It is a radio transmission on a frequency that simple transmitters, including some listening devices, can use.",
        "", "Switch off or remove the ordinary sources one at a time and see whether the signal stops. Use Find it, walk toward the stronger signal and search that spot by hand.",
    )
    private val OTHER = Note("Something about its signal stood out from the rest.", "ordinary equipment in or near the building", "Walk toward the stronger signal and find what is sending it.")
    private val LIKELY = Regex("likely innocent: ([^·.]+)")

    /** [source] is the kind of radio and [why] is the technical reason for the flag. */
    fun of(source: String, why: String): Note {
        if (source == "RF") return Note(RADIO.meaning, LIKELY.find(why)?.groupValues?.get(1)?.replace(" (Red One list)", "")?.trim()?.replaceFirstChar { it.lowercase() } ?: "a licensed radio, a remote control or a wireless sensor", RADIO.check)
        return NOTES.firstOrNull { it.first.containsMatchIn(why) }?.second ?: OTHER
    }
}
