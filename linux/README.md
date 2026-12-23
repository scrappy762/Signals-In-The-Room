# Signals in the Room for Linux

The Linux version of SITR, for a Fedora or Debian laptop. It uses the laptop's own Wi-Fi card in monitor mode, so
it shows which device is connected to which access point, and which networks unconnected devices are
looking for, without a SITR-RX1. It is free: no activation and no subscription.

> **This is not a complete bug sweep.** The [disclaimer](../README.md#disclaimer) covers this version too.

## Install

1. Open the newest passing run of [the build](https://github.com/scrappy762/Signals-In-The-Room/actions)
   while signed in to GitHub, and download **SITR-Linux** from the bottom of the page.
2. In a terminal, in your Downloads folder:

   ```sh
   unzip SITR-Linux*.zip
   tar xzf SITR-Linux*.tar.gz
   cd SITR-Linux-*/
   sudo ./install.sh
   ```

3. Open **Signals in the Room** from your applications.

The installer adds the few packages it needs from Fedora or Debian (12 or newer), including Chromium when no similar browser is
installed. Chromium shows the app's window and makes the PDF. Java is included. To install a newer
version, do the same again; your projects and sweeps are kept. To remove it: `sudo /opt/sitr/uninstall.sh`.

The download is for 64-bit Intel and AMD laptops.

## Use

1. Create a project for the client or site, then start a sweep in it. **Try the demo** makes a sweep with made-up
   signals, to look around without any radios.
2. Pick **Outside** and capture for a few minutes away from the rooms. This is the reference.
3. Pick **In the room**, name the room and capture there. Repeat for each room.
4. Under **Sweep and report**, tick the client's own networks.
5. Work through **To check**. **Find it** shows a live signal reading for one device.
6. **Build report** makes a PDF, plus CSV files of everything heard.

### Projects

A project holds every sweep of one client or site: from this laptop, from the Android app, or from another operator.
Jobs from older versions are listed under **Sweeps not in a project**. Add them to a project, or leave them there.

- **Build report** on the project's page covers all of its sweeps. Each is screened against its own outside reference.
- **To check** lists everything flagged, once. What you record there goes to each sweep that flagged it.
- **Over time** follows each device through the visits to one place. Give those sweeps the same name under **Place**.
- **Compare two** shows what is new, gone or stronger between any two sweeps.

To bring in a sweep from the phone: in the Android app open **Reports → Projects**, pick the project or the sweep, tap
**Share**, and get the file to the laptop by USB cable, email or any other way. Then choose **Import sweeps** here.
Importing a newer copy of a sweep updates it and keeps what you marked. A phone hears access points and Bluetooth, but
not which devices use a network, and its signal levels are not compared with the laptop's.

**Share project** saves one `.sitr` file in Downloads that another laptop or phone can import. It holds every address
and network name that was heard and the names of places, so set a password when it goes by email. Untick **Include my
name, notes and on-site results** to leave those out. Demo sweeps cannot be shared.

### Scan the client's network

**Client network** lists the devices on a network the laptop has joined, by Wi-Fi or cable. It flags
camera-like ones and shows which of them were also heard on the air. Get the client's permission first,
because this step sends packets.

- **One Wi-Fi adapter:** stop the capture, let the laptop rejoin the client's Wi-Fi, then scan.
- **A second adapter, or a cable:** tick **Also scan** when you start a capture, and both run together.
  **Listen with** picks the adapter that captures. The other one stays on the network.

Linux asks for your password when a capture starts, because monitor mode needs it.

**The laptop has no Wi-Fi internet while a Wi-Fi capture runs.** The connection comes back when you stop.

### Locate a radio signal

With an RTL-SDR or HackRF, **Spectrum** can walk you to a transmitter.

1. Click a signal on the chart, or **Locate** in the list or on **To check**. A scan in progress pauses.
2. Walk the way the number rises. It is dB over the receiver's noise, and the clicks get faster as it rises.
3. Click another peak on the live view to switch to it. **Stop locating** lets the scan carry on.

One receiver hears strength, not direction. [More about locating](../README.md#locate-a-signal). The HackRF restarts for
each gain change, so its reading pauses for a moment when you get much closer.

### Listen for ultrasound

**Ultrasound** uses the microphone to find sounds too high to hear, from 17 kHz up. It works beside a capture or alone.

1. Listen **Outside** for a minute, then **In the room**. Sounds that are new or stronger in the room go on **To check**.
2. Press **Find it** on a sound, turn slowly, and walk the way the number rises.

Laptop microphones usually stop near 20 to 24 kHz. That covers the 18 to 20 kHz band beacons use, but not most motion
sensors, which need a USB ultrasonic microphone. The app reads the microphone's real rate, estimates where it stops and
prints that in the report. To check yours, play a 19 kHz tone on a phone at arm's length. No sound is recorded.

## What it hears

| Radio | What you get |
| --- | --- |
| Laptop Wi-Fi | Access points, hidden networks, client devices, who is connected to what, and which networks devices ask for |
| Laptop Bluetooth | Bluetooth LE advertisements: trackers, phones, wearables, cameras, beacons |
| RTL-SDR (optional) | 24 MHz to 1.7 GHz |
| HackRF (optional) | 1 MHz to 6 GHz |
| Microphone | Sound from 17 kHz to the microphone's limit |

It uses the same signature list, maker lookup and frequency plan as the Android app.

## Limits

- The Wi-Fi card must offer monitor mode. Most Intel, Atheros and MediaTek cards do. Many Broadcom cards do not.
  To check, run `iw list | grep -A10 "Supported interface modes"` and look for `monitor`.
- A Wi-Fi card hears one channel at a time. Captures of several minutes find more.
- Most phones change their address often, so one phone can be listed more than once, and its maker is unknown.
- The network scan covers the 254 addresses around the laptop. Guest networks often keep devices apart, so few show up there.
- Cellular and GPS features of the Android app are not included.

## What it does not do

Captures only receive. They never join, probe, disconnect or interfere with a network, and Bluetooth
scanning is passive. The one part that sends anything is the client network scan, which runs only when
you start it. It never logs in, guesses passwords or reads traffic. Wi-Fi message content is cut off inside the radio helper, so it is never stored or
shown. Nothing is sent to the internet. Projects and sweeps are in `~/.local/share/sitr`, readable only by your user.

Survey only places where you have permission to.

## How it is put together

- `packaging/sitr-radio` is the only part that runs as root. It is a short Python file that switches the
  Wi-Fi card to monitor mode, listens, and puts the card back when the app stops or crashes.
- `src/main/kotlin` is the app. It compiles the shared `domain` code straight from `../app`, so a new
  signature in the Android app is in the next Linux build too.
- `src/main/resources/web` is the window. The app serves it to this laptop only, with a new key each start.

## Build

Needs a JDK 17 or newer. The Android SDK is not needed.

```sh
./gradlew -p linux test installDist   # from the top of the repository
python3 linux/packaging/test_sitr_radio.py
linux/packaging/package.sh            # makes linux/build/package/SITR-Linux-….tar.gz
```
