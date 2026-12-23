# SITR activation on the Red One Collective Wix site

> **No longer used by the app.** SITR is free and current versions have no activation or check-in. This is
> kept only for phones still running an older version, which lock the external receivers without a code.

This folder holds the Velo code that sells and issues yearly activation codes for the external receivers in
the Signals in the Room app. It runs on the live site, redonecollective.com.

## Already set up

- **Pricing Plan** "SITR Receivers – 1 Device / Year": $99 a year, renews until cancelled, public, one
  active subscription per member. Plan ID `f98010c0-cdbf-4fdf-955c-ddadba8e7acd` (in `sitrLicense.js`).
- Wix Members Area and Wix Payments were already installed.

## Files

| File | Goes in the Wix editor at | What it does |
|---|---|---|
| `backend/sitrLicense.js` | Backend → `sitrLicense.js` | Signs codes, looks up subscriptions, stores devices |
| `backend/http-functions.js` | Backend → `http-functions.js` | The app's online check-in: `POST /_functions/sitrCheckIn` |
| `backend/sitr.web.js` | Backend → `sitr.web.js` | Functions for the "My SITR" member page |
| `backend/sitrQr.web.js` | Backend → `sitrQr.web.js` | Makes the QR image (needs the `qrcode` package) |
| `pages/my-sitr.js` | Page code of the "My SITR" page | Register device, show code and QR |
| `pages/sitr-admin.js` | Page code of the "SITR Admin" page | Set a device's renewal date, issue its code |

If the site already has an `http-functions.js`, add the `post_sitrCheckIn` function and its imports to it
rather than replacing the file.

## Setup in the Wix editor

1. **Turn on Dev Mode** (Wix Editor: top menu, Dev Mode → Turn on Dev Mode).
2. **Packages.** In the Code panel, Packages & Apps, install `@wix/pricing-plans`, `@wix/members`,
   `@wix/essentials`, `@wix/web-methods` and `qrcode` if they aren't already available.
3. **Collections.** In the CMS, create two collections, each with permissions set to *Admin* for read and
   write (only the backend code touches them):
   - `SitrDevices`: `memberId` (Text), `deviceCode` (Text), `registeredDate` (Date and time),
     `previousDeviceCode` (Text), `lastIssuedDate` (Date and time), `lastSerial` (Number),
     `expiresOverride` (Date and time), `adminNote` (Text)
   - `SitrCodes`: `memberId` (Text), `deviceCode` (Text), `serial` (Number), `orderId` (Text),
     `issuedDate` (Date and time), `expiresOn` (Text), `via` (Text)
4. **Signing key.** Dashboard → Developer Tools → Secrets Manager → add a secret named
   `SITR_SIGNING_KEY` whose value is the whole private key PEM (including the BEGIN and END lines).
5. **Code.** Create the backend files above and paste in their contents.
6. **Member page.** Add a page "My SITR", set it to *Members only*, add the elements listed at the top of
   `pages/my-sitr.js` with those IDs, and paste the page code. Link `#buyBtn` to the SITR plan.
7. **Admin page.** Add a page "SITR Admin", set its permissions so only admins can open it, add the
   elements listed at the top of `pages/sitr-admin.js` and paste that page code.
8. **Publish** the site. HTTP functions only run on the published site.

## Test it

1. Buy the plan with a test account (or record a manual order for it in the Pricing Plans dashboard).
2. On "My SITR", enter the device code from the app (Settings → Activation) and save it.
3. Click **Get activation code** and scan the QR code in the app, or paste the code.
4. In the app, tap **Check in online** while connected: it should fetch a code by itself.
5. Check-in from a terminal:
   `curl -i -X POST https://www.redonecollective.com/_functions/sitrCheckIn -H 'Content-Type: application/json' -d '{"device":"XXXX-XXXX-XXXXX"}'`
   gives 404 for an unregistered device, 402 without an active subscription, 200 and a `SITR1-…` code
   otherwise.

## Setting a renewal date (admin)

Open **SITR Admin**, enter the device code, then a renewal date (`YYYY-MM-DD`) and an optional note, and
save. The date replaces billing for that device:

- **Extend or shorten** a customer's access, or give a free period.
- **Companies paying by invoice:** enter their device codes and the paid-through date. No Wix account or
  Pricing Plan order is needed; the phones activate with **Check in online**, or scan the QR code the admin
  page shows after saving.
- **Clear the date** to return the device to its normal billing.

The page issues a fresh code when you save. Phones pick up the new date at their next silent check-in
(weekly while active, daily in the last 30 days and after expiry), or straight away with **Check in online**
or the QR code. You can also edit `expiresOverride` directly in the `SitrDevices` collection.

An offline phone keeps the code it already has until it checks in: shortening a date only takes effect once
the phone receives the new code.

## Rules the code applies

- One device per member. A member can move their subscription to a new device once every 90 days; within
  that time the page tells them to contact support (you can edit or delete their row in `SitrDevices`).
- Codes expire at the end of the paid period (the order's current cycle), never more than about 13 months
  ahead, unless an admin renewal date is set. Checking in early doesn't add time.
- Every issued code is logged in `SitrCodes` with its serial, device, order and expiry.
- The app sends only the device code and app version to the check-in endpoint.
