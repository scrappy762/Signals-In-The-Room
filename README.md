# Signals in the Room

**A mobile, offline Technical Surveillance Countermeasures (TSCM) field tool for Android.**
By Red One Collective · [redonecollective.com](https://redonecollective.com)

Signals in the Room (SITR) turns an Android phone or tablet into a receive-only radio survey tool for
operators in the field. It lists and ranks the radio signals around you, using the phone's own Wi-Fi,
Bluetooth, cellular and GPS receivers and, optionally, an external software-defined radio (SDR). It
then produces an unbranded report you can hand to a client.

It is designed to run on a phone that is **never connected to the internet**. One optional feature, the
[WiGLE lookup](#wigle-lookup), needs internet and stays off until the operator adds their own key.

There is also a free [Linux version](linux/README.md) for a Fedora or Debian laptop, which uses the laptop's own
Wi-Fi in monitor mode.

> **This app is not a complete bug sweep.** Read the [Disclaimer](#disclaimer) before use.

---

## Contents

- [Purpose](#purpose)
- [What it does](#what-it-does)
- [How it works](#how-it-works)
- [Modes](#modes)
- [Receivers](#receivers)
- [Field workflows](#field-workflows)
- [Reports and exports](#reports-and-exports)
- [The TSCM frequency plan](#the-tscm-frequency-plan)
- [Cellular downgrade alerts](#cellular-downgrade-alerts)
- [Offline by design](#offline-by-design)
- [WiGLE lookup](#wigle-lookup)
- [Hardware setup](#hardware-setup)
- [Installing](#installing)
- [Data, privacy and deleting data](#data-privacy-and-deleting-data)
- [Limitations](#limitations)
- [Disclaimer](#disclaimer)
- [Building from source](#building-from-source)
- [Repository layout](#repository-layout)
- [Licensing and attribution](#licensing-and-attribution)
- [Known gaps and roadmap](#known-gaps-and-roadmap)

---

## Purpose

Professional TSCM inspections use dedicated equipment (spectrum analyzers, non-linear junction
detectors, thermal imagers) and trained examiners. That equipment is expensive and not always on hand.

SITR fills a narrower role:

- **A first look.** A fast, repeatable radio survey of a room, vehicle or route with gear an operator
  already carries.
- **Triage.** Separate the ordinary (neighbors' Wi-Fi, phones, broadcast, alarm sensors) from the
  signals worth a closer look, and say *why* each one was flagged.
- **Documentation.** A consistent, unbranded report and raw data for the client file or for further
  analysis.

It is one layer of an inspection, not the whole inspection.

---

## What it does

| Capability | Details |
|---|---|
| **Wi-Fi and Bluetooth survey** | Lists access points and Bluetooth LE devices by name, maker and signal strength. Matches them against a signature catalog (cameras, trackers, smart glasses, surveillance gear, drones and more). |
| **Hunt** | Walk a single signal down by strength to find where it is coming from. |
| **Tracker and "moving with you" alerts** | Flags Bluetooth trackers and devices that stay with you as you move. |
| **Cellular watch** | Learns which cells a place normally uses and alerts on unusual cells and downgrades to 2G/3G, including any 2G connection in the US. |
| **GPS interference warning** | Flags signs of GPS jamming or spoofing from the phone's own GPS data. |
| **Bluetooth pairing-flood alerts** | Flags bursts of fake Bluetooth pairing requests. |
| **External SDR spectrum scans** | With a USB receiver: scans the spectrum, finds signals above the noise floor and ranks them against the TSCM frequency plan. |
| **Baseline vs room** | Record outside the room, then inside, and see what is new or stronger in the room. |
| **Changed Bluetooth addresses** | In a Static Sweep, links an address that goes silent to the new one that likely took over, with a confidence level. |
| **Reports** | PDF and text reports with no app or company branding, plus raw data (CSV, JSON lines, map files). |
| **Email** | Report plus raw data attached in one email (queued in the outbox until the phone is online). |
| **WiGLE lookup (optional)** | Shows where else an access point, or its network name, has been seen ([details](#wigle-lookup)). |
| **Offline maps** | Your path and findings drawn over a map file stored on the phone. |

---

## How it works

1. **Listening.** While scanning is on, the app keeps listening with the phone's radios in the
   background: Wi-Fi beacons, Bluetooth advertisements, the serving cell and its neighbors, and GPS. It
   is **passive by default**: it never connects to, transmits to or interferes with other devices. The
   two exceptions are the optional [Network Check](#network-check) and [Ring tracker](#finding-a-radio),
   which the operator runs by hand.
2. **Identifying.** Each radio is matched against the signature catalog (maker IDs, Bluetooth service
   IDs, names and broadcast patterns). A match gives a likely device type and a note on what it means.
3. **Recording a Sweep.** A **Sweep** is a named time window. Starting one does not change the radios.
   It marks the window so everything heard during it is saved and can be reported or compared later. A
   **Baseline** is simply a Sweep named "Baseline …".
4. **Scanning the spectrum (optional).** With an external SDR, the app steps across the receiver's
   range, measures power with an FFT, finds peaks above the noise floor and keeps those heard in two or
   more scans. Each signal is ranked against the [TSCM frequency plan](#the-tscm-frequency-plan): band
   threat, listed bug channels, camera and clock harmonics, modern bug bands, and common innocent sources.
   Tap a signal to [locate it](#locate-a-signal).
5. **Reporting.** The report combines the phone's findings with an RF section per external receiver
   used, then the disclaimer. Raw data exports carry everything for later analysis.

---

## Modes

The app asks for a mode every time it starts. You can switch from the header at any time; an open Sweep
keeps recording.

### Static Sweep: one room or site

- Opens on the strength list, strongest signal first, with Hunt one tap away.
- A strip above the list guides an **optional baseline → room sweep → compare** procedure.
- GPS is optional.

### Mobile Survey: walking or driving an area, route or vehicle

- Opens the live map with your GPS path and the radios heard along it.
- Emphasizes trackers and devices moving with you, cellular changes along the route, and drones.
- Exports map files (KML, GPX, GeoJSON) and WiGLE CSV.

---

## Receivers

Choose the receiver on the mode screen or in **Settings → Scanning**. Receivers are labeled by
frequency range.

| Receiver (as shown in the app) | Example hardware | Connection | What it adds |
|---|---|---|---|
| **Phone Wi-Fi / Bluetooth · 2.4 & 5 GHz** | The phone itself | Built in | Device names and makers, signatures, trackers, cell and GPS watch |
| **External SDR · 24 MHz – 1.7 GHz** | RTL-SDR type USB dongles (R820T/R828D) | Free **Rtl-sdr driver** app (`marto.rtl_tcp_andro`) | VHF/UHF bugs, body wires, 315/433/915 MHz devices, L-band video, 850 MHz cellular |
| **External SDR · 1 MHz – 6 GHz** | HackRF One and compatibles, including PortaPack in HackRF mode | Direct USB, built-in driver | Everything above plus HF, 1.9 GHz DECT, 2.4 and 5.8 GHz video, cellular uplinks |
| **Network Check · devices on joined Wi-Fi** | None: the phone joins the site's Wi-Fi | The joined Wi-Fi network | Devices on that network, camera-like ones flagged ([details](#network-check)) |
| **Ultrasound · sound above 17 kHz** | The phone's microphone, or a USB ultrasonic microphone | Built in or USB | Sounds too high to hear, such as tracking beacons and motion sensors ([details](#ultrasound)) |

The phone's Wi-Fi and Bluetooth keep scanning whichever receiver is selected. External receivers are
used **receive only**: the 1 MHz – 6 GHz receiver is only ever set to receive, with its RF amplifier
off, and the app contains no transmit code.

Each external receiver keeps its own results during a Sweep. You can scan with one, disconnect, scan
with the other, and both appear in the same report.

### Ultrasound

Choose **Ultrasound** as the receiver, open it from the header and tap **Start listening**. Android asks for the
microphone the first time.

1. Listen outside or in the hallway for a minute, then tap **Use as baseline**.
2. Listen in the room for a few minutes, moving slowly. Sounds are marked NEW or STRONGER against the baseline.
3. Tap **Find** on a sound, turn slowly, and walk the way the number rises.

- **How high it hears depends on the microphone.** Built-in ones usually stop somewhere from 20 to 24 kHz, which covers the
  18 to 20 kHz band beacons use. Many motion sensors work at 25 to 40 kHz and need a USB ultrasonic microphone. The app
  estimates where the microphone stops, shades what it cannot hear and prints the limit in the report.
- **Check the microphone first.** Play a 19 kHz tone on another phone at arm's length and see that it shows up.
- **No sound is recorded.** The app keeps frequencies, levels and times. Listening stops when you leave the screen.
- **A sound is a lead, not a finding.** Most ultrasound is harmless, so it is listed in the report but does not change
  the operator summary's level.

### Free, with nothing to activate

Every part of the app is free, including the external receivers (both SDR ranges and the SITR RX-1).
There is no account, code, trial or check-in. Versions before this change needed a yearly subscription for
the receivers; installing the current version over one of them removes that and keeps saved data.

### Network Check

Join the site's Wi-Fi (a hotel room's guest network, an office network with the client's permission),
pick **Network Check** as the receiver and open it from the header (network icon). **Run check** lists
the devices on that network and flags camera-like ones. The results become a **Network Check** section
in the current Sweep's report, and a `TSCM-Sweep-network-….csv` file in the email.

What it does, in about 10–20 seconds on a /24 network:

1. **Asks devices to announce themselves:** UPnP/SSDP discovery and ONVIF WS-Discovery, the protocol IP
   cameras answer.
2. **Checks each address** on the subnet (capped at the /24 around the phone) for a short list of ports:
   web (80, 443, 8080), video streams (RTSP 554/8554, RTMP 1935), and common camera services (8000,
   8899, 34567, 37777, Tuya 6668). A refused connection still counts as a device being there.
3. **Reads names:** one web page title and server banner, one RTSP `OPTIONS` reply, and the UPnP device
   description (friendly name, maker, model).
4. **Flags camera-like devices:** an ONVIF reply, an RTSP server, a known camera maker, a camera-style
   page or device type, or camera-vendor ports.

It is an **active** check: it sends packets on the network, so it asks for confirmation the first time
and should only be used on networks you are allowed to use. It never logs in, guesses passwords or
captures anyone's traffic. Android 10 and later do not let apps read the network's MAC address table, so
devices are named from what they announce rather than by hardware maker. Devices on a different or hidden
network, devices that block discovery and networks with client isolation will not show up; the SITR RX-1
Wi-Fi sensor covers those.

---

## Field workflows

### Room inspection (Static Sweep)

The baseline answers one question: **what is in this room that is not in the building around it?**
Neighbors' Wi-Fi, printers and phones appear outside and inside. A planted device usually appears only
in the room, or much stronger there.

| Step | Where | Action | Phone radios | External SDR (optional) |
|---|---|---|---|---|
| 1 | Hallway or outside | Tap **Baseline** on the Static Sweep strip | Recording the Baseline sweep | Open **Spectrum**, run 2+ scans, tap **Use as baseline** |
| 2 | Same spot | Tap **Stop baseline** | Baseline saved | Baseline kept |
| 3 | Enter the room | Tap **Start room sweep** | Recording the room sweep | Signal list starts fresh, baseline kept |
| 4 | In the room | Walk slowly round the perimeter, near outlets, furniture and fixtures. Use **Hunt** on anything strong. | Scanning | Run 2+ scans per receiver |
| 5 | Done | Tap **Stop room sweep**, then **Compare (PDF)** and/or the report | Compare lists radios new or stronger in the room | Report RF section marks NEW / STRONGER signals |

Tips:
- Use the same receiver, antenna and gain for the baseline and the room.
- Note which phones in the room were in use. Cellular uplink hits are only meaningful if no phone was
  transmitting.
- Anything flagged is a lead: confirm it with a spectrum analyzer and a physical search.

### Matching devices that change their Bluetooth address

Phones, watches, earbuds and many tags change their Bluetooth address, often about every 15 minutes, so
one phone can look like several devices. During a room sweep or baseline started in **Static Sweep**, put
the phone down and leave it still for about **45 minutes**. SITR then links an address that goes silent to
the new address that likely took over, using three clues together:

- **Timing:** the new address appears within 90 seconds of the old one going silent.
- **Signal level:** the average over about a minute before and after is close. One reading is never enough.
- **Broadcast details:** manufacturer data, services, name, transmit power and broadcast rate.

Each match is **High** or **Medium** confidence. When two or more devices fit about as well (similar phones
side by side), the change is reported as not matched. If the old address is heard again, the match is taken
back. If the level of the other radios shifts at the same time, the phone was probably moved, and signal
level is not used.

Matches are never merged. Every address keeps its own row and still counts and alerts on its own. A new
address of a device you marked friendly shows **Likely friendly** and stays on the live list until you mark
it too, because a wrong match must not hide a real device. Notes carry over the same way. Matches are on the
sweep strip (**View**), on the device page, and in the report under **Bluetooth address changes**.

### Route or vehicle (Mobile Survey)

1. Choose **Mobile Survey** and start a Sweep.
2. Drive or walk the route. The map shows your path and the radios heard along it.
3. Watch for tracker and "moving with you" alerts, and cellular downgrade alerts.
4. Stop the Sweep and make the report, or export map files.

### Finding a radio

- **Search (magnifier on Live).** Type a full or partial MAC address with any separators or none
  (`a4c1`, `A4:C1:38`, `a4-c1-38` all find `A4:C1:38:…`), or part of a name, vendor, custom name or
  signature. The Filters tab name and vendor boxes accept partial MACs the same way.
- **Called out.** The search bar also lists every device that raised an alert (called out) this
  session, grouped by name. Tap **Called out** to see only those, or one name to see only that device.
  This is session only and is not saved with the filters.
- **Ring tracker.** On a tracker's detail page and on Hunt, **Ring tracker** asks the tag to play its
  sound, the way iPhone and Android unknown-tracker alerts do. This is the one Bluetooth action where
  **the phone transmits**: it opens a Bluetooth LE connection to the tag and writes one command, after a
  confirm. Tags only accept a ring from a stranger while they are away from their owner.

  | Tracker | Ring from SITR |
  |---|---|
  | AirTag and other Apple Find My accessories | Yes, when separated from the owner |
  | Google Find Hub tags | Yes, when separated (DULT non-owner sound) |
  | Any tag advertising the IETF DULT service (`FCB2`) | Yes, when separated |
  | Pebblebee | Yes |
  | Samsung SmartTag, Tile, Chipolo (own networks) | No: owner only. Use Hunt |

- **Hunt with Beep on** works for any Bluetooth radio: it ticks faster as the signal gets stronger.

---

## Reports and exports

### PDF / text report (Reports tab)

Reports carry **no app or company branding**, so they can go to a client as they are. Sections
include:

- the disclaimer (first)
- the sweep window, path figure and counts
- signature matches, trackers, cellular and GPS findings, recommended actions
- **RF spectrum sweep** sections, one per external receiver used, each with:
  - a summary box: receiver, scans, confirmed signals, to confirm, likely innocent, high-threat bands, versus baseline, cellular uplink and GPS jammer counts
  - a spectrum chart with the hottest bug segments shaded and priority signals marked
  - a priority table: frequency, strength above floor, band, why it was flagged, and NEW / STRONGER
  - a likely-innocent summary and the limits
- **Ultrasonic sound**, when a check was made: each sound with its strength, how long it was heard, and what usually makes it

**Compare (PDF)** puts two Sweeps side by side (for example Baseline against Room) for the phone's
radios.

### Operator summary

Every Sweep report opens with an **operator summary**: a level of **Low**, **Guarded**, **Elevated** or
**High**, a 0–100 indicator score, the reasons behind it, a next step, and the **receivers and input sources
used** in that Sweep (phone Wi-Fi and Bluetooth, cell watch, GPS, each external SDR with its tuner, sweep
count and whether a baseline was compared, and Network Check with the network name), plus the ones **not
used**. It also appears as a card under Reports → Debrief (**Show operator summary**).

The summary is written so a client with no radio background can read it. It leads with the level and a
one-sentence verdict, then **What we found** (each finding in everyday words, without frequencies, dB or
MAC addresses), **What we recommend**, **What this check covered**, **Not checked this time** and **Good
to know** (the limits). The score and the operator's technical lines (frequencies, noise floor, tuner,
baseline) follow under **Technical details**; on the Reports card they sit behind **Show technical
details**.

| Level | Score |
|---|---|
| Low | 0–24 |
| Guarded | 25–49 |
| Elevated | 50–74 |
| High | 75–100 |

It weighs new or stronger high-threat SDR signals against the baseline, camera-like devices from Network
Check, known surveillance and tracker signatures, radios that stayed with the phone, 2G/3G downgrades and
unfamiliar cells, and GNSS interference. Each family is capped so one noisy source can't dominate.

The level is based only on what the listed receivers received during that Sweep. It is an indicator, not a
probability, and not a clearance: devices that were off, silent, wired or outside the receivers' ranges
would not appear. The report says so next to the level.

### Email report + raw data

Attaches the PDF report, the raw sweep data (CSV and JSON lines), one SDR signal list per receiver and
the Network Check results when a check was run.
Only email apps are offered. On an offline phone the email app keeps the message in its outbox and sends
it once the phone is online. This needs an email account already set up on the phone.

### File names

Every exported file starts with `TSCM-Sweep-`:

| File | Example |
|---|---|
| Report | `TSCM-Sweep-report-20261126-100924.pdf` / `.txt` |
| Compare | `TSCM-Sweep-compare-….pdf` / `.txt` |
| Sweep raw data | `TSCM-Sweep-data-<name>-….csv` / `.jsonl` / `.kml` / `.gpx` |
| WiGLE format | `TSCM-Sweep-data-wigle-….csv` |
| SDR signal list | `TSCM-Sweep-sdr-24M-1.7G-….csv`, `TSCM-Sweep-sdr-1M-6G-….csv` |
| Network Check | `TSCM-Sweep-network-….csv` |
| Ultrasound | `TSCM-Sweep-ultrasound-….csv` |
| Map / log / settings | `TSCM-Sweep-map-…`, `TSCM-Sweep-log-…`, `TSCM-Sweep-settings-….json` |

The SDR CSV columns are: `frequency_mhz, peak_db, floor_db, snr_db, width_khz, hits, first_seen,
last_seen, baseline, priority, band, threat, notes`.

---

## The TSCM frequency plan

External SDR signals are ranked using two lists, kept apart in
[`TscmFrequencyPlan.kt`](app/src/main/java/com/redonecollective/sitr/domain/TscmFrequencyPlan.kt):

1. **The TSCM frequency guide** (Red One Collective's practical guide to the tscm.com low-threat bug
   frequency table): 31 bands from ELF to 2.5 GHz with threat ratings, about 85 flagged channels, the
   hottest bug segments, camera and clock harmonic patterns, common innocent sources, and the three-pass
   scan method. Only the guide's content is included, not the full ~2,500-channel table.
   Source PDF: [`docs/reference/TSCM-frequency-guide.pdf`](docs/reference/TSCM-frequency-guide.pdf).
2. **The Red One list**: modern additions the guide predates. Matches are marked "(Red One list)".
   - cellular uplink bands (600, 700, FirstNet, 850, AWS, PCS, 2.5 GHz, C-band/CBRS)
   - DECT 6.0, 1.2 GHz and 5.8 GHz analog video
   - a GPS jammer watch
   - common indoor innocent emitters

   Full table: [`docs/reference/red-one-frequency-additions.md`](docs/reference/red-one-frequency-additions.md).

How a signal is ranked: band threat, hottest segment, listed channel, harmonic match (up to the 40th
multiple), modern-band match, strength above floor, and NEW / STRONGER against the baseline add
priority. Likely-innocent sources and receiver spurs lower it. Only signals heard in two or more scans
count when two or more scans were run.

The Red One allocations are US allocations from general knowledge. Verify them against the FCC tables
before relying on them in client reports.

---

## Cellular downgrade alerts

The app watches the phone's own cellular connection:

- **New cell at a learned place**: a cell the place has never used before.
- **Drop to 2G or 3G** at a place that has only used 4G/5G.
- **Any 2G connection (US)**: every major US carrier has retired 2G (T-Mobile last, August 2026), so a
  2G connection anywhere is unusual. This alert needs no learned place or GPS fix and can be switched
  off in the cell settings.

These alerts report a **change in this phone's connection**. A stock Android app cannot see the network's
signaling, so an alert cannot confirm a cell-site simulator. It can also be roaming near a border or a
network fault.

---

## Offline by design

The app works with no SIM, no Wi-Fi and no mobile data. It never contacts Red One Collective or any
other internet service by itself. The optional [WiGLE lookup](#wigle-lookup) contacts wigle.net only when
the operator presses a lookup button.

| Normally online | In SITR |
|---|---|
| App updates | Install a newer `SITR-<version>.apk` by hand |
| Signature catalog updates | **Settings → Signatures → Import** a file |
| Street maps | **Settings → Maps → Import map file** (raster `.mbtiles`) |
| Known-camera lists | **Settings → Known cameras → Choose file** (GeoJSON, plain or `.gz`) |
| Street names in reports | Not used; reports show coordinates |

**About the INTERNET permission.** Android requires it for *any* network connection, even one that
never leaves the phone. SITR uses it only for:

1. the 24 MHz – 1.7 GHz receiver's driver app, which passes samples to SITR inside the phone (127.0.0.1)
2. the optional TAK feed, if an operator turns it on and enters an address on a local network
3. the optional Network Check, which talks only to devices on the Wi-Fi network the phone has joined
4. the optional WiGLE lookup, if an operator adds their own key and presses a lookup button

The "install other apps" permission has been removed.

**Offline maps.** Build an MBTiles file (PNG or JPEG tiles) for your area on a computer with QGIS or
Mobile Atlas Creator, from a map source whose terms allow offline use, and copy it to the phone.

---

## WiGLE lookup

[WiGLE](https://wigle.net) is a public database of Wi-Fi networks reported by volunteers. With your own WiGLE key,
SITR can show where else a network has been seen.

| You look up | You get | Android | Linux |
|---|---|---|---|
| An access point's address | The places that access point was reported | Yes | Yes |
| An access point's name | Other networks with the same name | Yes | Yes |
| A name that a device is looking for (a probe request) | Networks the device may have joined before | No: phones cannot hear these | Yes |

1. Make a free account on wigle.net. On its account page, press **Show my token**.
2. Copy the API Name and API Token into **Settings → WiGLE lookup** (Linux: **Settings**), then **Test key**.
3. Open an access point, or on Linux a client device, and press a lookup button.

- **It sends data out.** Each lookup sends that network's name or address to wigle.net under your account. Nothing is
  sent until you press the button. Consider client confidentiality first.
- **A match is a lead, not proof.** Many networks share a name, and addresses can be copied.
- **WiGLE's terms.** Lookups are limited per day, and using the data for profit needs a commercial license from WiGLE.
- The key stays on the device, outside settings backups, reports and exports. Results are not added to reports.

---

## Hardware setup

### Phone or tablet
- Android 10 or newer with Bluetooth LE.
- USB host (OTG) support for external receivers. Some tablets have an **OTG switch** in Settings that
  turns itself off after a few minutes.

### 24 MHz – 1.7 GHz receiver (RTL-SDR type)
1. Install the free **Rtl-sdr driver** app (`marto.rtl_tcp_andro`). On an offline phone, get its APK
   while online and sideload it.
2. Plug the receiver in with a USB-C OTG adapter.
3. Choose **External SDR · 24 MHz – 1.7 GHz**, open **Spectrum** from the header, tap **Connect
   receiver**.

### 1 MHz – 6 GHz receiver (HackRF One / PortaPack)
1. **PortaPack:** choose **HackRF mode** on the PortaPack *before* plugging in. In its normal menus it
   does not appear as a receiver over USB.
2. Use a **data** cable. Many micro-USB cables are charge-only.
3. Plug in through an OTG adapter. A plain HackRF draws about 500 mA, so use a **powered OTG hub** if
   the device drops out.
4. Choose **External SDR · 1 MHz – 6 GHz**, open **Spectrum**, tap **Connect receiver**, and allow USB
   access.
5. Close other SDR apps first. Only one app can use the receiver at a time.

If the receiver is not found, the Spectrum screen lists what the tablet sees on USB:
- **"No USB devices at all"** means a cable, adapter or OTG problem.
- **"HackRF-family device … not in receiver mode"** means switch the PortaPack to HackRF mode.

### Locate a signal
1. Scan first, then tap a signal on the chart, or **Locate** beside it in the list. The scan pauses and the receiver
   stays on that signal.
2. Walk the way the number rises. It is the strength in dB over the receiver's noise, with a graph of the last minute.
   The beep gets faster as the signal gets stronger.
3. The live view shows about 2 MHz around the signal (6 or 14 MHz with a HackRF). Tap another peak to switch to it.
4. Tap **Stop locating** and the scan carries on.

- **One receiver hears strength, not direction.** To find the side a signal comes from, turn slowly with the antenna close
  to your body: the number drops when you stand between the two. A directional antenna works better.
- Close to a strong transmitter the app turns the receiver's gain down and allows for it, so the number keeps rising.
  When even the lowest gain is too much, it says so. Take the antenna off or search by hand.
- Walls and metal reflect radio, so expect jumps of several dB. Trust the trend over a few steps, not one reading.
- Signals that hop or send rarely are hard to follow this way.

### Scan settings
- **Sweep presets:** full range, hottest bug segments only (fastest), or 36 MHz – 1.5 GHz.
- **Gain:** automatic or manual.
- **Threshold:** how far above the noise floor a signal must be. The default is 10 dB for the 24 MHz –
  1.7 GHz receiver and 14 dB for the 1 MHz – 6 GHz receiver.

---

## Installing

1. Download the latest build from the repository's **Actions** tab: latest successful run →
   **Artifacts** → `SITR-<version>`. It is a zip containing `SITR-<version>.apk`. You must be signed in
   to GitHub.
2. Copy the APK to the phone (USB, SD card) and open it with the Files app. Allow "install unknown apps"
   for the Files app if asked.
3. On first launch: read and accept the disclaimer, grant permissions (location, nearby devices,
   notifications, physical activity), then choose a mode.

Each build is numbered automatically (`SITR-0.1.N`) and installs over the previous one.

---

## Data, privacy and deleting data

- Everything stays **on the phone** unless the operator exports, shares or emails it, or runs a
  [WiGLE lookup](#wigle-lookup), which sends one network's name or address to wigle.net.
- Exports and reports can contain location and device data. **Treat them as operationally sensitive.**
- **Smart Summary** builds a prompt from scan data for pasting into an AI chat app. Pasting it sends
  that data to whichever AI service is used, so consider client confidentiality before using it.
- **Settings → Delete data:**
  - **Clear cache** removes temporary files (shared PDFs, pending exports, old map pictures).
  - **Delete all data and reset** erases every sweep, report, log, learned cell and place, trusted
    network, signature edit, offline map, camera list and setting, then closes the app. You must type
    DELETE to confirm. This cannot be undone.

---

## Limitations

- **Phone radios** see only Wi-Fi and Bluetooth devices that are switched on and advertising, plus the
  phone's own cellular connection and GPS. Randomized, asleep, cellular-only or OS-hidden radios may not
  appear.
- **External SDRs** see only their frequency range, one slice at a time. Hopping, burst and digital
  transmitters can be missed; strong signals can hide weak ones; consumer receivers produce spurs and
  images.
- **Nothing is detected if it is not transmitting**: recorders that store locally, devices switched off
  or waiting, wired microphones, devices using phone, network or power lines, optical or infrared
  methods, and spyware.
- **Identification is not confirmation.** A listed channel, high-threat band or signature match is a
  lead to confirm, not proof of surveillance.
- SDR results are saved on the phone with the Sweep that was recording, every few seconds and at the end of
  each scan, so a report can be made after the app closes. Signals scanned with no Sweep recording are
  saved too, but starting a Sweep clears them. Network Check results are still held in memory and are lost
  if the app closes before the report is made.

---

## Disclaimer

*This is the disclaimer shown on first launch.*

**Signals in the Room: Important Disclaimer and Limitations**

Please read this before you use Signals in the Room. By using the application, you confirm that you
have read and understood these limits.

**What this tool is**

Signals in the Room works with this phone's built-in radios and, where supported, commercial
off-the-shelf (COTS) software-defined radios (SDRs). These are low-cost, general-purpose radio
receivers. The application uses them to look for radio signals in your area and show them to you. It
can help you notice unusual radio activity and learn about the radio environment around you.

It is not a complete bug-sweeping (TSCM) system. Do not treat it as one.

**What these radios can't do (in plain terms)**

1. **They only hear part of the radio spectrum.** Each radio can only tune within a set range of
   frequencies. Surveillance devices can use frequencies above, below or between the ranges your
   hardware covers. If a device transmits where your radio can't listen, this application won't see it.
2. **They look through a narrow window and sweep it across the spectrum.** An SDR can only watch a
   small slice of the spectrum at any moment, so it has to step across a wide range one slice at a time.
   A device that sends short bursts, transmits only at certain times or hops between frequencies can
   transmit while the radio is looking somewhere else. It can be missed completely.
3. **Strong signals can hide weak ones.** Wi-Fi, cell towers, Bluetooth, broadcast stations and other
   strong nearby signals can drown out a weak or well-hidden transmitter. Consumer-grade radios also
   create "ghost" signals of their own. These are false readings that look real but aren't. The tool
   can miss real threats, and it can also flag things that aren't threats.
4. **Many bugs blend in with normal signals.** Modern surveillance devices often use the same
   technology as everyday electronics: Wi-Fi, Bluetooth, cellular (4G/5G) or other common protocols. To
   a basic receiver, a hidden bug can look just like a phone, a smart speaker or a laptop.
5. **A device that isn't transmitting can't be found.** This tool only detects devices that are
   actively sending radio signals at the time of the scan. It cannot detect:
   - recorders that store audio or video and don't transmit
   - devices that are switched off, asleep, or set to transmit later or on command
   - wired microphones, or devices that send data over phone, network or power lines
   - optical, infrared, laser or other non-radio methods
   - compromised phones, computers or software (spyware)
   - physically hidden devices that are emitting nothing at the moment
6. **Results depend on the person and the place.** Accuracy depends on the radio hardware, antennas,
   settings, the building, interference and how experienced the operator is. Two scans of the same room
   can give different results.

**Why this is not a complete solution**

A professional Technical Surveillance Countermeasures (TSCM) inspection uses far more than a radio
receiver. Experienced practitioners typically combine:

- professional-grade spectrum analyzers with much wider coverage, better sensitivity and the ability to
  capture fast or hidden signals
- non-linear junction detectors (NLJD), which find electronics even when they're switched off
- thermal imaging, and inspection of phone, network and power lines
- a careful hands-on physical search
- the training and experience to tell a real threat from normal background activity

Signals in the Room does none of these things. If the scan finds nothing, that does not mean your space
is free of surveillance devices.

**When to call a professional**

If you have a real reason to believe you are being monitored, contact an experienced, reputable TSCM
professional. Examples include legal disputes, business negotiations, stalking or harassment,
high-value information, or personal safety concerns.

- Ask about their training, experience, equipment and references.
- If you suspect a device, avoid discussing your concerns in the space you think is compromised, or on
  devices you think are compromised.
- If you believe you're in danger, contact law enforcement.

**Legal notice**

- Laws on receiving, monitoring, recording or decoding radio signals differ by country, state and
  locality. You are responsible for knowing and following the laws that apply to you.
- This application is intended for receiving only. Do not use any connected hardware to transmit or jam
  signals. Jamming is illegal in most jurisdictions.
- Use this tool only on property you own or are authorized to inspect.

**No warranty and limitation of liability**

Signals in the Room is provided "as is," without warranties of any kind, express or implied. That
includes any warranty of accuracy, completeness or fitness for a particular purpose. The developers make
no guarantee that the application will detect any particular device, signal or threat. To the fullest
extent permitted by law, the developers are not liable for any loss, damage or harm resulting from the
use of this application or from relying on its results.

### Report disclaimer

Every report begins with this paragraph, followed by the limits above in report form:

> This tool is not a complete bug sweep. It uses consumer-grade radios that only hear part of the radio
> spectrum, can miss short or hidden transmissions, and cannot detect devices that are off, recording
> locally, wired, or using non-radio methods. A clean result does not mean your space is free of
> surveillance devices. If you have a genuine concern, contact an experienced TSCM professional. Anyone
> relying on this report accepts these limitations and the full disclaimer.

---

## Building from source

- **Stack:** Kotlin 2.0, Jetpack Compose (Material 3), Gradle 8.11, Android Gradle Plugin 8.7, JDK 17.
  `minSdk` 29, `targetSdk` 35.
- **App ID:** `com.redonecollective.sitr`
- **CI:** every push to `main` runs the unit tests and builds a debug APK
  ([`.github/workflows/android.yml`](.github/workflows/android.yml)).
- **Versioning:** `versionName` is `0.1.<GitHub run number>` and `versionCode` is the run number.
  Change the base (`0.1`) in `app/build.gradle.kts` for a new release line.
- **Local build:**

  ```bash
  ./gradlew testDebugUnitTest   # unit tests
  ./gradlew assembleDebug       # app/build/outputs/apk/debug/SITR-0.1.0.apk
  ```

---

## Repository layout

```
app/src/main/java/com/redonecollective/sitr/
  domain/            Models, signatures, cell watch, reports, TscmFrequencyPlan, disclaimer
  domain/sdr/        FFT, sweep planning, peak finding, ranking, locating a signal, RF report model
  domain/sound/      Ultrasound check, shared with the Linux app
  data/              Stores, PDF writer, offline maps (MBTiles), SDR drivers
                     (RtlTcpClient, HackRfUsb), camera-list import
  radio/             Phone Wi-Fi / Bluetooth / cell / GPS scanning service
  ui/                Compose screens, mode picker, Spectrum screen, view-models
app/src/test/        Unit tests
linux/               The Linux app, its installer and its tests
dist/                Signature catalog baseline (RSI format)
docs/reference/      Frequency guide PDF, Red One additions, Fieldwatch design notes
scripts/             build_lookups.py (rebuilds the vendor lookup tables)
```

---

## Licensing and attribution

Copyright (c) 2026 Red One Collective.

Signals in the Room is based on **[Fieldwatch](https://github.com/OffGridPete/Fieldwatch)**, Copyright
(c) 2026 Off Grid Pete LLC, used under the **MIT License** (see [`LICENSE`](LICENSE)). Fieldwatch is a
trademark of Off Grid Pete LLC. This product is not made, endorsed or reviewed by them.

Third-party material (details in [`NOTICE`](NOTICE)):

| Component | License / terms |
|---|---|
| AndroidX, Kotlin, kotlinx libraries | Apache License 2.0 |
| Vendor lookup tables (`radiodb.bin`) | IEEE Registration Authority and Bluetooth SIG terms; rebuild with `scripts/build_lookups.py` |
| Fast Pair model names (`FastPairModels.kt`) | Compiled by the Fieldwatch author; **not** covered by the MIT grant |
| Carrier names (`CellPlmnData.kt`) | Android Open Source Project, Apache License 2.0 |
| Inter typeface | SIL Open Font License 1.1 |

The HackRF driver is original code written from HackRF's documented USB interface; no GPL library is
included.

Ring tracker is original code. Its command values come from the IETF DULT accessory protocol draft and
from those documented in the open-source [AirGuard](https://github.com/seemoo-lab/AirGuard) app
(Apache License 2.0); no AirGuard code is included.

---

## Known gaps and roadmap

- SDR baseline is a separate tap ("Use as baseline"); planned to happen automatically during a Baseline sweep.
- The Compare PDF covers phone radios only; an RF new/stronger table is planned.
- Network Check results are kept in memory for the current Sweep; saving them with each Sweep is planned.
- Light "cover" theme pending device screenshots.
- Release builds signed with a Red One key, published on the GitHub Releases page.
- Pluto-type (AD9363) receivers: possible, not started.

---

*Signals in the Room is a field aid. Results do not constitute a full TSCM sweep.*
