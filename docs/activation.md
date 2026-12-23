# Activation: website and server guide

> **No longer used by the app.** SITR is free and current versions have no activation or check-in. This is
> kept only for phones still running an older version, which lock the external receivers without a code.

The app is free. A yearly subscription unlocks the **external receivers** (the two SDR ranges and the
SITR RX-1). Phone scanning, Network Check, reports and saved data never need a subscription.

Each activation code covers **one phone for one year**. The app checks codes offline, so phones that
never go online can still be activated.

## How the pieces fit

1. **Device code.** The app shows a 13-character device code in Settings → Activation, e.g.
   `9SJD-YRDT-Z4TY6`. It is the first 8 bytes of SHA-256 of `"sitr-device:" + ANDROID_ID`, in
   Crockford base32. It stays the same until the phone is factory reset or the app's signing key changes.
2. **Account.** The customer creates an account on redonecollective.com, buys the subscription, and
   registers their device code (one device per subscription).
3. **Activation code.** The server signs a code for that device, valid for the paid year. The customer
   gets it in one of two ways:
   - **Online check-in:** the app POSTs its device code to the check-in endpoint (below) and the server
     answers with the code.
   - **Offline:** the account page shows the code as a QR code (and as text). The app scans it.
4. **In the app.** The code is verified with the public key built into the app. The receivers unlock
   until the expiry day, with reminders from 30 days before and a 30-day grace period after.

## The signing key

- Make it once with `python3 scripts/sitr_license.py keygen --out sitr-private.pem`.
- The **private** key signs codes. Keep it only on the server (or an offline machine), backed up, never
  in Git, never in the app. Anyone with it can make codes.
- Put the printed **public** key in `ActivationKeys.kt` as `PRODUCTION` and remove the `DEV` key before
  selling. Codes signed with the dev key then stop working.
- If the private key ever leaks: make a new pair, ship an app update with only the new public key, and
  reissue codes to paying customers.

## Code format

`SITR1-` followed by Crockford base32 (alphabet `0123456789ABCDEFGHJKMNPQRSTVWXYZ`, no padding) of:

| Bytes | Field |
|---|---|
| 1 | version, `1` |
| 8 | device hash (from the device code) |
| 1 | plan, `1` = external receivers |
| 2 | issued day, days since 1970-01-01, big-endian |
| 2 | expires day, big-endian |
| 4 | serial, big-endian (your record number for the code) |
| rest | DER-encoded ECDSA P-256 signature (SHA-256) over the 18 bytes above |

`scripts/sitr_license.py` implements it: `issue` makes a code (and a QR PNG with `--qr`), `check`
verifies one. Port that function to your server's language, or call the script.

## Check-in endpoint

`POST https://www.redonecollective.com/_functions/sitrCheckIn` (a Wix Velo HTTP function; the code is in
[`website/wix/`](../website/wix/README.md). Change `CHECK_IN_URL` in `ActivationKeys.kt` if it moves).

Request body (JSON):

```json
{"device": "9SJD-YRDT-Z4TY6", "app": "0.1.18"}
```

Responses:

| Status | Body | When |
|---|---|---|
| 200 | the code as plain text, `SITR1-…` | device is registered to an account with an active subscription |
| 402 | anything | registered, but no active subscription |
| 404 | anything | device code not registered to any account |

Rules for the server:

- **Expiry:** set expires to the end of the paid period (not 365 days from the check-in), so checking in
  early doesn't add time.
- **One device:** a subscription has one device code. Let customers move it to a new phone from their
  account page (for example, once every 90 days) so a lost phone isn't a support ticket.
- **Serials:** give every issued code a unique serial and log it with the account and device, so you can
  answer support questions.
- **Rate limit** the endpoint per IP and per device code.
- The app sends nothing else: no location, no scan data, no personal details.

## Automatic check-in and reminders

A daily background job in the app:

- **Checks in silently** when the phone already has a validated internet connection and automatic check-in
  is on (Settings → Activation, on by default): weekly while active, daily in the last 30 days, the grace
  period and after expiry. It never checks in before the first activation.
- **Takes the server's answer**: the newest code replaces the stored one, including an earlier date an admin
  has set, so admin changes reach phones at their next check-in.
- **Shows reminders** as notifications at 30, 7 and 1 days before expiry, when the grace period starts, and
  when the receivers lock. Each shows once per code.

## Admin renewal dates

Each `SitrDevices` row may carry `expiresOverride` (and `adminNote`). When set, codes for that device expire
on that date and no Pricing Plan order is needed: use it to extend, shorten or comp access, and for
companies that pay by invoice. The "SITR Admin" page (`website/wix/pages/sitr-admin.js`) sets it, creates
the device row if needed, and shows the new code and QR. Clearing it returns the device to billing.

## What the app does at each state

| State | Receivers | Shown in Settings → Activation |
|---|---|---|
| No code | locked | Not activated |
| Active | unlocked | Active until <date> |
| Last 30 days | unlocked | Check in within N days |
| Expired, first 30 days | unlocked | Grace period: N days left |
| Expired after grace | locked | Expired, check in |
| Phone date set back | locked | Set the correct date |
| Code for another phone / not genuine | locked | explains why |

The app remembers the latest date it has seen (phone clock and GPS time), so winding the clock back
does not extend a code.

## Limits

An app-side check stops casual sharing and fake codes. It does not stop someone who modifies the APK.
Keep release builds minified, and treat the subscription terms (EULA) as the real protection.
