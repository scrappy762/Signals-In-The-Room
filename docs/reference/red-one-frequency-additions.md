# Red One Collective additions to the TSCM frequency guide

These entries live in `app/src/main/java/com/redonecollective/sitr/domain/TscmFrequencyPlan.kt`
(`additions` and the `Source.RED_ONE` innocent sources). They are kept separate from the
frequency guide's own bands, channels and notes, which stay exactly as written. Reports and the
SDR CSV mark these matches "(Red One list)".

US allocations from general knowledge. Verify against the FCC tables before relying on them.

## Modern bug bands

| Band | Range (MHz) | Threat | Why |
|---|---|---|---|
| 600 MHz cellular uplink (B71) | 663–698 | High | Phones and cellular bugs/trackers transmit here |
| 700 MHz cellular uplink (B12/B17) | 699–716 | High | Same |
| 700 MHz cellular uplink (B13) | 777–787 | High | Same |
| 700 MHz FirstNet uplink (B14) | 788–798 | High | Public-safety LTE devices |
| 850 MHz cellular uplink (B5) | 824–849 | High | Includes older GSM bugs |
| 1.2 GHz analog video | 1080–1360 | High | FPV and covert video |
| AWS cellular uplink (B4/B66) | 1710–1780 | High | Phones and cellular bugs/trackers |
| PCS cellular uplink (B2/B25) | 1850–1915 | High | Includes older GSM bugs |
| DECT 6.0 | 1920–1930 | High | DECT baby monitors and DECT bugs |
| 2.5 GHz cellular (B41) | 2496–2690 | Moderate | Shared up/down (TDD) |
| C-band / CBRS 5G | 3450–3980 | Moderate | Shared up/down (TDD); 1 MHz–6 GHz receiver only |
| 5.8 GHz analog video | 5645–5945 | Extreme | FPV and covert cameras; 1 MHz–6 GHz receiver only |

A cellular uplink hit skips the guide's "innocent cellular" penalty, because a burst there with no
phone in use is a lead. Reports remind the operator to check whether phones in the room were in use.

## GPS jammer watch

GPS L5 (1164–1189), L2 (1215–1240) and L1 (1559–1610 MHz). A narrow signal is satellites and stays
innocent. Wide energy (1 MHz or more) is flagged as a possible GPS jammer.

## Common innocent emitters

| Range | Source |
|---|---|
| 110–205 kHz | Qi wireless phone chargers |
| 124–135 kHz | RFID badge and door readers (125/134 kHz) |
| 13.553–13.567 MHz | NFC/RFID readers |
| 216–217 MHz | Assistive-listening systems |
| 319.4–319.6 MHz | Interlogix/GE alarm sensors |
| 344.9–345.1 MHz | Honeywell 5800 alarm sensors |
| 470–608 MHz | Wireless microphones and digital TV |
| 941–960 MHz | Licensed pro wireless microphones |
| 1435–1525 MHz | Licensed pro wireless microphones, aeronautical telemetry |
| 1175.4–1177.5 MHz | GPS/Galileo L5 |
