#!/bin/bash
# Builds the Debian package from the folder package.sh made. Run package.sh first.
set -euo pipefail
cd "$(dirname "$0")/.."
from=$(ls -d build/package/SITR-Linux-*/)
name=$(basename "$from")
version=${name#SITR-Linux-}
version=${version%-*}
case ${name##*-} in
  x86_64) arch=amd64 ;;
  aarch64) arch=arm64 ;;
  *) echo "No Debian name for ${name##*-}" >&2; exit 1 ;;
esac
root=build/deb
out="build/package/sitr_${version}_$arch.deb"
rm -rf "$root" "$out"

install -d "$root/opt" "$root/usr/bin" "$root/DEBIAN"
cp -r "$from/sitr" "$root/opt/sitr"
install -D -m 755 "$from/sitr-radio" "$root/opt/sitr/helper/sitr-radio"
ln -s /opt/sitr/bin/sitr "$root/usr/bin/sitr"
install -D -m 644 "$from/com.redonecollective.sitr.policy" "$root/usr/share/polkit-1/actions/com.redonecollective.sitr.policy"
install -D -m 644 "$from/sitr.desktop" "$root/usr/share/applications/sitr.desktop"
install -D -m 644 "$from/sitr.png" "$root/usr/share/icons/hicolor/192x192/apps/sitr.png"
install -d "$root/usr/share/doc/sitr"
cat "$from/LICENSE" "$from/NOTICE" > "$root/usr/share/doc/sitr/copyright"
install -m 644 "$from/README.md" "$root/usr/share/doc/sitr/README.md"
chmod -R u=rwX,go=rX "$root"

cat > "$root/DEBIAN/control" <<CONTROL
Package: sitr
Version: $version
Architecture: $arch
Maintainer: Red One Collective <info@redonecollective.com>
Homepage: https://redonecollective.com
Section: net
Priority: optional
Installed-Size: $(du -sk "$root" | cut -f1)
Depends: libc6, zlib1g, iw, iproute2, polkitd, pkexec, python3, xdg-utils, chromium | google-chrome-stable | chromium-browser, rtl-sdr, hackrf, alsa-utils, libvulkan1
Description: Signals in the Room
 Surveys the Wi-Fi, Bluetooth and radio signals around you with this
 computer's own adapters, and makes a report. Captures only receive.
 An RTL-SDR or HackRF receiver is optional.
CONTROL

cat > "$root/DEBIAN/preinst" <<'PREINST'
#!/bin/sh
set -e
# A copy put in by install.sh is not known to the package system. It is cleared first, because its leftover
# uninstall script would delete this package's files. Jobs are in each user's home folder and are not touched.
if [ -f /opt/sitr/uninstall.sh ]; then
  rm -rf /opt/sitr
  if [ "$(readlink /usr/local/bin/sitr)" = /opt/sitr/bin/sitr ]; then rm -f /usr/local/bin/sitr; fi
fi
PREINST
chmod 755 "$root/DEBIAN/preinst"

dpkg-deb --build --root-owner-group -Zxz "$root" "$out" >&2
echo "$out"
