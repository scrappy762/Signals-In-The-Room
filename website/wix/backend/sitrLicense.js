// backend/sitrLicense.js
// Signals in the Room activation codes: shared logic for the check-in endpoint and the member page.
// Code format matches the app (domain/license/Activation.kt) and scripts/sitr_license.py.

import crypto from 'crypto';
import wixData from 'wix-data';
import { getSecret } from 'wix-secrets-backend';
import { orders } from '@wix/pricing-plans';
import { auth } from '@wix/essentials';

/** The Pricing Plan that unlocks the external receivers ("SITR Receivers – 1 Device / Year"). */
export const SITR_PLAN_ID = 'f98010c0-cdbf-4fdf-955c-ddadba8e7acd';

/** Secrets Manager entry holding the private signing key (PEM, PKCS#8). */
const KEY_SECRET = 'SITR_SIGNING_KEY';

/** CMS collections (create these first, admin-only permissions). */
export const DEVICES = 'SitrDevices';
export const CODES = 'SitrCodes';

/** Days a member must wait before moving the subscription to a different device. */
export const DEVICE_MOVE_DAYS = 90;

const ALPHABET = '0123456789ABCDEFGHJKMNPQRSTVWXYZ';
const PREFIX = 'SITR1';
const VERSION = 1;
const PLAN_RECEIVERS = 1;
const DAY_MS = 86400000;
const NO_AUTH = { suppressAuth: true };

// ---------- encoding ----------

function base32(bytes) {
  let out = '';
  let buffer = 0;
  let bits = 0;
  for (const b of bytes) {
    buffer = (buffer << 8) | b;
    bits += 8;
    while (bits >= 5) {
      out += ALPHABET[(buffer >> (bits - 5)) & 31];
      bits -= 5;
    }
    buffer &= (1 << bits) - 1;
  }
  if (bits > 0) out += ALPHABET[(buffer << (5 - bits)) & 31];
  return out;
}

function unbase32(text) {
  const out = [];
  let buffer = 0;
  let bits = 0;
  for (const raw of text.toUpperCase()) {
    const c = raw === 'O' ? '0' : (raw === 'I' || raw === 'L') ? '1' : raw;
    const v = ALPHABET.indexOf(c);
    if (v < 0) return null;
    buffer = (buffer << 5) | v;
    bits += 5;
    if (bits >= 8) {
      out.push((buffer >> (bits - 8)) & 0xff);
      bits -= 8;
    }
    buffer &= 0xff;
  }
  return Buffer.from(out);
}

/** "9sjd yrdt-z4ty6" → "9SJD-YRDT-Z4TY6", or null if it isn't a device code. */
export function normalizeDeviceCode(code) {
  const clean = String(code || '').toUpperCase().replace(/[^0-9A-Z]/g, '');
  if (clean.length !== 13) return null;
  const hash = unbase32(clean);
  if (!hash || hash.length !== 8) return null;
  const s = base32(hash);
  return `${s.slice(0, 4)}-${s.slice(4, 8)}-${s.slice(8)}`;
}

function epochDay(date) {
  return Math.floor(new Date(date).getTime() / DAY_MS);
}

function dayText(day) {
  return new Date(day * DAY_MS).toISOString().slice(0, 10);
}

/** Signs a code for one device. Days count from 1970-01-01. */
export function buildCode(privatePem, deviceCode, issuedDay, expiresDay, serial) {
  const hash = unbase32(deviceCode.replace(/-/g, ''));
  const payload = Buffer.alloc(18);
  payload[0] = VERSION;
  hash.copy(payload, 1);
  payload[9] = PLAN_RECEIVERS;
  payload.writeUInt16BE(issuedDay, 10);
  payload.writeUInt16BE(expiresDay, 12);
  payload.writeUInt32BE(serial >>> 0, 14);
  const key = crypto.createPrivateKey(privatePem);
  const sig = crypto.sign('sha256', payload, key); // EC keys sign as DER by default
  return `${PREFIX}-` + base32(Buffer.concat([payload, sig]));
}

// ---------- subscription lookup ----------

const elevatedListOrders = auth.elevate(orders.managementListOrders);

/** The member's active SITR order, or null. */
export async function activeOrderFor(memberId) {
  const result = await elevatedListOrders({
    buyerIds: [memberId],
    planIds: [SITR_PLAN_ID],
    orderStatuses: ['ACTIVE'],
  });
  const list = (result && result.orders) || [];
  return list[0] || null;
}

/** Last day the member has paid for: end of the current cycle, else the order end, else a year from start. */
export function paidThroughDay(order) {
  const cycleEnd = order.currentCycle && order.currentCycle.endedDate;
  if (cycleEnd) return epochDay(cycleEnd);
  if (order.endDate) return epochDay(order.endDate);
  const start = order.startDate ? new Date(order.startDate) : new Date();
  return epochDay(start.getTime() + 365 * DAY_MS);
}

// ---------- devices and codes ----------

export async function deviceForMember(memberId) {
  const r = await wixData.query(DEVICES).eq('memberId', memberId).limit(1).find(NO_AUTH);
  return r.items[0] || null;
}

