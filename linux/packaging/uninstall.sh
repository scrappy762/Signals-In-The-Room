#!/bin/bash
# Removes the app. Jobs and reports in ~/.local/share/sitr are kept.
set -euo pipefail
if [ "$(id -u)" -ne 0 ]; then
  echo "Run this with sudo: sudo /opt/sitr/uninstall.sh" >&2
  exit 1
fi
rm -f /usr/local/bin/sitr /usr/share/applications/sitr.desktop /usr/share/icons/hicolor/192x192/apps/sitr.png \
  /usr/share/polkit-1/actions/com.redonecollective.sitr.policy
rm -rf /opt/sitr
echo "Removed. Your jobs and reports are still in ~/.local/share/sitr"
