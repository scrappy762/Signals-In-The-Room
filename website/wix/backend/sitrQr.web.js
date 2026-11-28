// backend/sitrQr.web.js
// Turns an activation code into a QR image for the "My SITR" page.
// Needs the npm package "qrcode" (Code panel → Packages & Apps → install "qrcode").
// Kept in its own file so the rest of the page still works if the package isn't installed.

import { Permissions, webMethod } from '@wix/web-methods';
import QRCode from 'qrcode';

export const qrDataUrl = webMethod(Permissions.SiteMember, async (text) => {
  const value = String(text || '');
  if (!value.startsWith('SITR1-') || value.length > 400) return '';
  return QRCode.toDataURL(value, { errorCorrectionLevel: 'M', margin: 2, width: 360 });
});