export async function deviceByCode(deviceCode) {
  const r = await wixData.query(DEVICES).eq('deviceCode', deviceCode).limit(1).find(NO_AUTH);
  return r.items[0] || null;
}

/**
 * Whether a member may use SITR: an active SITR plan order, or a renewal date an admin set on their
 * device row (expiresOverride). Returns { ok, source: 'plan' | 'admin', order, paidThroughDay }.
 */
export async function entitlementFor(memberId) {
  const device = await deviceForMember(memberId);
  if (device && device.expiresOverride) {
    return { ok: true, source: 'admin', order: null, paidThroughDay: epochDay(device.expiresOverride) };
  }
  const order = await activeOrderFor(memberId);
  if (order) return { ok: true, source: 'plan', order, paidThroughDay: paidThroughDay(order) };
  return { ok: false };
}

/**
 * Registers or moves the member's one device. Returns { ok, message, device }.
 * A device code already registered to another member is refused.
 */
export async function registerDevice(memberId, rawCode) {
  const deviceCode = normalizeDeviceCode(rawCode);
  if (!deviceCode) return { ok: false, message: 'That is not a device code. It looks like K7Q2-9XMA-B4D1R, in the app under Settings \u2192 Activation.' };
  const taken = await deviceByCode(deviceCode);
  if (taken && taken.memberId && taken.memberId !== memberId) {
    return { ok: false, message: 'That device is already registered to another account. Contact support if this is your device.' };
  }
  const mine = await deviceForMember(memberId);
  const now = new Date();
  if (mine && mine.deviceCode === deviceCode) return { ok: true, message: 'This device is already registered.', device: mine };
  if (mine) {
    const days = (now.getTime() - new Date(mine.registeredDate).getTime()) / DAY_MS;
    if (days < DEVICE_MOVE_DAYS) {
      const wait = Math.ceil(DEVICE_MOVE_DAYS - days);
      return { ok: false, message: `You can move your subscription to a new device in ${wait} day${wait === 1 ? '' : 's'}. Contact support if your phone was lost or replaced.` };
    }
    const moved = await wixData.update(DEVICES, { ...mine, deviceCode, registeredDate: now, previousDeviceCode: mine.deviceCode }, NO_AUTH);
    return { ok: true, message: 'Your subscription has moved to this device.', device: moved };
  }
  if (taken && !taken.memberId) {
    // An admin added this device without an account; attach it to the member now.
    const claimed = await wixData.update(DEVICES, { ...taken, memberId, registeredDate: now }, NO_AUTH);
    return { ok: true, message: 'Device registered.', device: claimed };
  }
  const added = await wixData.insert(DEVICES, { memberId, deviceCode, registeredDate: now }, NO_AUTH);
  return { ok: true, message: 'Device registered.', device: added };
}

/** Issues a code for a member's registered device. { status: 200, code, expires } or { status, message }. */
export async function issueForMember(memberId, via) {
  const device = await deviceForMember(memberId);
  if (!device) return { status: 404, message: 'No device registered. Add your device code first.' };
  return issueFor(device, via);
}

/** Issues a code for a device code (online check-in from the app, or the admin page). */
export async function issueForDevice(rawCode, via) {
  const deviceCode = normalizeDeviceCode(rawCode);
  if (!deviceCode) return { status: 400, message: 'Bad device code.' };
  const device = await deviceByCode(deviceCode);
  if (!device) return { status: 404, message: 'Device not registered.' };
  return issueFor(device, via);
}

/**
 * Expiry comes from the admin's renewal date when one is set on the device row (expiresOverride),
 * otherwise from the end of the member's paid period, never more than ~13 months ahead.
 * An admin date may be earlier or later than billing: the app takes the newest code it receives.
 */
async function issueFor(device, via) {
  const today = epochDay(new Date());
  let expires;
  let orderId = '';
  if (device.expiresOverride) {
    expires = Math.min(epochDay(device.expiresOverride), today + 3650);
  } else {
    if (!device.memberId) return { status: 402, message: 'No subscription for this device.' };
    const order = await activeOrderFor(device.memberId);
    if (!order) return { status: 402, message: 'No active SITR subscription on this account.' };
    expires = Math.min(paidThroughDay(order), today + 400);
    orderId = order._id;
  }
  if (expires < today) return { status: 402, message: 'The subscription period has ended.' };
  const serial = Math.floor(Date.now() / 1000) >>> 0;
  const pem = await getSecret(KEY_SECRET);
  const code = buildCode(pem, device.deviceCode, today, expires, serial);
  await wixData.insert(CODES, {
    memberId: device.memberId || '',
    deviceCode: device.deviceCode,
    serial,
    orderId,
    issuedDate: new Date(),
    expiresOn: dayText(expires),
    via,
  }, NO_AUTH);
  await wixData.update(DEVICES, { ...device, lastIssuedDate: new Date(), lastSerial: serial }, NO_AUTH);
  return { status: 200, code, expires: dayText(expires) };
}
