package com.redonecollective.sitr.domain

/** Copy for the Live find bar and tracker Ring. English stays here. Packs carry the other languages. */
internal object FindLines {
    val all: List<EnglishLine> = listOf(
        en("find.open", "Search and called-out filter", LanguageSlot.CONTROL),
        en("find.close", "Close search", LanguageSlot.CONTROL),
        en("find.search", "Search", LanguageSlot.CONTROL),
        en("find.hint", "MAC, part of a MAC, name or vendor", LanguageSlot.CONTROL),
        en(
            "find.mac.note",
            "Matching MAC with any separators, so a4c1 finds A4:C1:…",
            LanguageSlot.BODY,
        ),
        en("find.called.out", "Called out ({n})", LanguageSlot.CONTROL),
        en(
            "find.called.out.none",
            "No device has called out yet. Radios that raise an alert this session show here.",
            LanguageSlot.BODY,
        ),
        en("find.showing", "Showing {n} radios", LanguageSlot.CONTROL),
        en("ring.title", "Make it ring", LanguageSlot.CONTROL),
        en("ring.button", "Ring tracker", LanguageSlot.CONTROL),
        en("ring.stop", "Stop ring", LanguageSlot.CONTROL),
        en("ring.confirm.title", "Ring this tracker?", LanguageSlot.CONTROL),
        en(
            "ring.confirm.body",
            "SITR will connect to this tag over Bluetooth and ask it to play its sound. Your phone transmits while it does this. A tag only rings for a stranger while it is away from its owner.",
            LanguageSlot.BODY,
        ),
        en("ring.can", "{family}. This phone can ask it to play its sound.", LanguageSlot.BODY),
        en(
            "ring.near.owner",
            "{family}. It says it is near its owner, so it will refuse a ring from this phone. Use Hunt with Beep on.",
            LanguageSlot.BODY,
        ),
        en(
            "ring.owner.only",
            "{family}. This tag only rings for its owner. Use Hunt with Beep on to find it by signal.",
            LanguageSlot.BODY,
        ),
        en("ring.connecting", "Connecting to the tag…", LanguageSlot.BODY),
        en("ring.ringing", "Ringing. Listen for it. Tags ring for up to 30 seconds.", LanguageSlot.BODY),
        en("ring.done", "The ring ended. Ring again if you did not hear it.", LanguageSlot.BODY),
        en(
            "ring.refused",
            "The tag refused. It is probably near its owner. Use Hunt with Beep on.",
            LanguageSlot.BODY,
        ),
        en(
            "ring.no.service",
            "This radio has no ring service. It may be a phone or a computer, not a tag.",
            LanguageSlot.BODY,
        ),
        en(
            "ring.failed",
            "Could not reach the tag. Move closer and try again. Its address may have changed.",
            LanguageSlot.BODY,
        ),
        en("ring.no.permission", "Allow Nearby devices for SITR to ring tags.", LanguageSlot.BODY),
        en(
            "ring.hunt.note",
            "Hunt with Beep on ticks faster as the signal gets stronger, for any Bluetooth radio.",
            LanguageSlot.BODY,
        ),
        en("ring.family.apple", "Apple Find My tag", LanguageSlot.CONTROL),
        en("ring.family.google", "Google Find Hub tag", LanguageSlot.CONTROL),
        en("ring.family.dult", "Unwanted-tracking tag", LanguageSlot.CONTROL),
        en("ring.family.smarttag", "Samsung SmartTag", LanguageSlot.CONTROL),
        en("ring.family.tile", "Tile tracker", LanguageSlot.CONTROL),
        en("ring.family.chipolo", "Chipolo tracker", LanguageSlot.CONTROL),
        en("ring.family.pebblebee", "Pebblebee tracker", LanguageSlot.CONTROL),
    )
}
