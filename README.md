# Signals in the Room

Offline Android TSCM field app for operators, by Red One Collective.

- App ID: `com.redonecollective.sitr`
- Runs on a phone with no network connection. Listens only (Wi-Fi, Bluetooth LE, cell, GNSS).
- Based on [Fieldwatch](https://github.com/OffGridPete/Fieldwatch) (MIT). See `NOTICE` and `LICENSE`.

## Builds

Every push to `main` runs the unit tests and builds a debug APK in GitHub Actions.
Download it from the **Actions** tab → latest run → **Artifacts** → `SITR-<version>` (e.g. SITR-0.1.12).

## Offline

The app never uses the internet. The INTERNET permission is kept only for two local links:
the external SDR driver on this phone (127.0.0.1) and an optional TAK feed on a local network.

- **Offline maps:** Settings → Location & maps → Import map file (raster `.mbtiles`).
- **Known-camera lists:** Settings → Known cameras → Choose file (GeoJSON, plain or `.gz`).
- **Signature catalog updates:** Settings → Signatures → Import.
- **App updates:** install a newer `SITR-<version>.apk` by hand.

## External SDR (24 MHz – 1.7 GHz)

1. Install the free **Rtl-sdr driver** app (`marto.rtl_tcp_andro`, the driver RF Analyzer uses) on the phone.
2. Plug the receiver in with a USB-C OTG adapter.
3. Choose **External SDR · 24 MHz – 1.7 GHz** as the receiver, then open **Spectrum** from the header.
4. Connect, start a sweep, optionally save a baseline outside the room, then sweep the room. Save the signal list as CSV for analysis.

## External SDR (1 MHz – 6 GHz, HackRF One and compatible)

1. Plug the receiver in through a **powered** USB-C OTG hub (it draws about 500 mA).
2. Choose **External SDR · 1 MHz – 6 GHz** as the receiver, open **Spectrum**, tap **Connect receiver** and allow USB access.
3. No driver app is needed; the app talks to the receiver directly over USB (receive only, RF amp off).

Hits are ranked with the TSCM frequency plan in `domain/TscmFrequencyPlan.kt`.

## Roadmap

1. Renamed, rebranded fork (this build).
2. Offline only: remove update check, catalog download, online maps and place names.
3. Stricter US cellular downgrade alerts (any 2G camp, now that US 2G is retired).
4. Signed offline license files for the subscription.
5. TSCM sweep mode (baseline vs. room) and a TSCM signature overlay.

`docs/reference/` holds Fieldwatch's design notes, kept for reference while porting.
