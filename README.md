# Signals in the Room

Offline Android TSCM field app for operators, by Red One Collective.

- App ID: `com.redonecollective.sitr`
- Runs on a phone with no network connection. Listens only (Wi-Fi, Bluetooth LE, cell, GNSS).
- Based on [Fieldwatch](https://github.com/OffGridPete/Fieldwatch) (MIT). See `NOTICE` and `LICENSE`.

## Builds

Every push to `main` runs the unit tests and builds a debug APK in GitHub Actions.
Download it from the **Actions** tab → latest run → **Artifacts** → `signals-in-the-room-debug-apk`.

## Roadmap

1. Renamed, rebranded fork (this build).
2. Offline only: remove update check, catalog download, online maps and place names.
3. Stricter US cellular downgrade alerts (any 2G camp, now that US 2G is retired).
4. Signed offline license files for the subscription.
5. TSCM sweep mode (baseline vs. room) and a TSCM signature overlay.

`docs/reference/` holds Fieldwatch's design notes, kept for reference while porting.
