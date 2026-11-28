// backend/http-functions.js
// Online check-in for the Signals in the Room app:
//   POST https://www.redonecollective.com/_functions/sitrCheckIn
//   body {"device":"K7Q2-9XMA-B4D1R","app":"0.1.19"}
// Answers 200 with the activation code as plain text, 402 with no active subscription,
// 404 when the device isn't registered to any account. The app sends nothing else.

import { response } from 'wix-http-functions';
import { issueForDevice } from 'backend/sitrLicense';

function reply(status, body) {
  return response({
    status,
    headers: { 'Content-Type': 'text/plain; charset=utf-8', 'Cache-Control': 'no-store' },
    body,
  });
}

export async function post_sitrCheckIn(request) {
  let device = '';
  try {
    const body = await request.body.json();
    device = String((body && body.device) || '');
  } catch (e) {
    return reply(400, 'Send JSON with a "device" field.');
  }
  try {
    const result = await issueForDevice(device, 'app-check-in');
    return reply(result.status, result.status === 200 ? result.code : result.message);
  } catch (e) {
    console.error('sitrCheckIn failed', e);
    return reply(500, 'Check-in failed. Try again later.');
  }
}
