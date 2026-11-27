#!/usr/bin/env python3
"""
Signals in the Room activation codes: make signing keys, issue yearly codes, check codes.

The private key signs codes and must stay on the Red One Collective server (or an offline
machine). Never commit it. The public key goes in the app's ActivationKeys.kt.

    pip install cryptography            # qrcode[pil] too, for --qr
    python3 scripts/sitr_license.py keygen --out sitr-private.pem
    python3 scripts/sitr_license.py issue --key sitr-private.pem --device K7Q2-9XMA-B4D1R --days 365 --serial 1001
    python3 scripts/sitr_license.py issue ... --qr code.png
    python3 scripts/sitr_license.py check --pub <base64 public key> --code SITR1-...

Format (matches Activation.kt): "SITR1-" + Crockford base32 of
payload(18) = version(1) device hash(8) plan(1) issued day(2) expires day(2) serial(4),
followed by a DER ECDSA P-256 / SHA-256 signature over the payload. Days count from 1970-01-01.
"""
import argparse
import base64
import datetime as dt
import struct
import sys

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
PREFIX = "SITR1"
VERSION = 1
PLAN_RECEIVERS = 1
EPOCH = dt.date(1970, 1, 1)


def b32(data: bytes) -> str:
    out, buf, bits = [], 0, 0
    for b in data:
        buf = (buf << 8) | b
        bits += 8
        while bits >= 5:
            out.append(ALPHABET[(buf >> (bits - 5)) & 31])
            bits -= 5
        buf &= (1 << bits) - 1 if bits else 0
    if bits:
        out.append(ALPHABET[(buf << (5 - bits)) & 31])
    return "".join(out)


def unb32(text: str) -> bytes:
    out, buf, bits = bytearray(), 0, 0
    for ch in text.upper():
        ch = {"O": "0", "I": "1", "L": "1"}.get(ch, ch)
        v = ALPHABET.index(ch)
        buf = (buf << 5) | v
        bits += 5
        if bits >= 8:
            out.append((buf >> (bits - 8)) & 0xFF)
            bits -= 8
        buf &= 0xFF
    return bytes(out)


def device_hash(code: str) -> bytes:
    if code.upper() == "ANY":
        # Master test code: accepted on any phone, but only when signed with the DEV key.
        return bytes(8)
    clean = "".join(c for c in code if c.isalnum())
    if len(clean) != 13:
        sys.exit("Device code must be 13 letters/digits, like K7Q2-9XMA-B4D1R")
    h = unb32(clean)
    if len(h) != 8:
        sys.exit("Bad device code")
    return h


def day(d: dt.date) -> int:
    return (d - EPOCH).days


def cmd_keygen(a):
    key = ec.generate_private_key(ec.SECP256R1())
    pem = key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption())
    with open(a.out, "wb") as f:
        f.write(pem)
    pub = key.public_key().public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)
    print(f"Private key written to {a.out}. Keep it secret and backed up; never commit it.")
    print("Public key for ActivationKeys.kt:")
    print(base64.b64encode(pub).decode())


def issue(private_pem: bytes, device: str, days: int, serial: int, start: dt.date) -> str:
    key = serialization.load_pem_private_key(private_pem, password=None)
    issued = day(start)
    expires = issued + days
    if not (0 <= serial < 2**32):
        sys.exit("Serial must fit in 32 bits")
    payload = bytes([VERSION]) + device_hash(device) + bytes([PLAN_RECEIVERS]) + struct.pack(">HHI", issued, expires, serial)
    sig = key.sign(payload, ec.ECDSA(hashes.SHA256()))
    return f"{PREFIX}-" + b32(payload + sig)


def cmd_issue(a):
    start = dt.date.fromisoformat(a.start) if a.start else dt.date.today()
    with open(a.key, "rb") as f:
        code = issue(f.read(), a.device, a.days, a.serial, start)
    print(code)
    print(f"Valid {start} to {start + dt.timedelta(days=a.days)} for device {a.device}", file=sys.stderr)
    if a.qr:
        import qrcode  # pip install qrcode[pil]
        qrcode.make(code).save(a.qr)
        print(f"QR written to {a.qr}", file=sys.stderr)


def cmd_check(a):
    clean = "".join(c for c in a.code.upper() if c.isalnum())
    if not clean.startswith(PREFIX):
        sys.exit("Not a SITR1 code")
    raw = unb32(clean[len(PREFIX):])
    payload, sig = raw[:18], raw[18:]
    pub = serialization.load_der_public_key(base64.b64decode(a.pub))
    try:
        pub.verify(sig, payload, ec.ECDSA(hashes.SHA256()))
    except InvalidSignature:
        sys.exit("Signature does NOT match this public key")
    ver, dev, plan = payload[0], payload[1:9], payload[9]
    issued, expires, serial = struct.unpack(">HHI", payload[10:18])
    dev_code = b32(dev)
    print(f"OK  version {ver}  plan {plan}  serial {serial}")
    print(f"device {dev_code[:4]}-{dev_code[4:8]}-{dev_code[8:]}")
    print(f"issued {EPOCH + dt.timedelta(days=issued)}  expires {EPOCH + dt.timedelta(days=expires)}")


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="cmd", required=True)
    k = sub.add_parser("keygen", help="make a new signing key pair")
    k.add_argument("--out", required=True)
    k.set_defaults(fn=cmd_keygen)
    i = sub.add_parser("issue", help="issue a code for one device")
    i.add_argument("--key", required=True, help="private key PEM")
    i.add_argument("--device", required=True, help="device code shown in the app, or ANY for a master test code (honoured only with the DEV key)")
    i.add_argument("--days", type=int, default=365)
    i.add_argument("--serial", type=int, required=True, help="unique number per code, for your records")
    i.add_argument("--start", help="YYYY-MM-DD, default today")
    i.add_argument("--qr", help="also write a QR code PNG")
    i.set_defaults(fn=cmd_issue)
    c = sub.add_parser("check", help="verify a code against a public key")
    c.add_argument("--pub", required=True)
    c.add_argument("--code", required=True)
    c.set_defaults(fn=cmd_check)
    a = p.parse_args()
    a.fn(a)


if __name__ == "__main__":
    main()
