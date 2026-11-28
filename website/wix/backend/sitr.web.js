// backend/sitr.web.js
// Functions for the "My SITR" member page and the "SITR Admin" page.
// Member functions act only on the signed-in member's own data; admin functions need site admin rights.

import { Permissions, webMethod } from '@wix/web-methods';
import { members } from '@wix/members';
import wixData from 'wix-data';
import {
  DEVICES,
  deviceForMember,
  deviceByCode,
  entitlementFor,
  registerDevice,
  issueForMember,
  issueForDevice,
  normalizeDeviceCode,
} from 'backend/sitrLicense';

const NO_AUTH = { suppressAuth: true };

function dayText(day) {
  return new Date(day * 86400000).toISOString().slice(0, 10);
}

/** The signed-in member's ID, from Wix, never from page input. */
async function myMemberId() {
  const r = await members.getCurrentMember();
  const m = r && (r.member || r);
  return m && m._id;
}

// ---------- member page ----------

/** Page state: entitlement, registered device, last code date. */
export const getMySitr = webMethod(Permissions.SiteMember, async () => {
  const memberId = await myMemberId();
  if (!memberId) return { subscribed: false };
  const ent = await entitlementFor(memberId);
  const device = await deviceForMember(memberId);
  return {
    subscribed: ent.ok,
    source: ent.ok ? ent.source : '',
    paidThrough: ent.ok ? dayText(ent.paidThroughDay) : '',
    deviceCode: device ? device.deviceCode : '',
    lastIssued: device && device.lastIssuedDate ? new Date(device.lastIssuedDate).toISOString().slice(0, 10) : '',
  };
});

/** Registers (or, after 90 days, moves) the member's one device. */
export const saveMyDevice = webMethod(Permissions.SiteMember, async (deviceCode) => {
  const memberId = await myMemberId();
  if (!memberId) return { ok: false, message: 'Please sign in.' };
  const ent = await entitlementFor(memberId);
  if (!ent.ok) {
    // An admin may have added this device for the member's company before they signed up.
    const pre = await deviceByCode(normalizeDeviceCode(deviceCode) || '');
    if (!(pre && !pre.memberId && pre.expiresOverride)) {
      return { ok: false, message: 'You need an active SITR subscription first.' };
    }
  }
  const result = await registerDevice(memberId, deviceCode);
  return { ok: result.ok, message: result.message, deviceCode: result.device ? result.device.deviceCode : '' };
});

/** Issues this year's code for the member's device, for the QR code and copy box. */
export const getMyActivationCode = webMethod(Permissions.SiteMember, async () => {
  const memberId = await myMemberId();
  if (!memberId) return { ok: false, message: 'Please sign in.' };
  const result = await issueForMember(memberId, 'member-page');
  if (result.status !== 200) return { ok: false, message: result.message };
  return { ok: true, code: result.code, expires: result.expires };
});

// ---------- admin page ----------

/**
 * Sets (or clears, with an empty date) the renewal date for a device, then issues a code for it.
 * Creates the device row if it doesn't exist yet: use this for companies that pay by invoice.
 * renewalDate: "YYYY-MM-DD" or "".
 */
export const adminSetRenewal = webMethod(Permissions.Admin, async (rawDeviceCode, renewalDate, note) => {
  const deviceCode = normalizeDeviceCode(rawDeviceCode);
  if (!deviceCode) return { ok: false, message: 'Not a device code.' };
  const when = renewalDate ? new Date(`${renewalDate}T23:59:59Z`) : null;
  if (renewalDate && isNaN(when.getTime())) return { ok: false, message: 'Use a date like 2027-12-31.' };
  const existing = await deviceByCode(deviceCode);
  const fields = { expiresOverride: when, adminNote: String(note || '').slice(0, 300) };
  if (existing) {
    await wixData.update(DEVICES, { ...existing, ...fields }, NO_AUTH);
  } else {
    await wixData.insert(DEVICES, { deviceCode, memberId: '', registeredDate: new Date(), ...fields }, NO_AUTH);
  }
  if (!when) return { ok: true, message: 'Renewal date cleared: this device follows its billing again.' };
  const issued = await issueForDevice(deviceCode, 'admin');
  if (issued.status !== 200) return { ok: true, message: `Saved. No code issued: ${issued.message}` };
  return { ok: true, message: `Saved. Valid until ${issued.expires}. The phone picks it up at its next check-in, or scan this code.`, code: issued.code };
});

/** Looks up a device for the admin page. */
export const adminGetDevice = webMethod(Permissions.Admin, async (rawDeviceCode) => {
  const d = await deviceByCode(normalizeDeviceCode(rawDeviceCode) || '');
  if (!d) return { found: false };
  return {
    found: true,
    deviceCode: d.deviceCode,
    memberId: d.memberId || '',
    renewalDate: d.expiresOverride ? new Date(d.expiresOverride).toISOString().slice(0, 10) : '',
    note: d.adminNote || '',
    lastIssued: d.lastIssuedDate ? new Date(d.lastIssuedDate).toISOString().slice(0, 10) : '',
  };
});
