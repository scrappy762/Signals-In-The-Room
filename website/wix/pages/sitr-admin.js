// Page code for the "SITR Admin" page. Set the page's permissions so only site admins can open it
// (the backend functions also refuse anyone who isn't an admin).
//
// Elements (Properties panel → ID):
//   #adminDeviceInput   Text Input   device code
//   #lookupBtn          Button       "Look up"
//   #adminInfoText      Text         device details
//   #renewalInput       Text Input   renewal date, "YYYY-MM-DD" (empty = follow billing)
//   #noteInput          Text Input   note, e.g. "Acme Corp, invoice 1042"
//   #saveRenewalBtn     Button       "Save renewal date"
//   #adminQrImage       Image        starts hidden
//   #adminCodeText      Text         starts hidden
//   #adminMessageText   Text         feedback

import { adminSetRenewal, adminGetDevice } from 'backend/sitr.web';
import { qrDataUrl } from 'backend/sitrQr.web';

$w.onReady(function () {
  $w('#adminQrImage').hide();
  $w('#adminCodeText').hide();

  $w('#lookupBtn').onClick(async () => {
    const d = await adminGetDevice($w('#adminDeviceInput').value);
    if (!d.found) {
      $w('#adminInfoText').text = 'Not registered yet. Saving a renewal date will add it.';
      return;
    }
    $w('#adminInfoText').text =
      `${d.deviceCode} · ${d.memberId ? 'member ' + d.memberId : 'no account'}` +
      ` · renewal ${d.renewalDate || 'follows billing'}` + (d.lastIssued ? ` · last code ${d.lastIssued}` : '');
    $w('#renewalInput').value = d.renewalDate;
    $w('#noteInput').value = d.note;
  });

  $w('#saveRenewalBtn').onClick(async () => {
    $w('#saveRenewalBtn').disable();
    try {
      const r = await adminSetRenewal($w('#adminDeviceInput').value, $w('#renewalInput').value.trim(), $w('#noteInput').value);
      $w('#adminMessageText').text = r.message;
      $w('#adminQrImage').hide();
      $w('#adminCodeText').hide();
      if (r.code) {
        $w('#adminCodeText').text = r.code;
        $w('#adminCodeText').show();
        try {
          const url = await qrDataUrl(r.code);
          if (url) {
            $w('#adminQrImage').src = url;
            $w('#adminQrImage').show();
          }
        } catch (e) {
          // QR package not installed; the text code still works.
        }
      }
    } finally {
      $w('#saveRenewalBtn').enable();
    }
  });
});
