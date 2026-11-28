// Page code for the "My SITR" member page.
//
// Add these elements to the page (Properties panel → ID):
//   #statusText      Text        subscription status
//   #deviceInput     Text Input  placeholder "Device code, e.g. K7Q2-9XMA-B4D1R"
//   #saveDeviceBtn   Button      "Save device"
//   #deviceText      Text        registered device
//   #getCodeBtn      Button      "Get activation code"
//   #qrImage         Image       starts hidden
//   #codeText        Text        starts hidden; the code as text
//   #copyBtn         Button      "Copy code", starts hidden
//   #messageText     Text        feedback
//   #buyBtn          Button      "Subscribe", linked to the SITR plan; starts hidden
// Set the page's permissions to Members Only.

import { getMySitr, saveMyDevice, getMyActivationCode } from 'backend/sitr.web';
import { qrDataUrl } from 'backend/sitrQr.web';
import { copyToClipboard } from 'wix-window-frontend';

$w.onReady(async function () {
  $w('#qrImage').hide();
  $w('#codeText').hide();
  $w('#copyBtn').hide();
  $w('#messageText').text = '';
  await refresh();

  $w('#saveDeviceBtn').onClick(async () => {
    $w('#saveDeviceBtn').disable();
    try {
      const r = await saveMyDevice($w('#deviceInput').value);
      $w('#messageText').text = r.message;
      if (r.ok) await refresh();
    } finally {
      $w('#saveDeviceBtn').enable();
    }
  });

  $w('#getCodeBtn').onClick(async () => {
    $w('#getCodeBtn').disable();
    try {
      const r = await getMyActivationCode();
      if (!r.ok) {
        $w('#messageText').text = r.message;
        return;
      }
      $w('#codeText').text = r.code;
      $w('#codeText').show();
      $w('#copyBtn').show();
      $w('#messageText').text = `Valid until ${r.expires}. In the app: Settings → Activation → Scan QR code.`;
      try {
        const url = await qrDataUrl(r.code);
        if (url) {
          $w('#qrImage').src = url;
          $w('#qrImage').show();
        }
      } catch (e) {
        // QR package not installed: the text code still works (paste it in the app).
      }
    } finally {
      $w('#getCodeBtn').enable();
    }
  });

  $w('#copyBtn').onClick(() => copyToClipboard($w('#codeText').text));
});

async function refresh() {
  const s = await getMySitr();
  if (!s.subscribed) {
    $w('#statusText').text = 'No active SITR subscription on this account.';
    $w('#buyBtn').show();
    $w('#getCodeBtn').disable();
    $w('#saveDeviceBtn').disable();
    return;
  }
  $w('#buyBtn').hide();
  $w('#saveDeviceBtn').enable();
  $w('#statusText').text = s.source === 'admin'
    ? `SITR access active until ${s.paidThrough} (set by Red One Collective).`
    : `SITR subscription active, paid through ${s.paidThrough}.`;
  if (s.deviceCode) {
    $w('#deviceText').text = `Registered device: ${s.deviceCode}` + (s.lastIssued ? ` · last code ${s.lastIssued}` : '');
    $w('#getCodeBtn').enable();
  } else {
    $w('#deviceText').text = 'No device registered yet. Enter the device code from the app (Settings → Activation).';
    $w('#getCodeBtn').disable();
  }
}
