# Signals in the Room for Linux

The Linux version of SITR, for a Fedora laptop. It uses the laptop's own Wi-Fi card in monitor mode, so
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

The installer adds the few Fedora packages it needs, including Chromium when no similar browser is
installed. Chromium shows the app's window and makes the PDF. Java is included. To install a newer
version, do the same again; your jobs are kept. To remove it: `sudo /opt/sitr/uninstall.sh`.

The download is for 64-bit Intel and AMD laptops.

## Use

1. Create a job. **Try the demo** makes one with made-up signals, to look around without any radios.
2. Pick **Outside** and capture for a few minutes away from the rooms. This is the reference.
3. Pick **In the room**, name the room and capture there. Repeat for each room.
4. Under **Job and report**, tick the client's own networks.
5. Work through **To check**. **Find it** shows a live signal reading for one device.
6. **Build report** makes a PDF, plus CSV files of everything heard.

Linux asks for your password when a capture starts, because monitor mode needs it.

**The laptop has no Wi-Fi internet while a Wi-Fi capture runs.** The connection comes back when you stop.

## What it hears

| Radio | What you get |
| --- | --- |
| Laptop Wi-Fi | Access points, hidden networks, client devices, who is connected to what, and which networks devices ask for |
| Laptop Bluetooth | Bluetooth LE advertisements: trackers, phones, wearables, cameras, beacons |
| RTL-SDR (optional) | 24 MHz to 1.7 GHz |
| HackRF (optional) | 1 MHz to 6 GHz |

It uses the same signature list, maker lookup and frequency plan as the Android app.

## Limits

- The Wi-Fi card must offer monitor mode. Most Intel, Atheros and MediaTek cards do. Many Broadcom cards do not.
  To check, run `iw list | grep -A10 "Supported interface modes"` and look for `monitor`.
- A Wi-Fi card hears one channel at a time. Captures of several minutes find more.
- Most phones change their address often, so one phone can be listed more than once, and its maker is unknown.
- It does not join the client's network, so it does not list what is on it. The Android app's Network Check does.
- Cellular and GPS features of the Android app are not included.

## What it does not do

It only receives. It never joins, probes, disconnects or interferes with a network, and it uses passive
Bluetooth scanning. Wi-Fi message content is cut off inside the radio helper, so it is never stored or
shown. Nothing is sent to the internet. Jobs are in `~/.local/share/sitr`, readable only by your user.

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
