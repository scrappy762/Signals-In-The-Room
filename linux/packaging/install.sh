#!/bin/bash
# Installs Signals in the Room for every user of this computer. Run from the unpacked folder: sudo ./install.sh
# Remove it again with: sudo /opt/sitr/uninstall.sh
set -euo pipefail
here=$(cd "$(dirname "$(readlink -f "$0")")" && pwd)

if [ "$(id -u)" -ne 0 ]; then
  echo "Run this with sudo: sudo ./install.sh" >&2
  exit 1
fi
if [ ! -x "$here/sitr/bin/sitr" ]; then
  echo "The app folder is missing. Unpack the whole download first, then run install.sh from inside it." >&2
  exit 1
fi

if command -v dpkg-query >/dev/null && dpkg-query -W -f '${Status}' sitr 2>/dev/null | grep -q '^install ok installed'; then
  echo "SITR is already installed from its .deb file. To update it, install the newer .deb instead." >&2
  exit 1
fi

for b in chromium chromium-browser google-chrome google-chrome-stable; do
  if command -v "$b" >/dev/null; then have_browser=1; fi
done
browser=()
if [ -z "${have_browser:-}" ]; then browser=(chromium); fi

# The receiver tools are only used with a spectrum receiver, so the app is still installed without them.
no_sdr() { echo "The RTL-SDR and HackRF tools were not installed. Everything else will work."; }
no_mic() { echo "The sound tools were not installed. Everything but the ultrasound check will work."; }
if command -v dnf >/dev/null; then
  dnf install -y iw iproute polkit python3 "${browser[@]}"
  dnf install -y rtl-sdr hackrf || no_sdr
  dnf install -y alsa-utils || no_mic
elif command -v apt-get >/dev/null; then
  apt-get update
  apt-get install -y iw iproute2 polkitd pkexec python3
  if [ ${#browser[@]} -gt 0 ]; then
    apt-get install -y chromium || echo "Chromium was not installed. The app will open in your browser, and reports will be web pages, not PDFs."
  fi
  apt-get install -y rtl-sdr hackrf || no_sdr
  apt-get install -y alsa-utils || no_mic
else
  echo "This is neither Fedora nor Debian. Install iw, polkit, python3 and Chromium yourself, plus rtl-sdr or hackrf for a receiver and alsa-utils for the ultrasound check."
fi

rm -rf /opt/sitr.new
cp -r "$here/sitr" /opt/sitr.new
install -d -m 755 /opt/sitr.new/helper
install -m 755 "$here/sitr-radio" /opt/sitr.new/helper/sitr-radio
install -m 755 "$here/uninstall.sh" /opt/sitr.new/uninstall.sh
# The helper runs as root, so nobody else may be able to change it.
chown -R root:root /opt/sitr.new
chmod -R go-w /opt/sitr.new
rm -rf /opt/sitr
mv /opt/sitr.new /opt/sitr
if command -v restorecon >/dev/null; then restorecon -R /opt/sitr || true; fi

install -D -m 644 "$here/com.redonecollective.sitr.policy" /usr/share/polkit-1/actions/com.redonecollective.sitr.policy
install -D -m 644 "$here/sitr.desktop" /usr/share/applications/sitr.desktop
install -D -m 644 "$here/sitr.png" /usr/share/icons/hicolor/192x192/apps/sitr.png
install -d /usr/local/bin
ln -sfn /opt/sitr/bin/sitr /usr/local/bin/sitr
if command -v gtk-update-icon-cache >/dev/null; then gtk-update-icon-cache -q /usr/share/icons/hicolor || true; fi

echo
echo "Installed. Open \"Signals in the Room\" from your applications, or type: sitr"
