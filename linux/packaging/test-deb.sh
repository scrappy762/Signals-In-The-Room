#!/bin/bash
# Installs, updates and removes the Debian package. Changes the system it runs on, so use a throwaway one:
#   docker run --rm -v "$PWD/linux/build/package:/p:ro" -v "$PWD/linux/packaging:/t:ro" debian:12 /t/test-deb.sh /p
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive
dir=$1
deb=$(ls "$dir"/sitr_*.deb)
ok() { echo "ok: $1"; }
fail() { echo "FAILED: $1" >&2; exit 1; }

apt-get update -qq
# An older copy from install.sh, with a job saved.
cp -r "$dir"/SITR-Linux-*/sitr /opt/sitr
cp "$dir"/SITR-Linux-*/uninstall.sh /opt/sitr/
touch /opt/sitr/left-over
mkdir -p /usr/local/bin ~/.local/share/sitr/jobs/20260101-120000
ln -s /opt/sitr/bin/sitr /usr/local/bin/sitr
echo '{"id":"20260101-120000","title":"Kept job","createdAt":0}' > ~/.local/share/sitr/jobs/20260101-120000/job.json

apt-get install -y -qq "$deb" >/tmp/apt.log 2>&1 || { tail -40 /tmp/apt.log; fail "install"; }
ok "installs with everything it needs"
[ ! -e /opt/sitr/uninstall.sh ] && [ ! -e /opt/sitr/left-over ] && [ ! -L /usr/local/bin/sitr ] || fail "old copy was left behind"
ok "replaces a copy from install.sh"
for tool in iw ip pkexec python3 rtl_tcp hackrf_sweep hackrf_transfer arecord chromium; do
  PATH=$PATH:/usr/sbin command -v "$tool" >/dev/null || fail "$tool is missing"
done
ok "every tool is there"
[ "$(stat -c '%U %a' /opt/sitr/helper/sitr-radio)" = "root 755" ] || fail "the root helper is not safe"
[ -z "$(find /opt/sitr -perm /022 ! -type l)" ] || fail "files others can change"
python3 -I /opt/sitr/helper/sitr-radio --help >/dev/null || fail "helper does not start"
ok "the helper is owned by root and starts"
sitr --version || fail "does not start"

sitr --no-window >/tmp/sitr.log 2>&1 &
for _ in $(seq 50); do grep -q '^http' /tmp/sitr.log && break; sleep 0.2; done
url=$(grep '^http' /tmp/sitr.log)
ask() { python3 -I - "$url" "$1" "${2-}" <<'PY'
import sys, urllib.request
base, key = sys.argv[1].split("/#")
data = sys.argv[3].encode() if sys.argv[3] else None
print(urllib.request.urlopen(urllib.request.Request(base + "/api/" + sys.argv[2], data, {"X-Sitr-Key": key}), timeout=100).read().decode())
PY
}
ask jobs | grep -q "Kept job" || fail "the old job is gone"
ok "keeps jobs"
ask new '{"title":"Demo","demo":true}' >/dev/null
[ "$(ask report '{}')" = report.pdf ] || fail "no PDF was made"
ok "makes a PDF with Debian's Chromium"
ask quit '{}' >/dev/null
wait

apt-get install -y -qq --reinstall "$deb" >/dev/null 2>&1 || fail "reinstall"
ok "installs again over itself"
apt-get purge -y -qq sitr >/dev/null 2>&1 || fail "remove"
[ ! -e /opt/sitr ] && [ ! -e /usr/bin/sitr ] && [ ! -e /usr/share/polkit-1/actions/com.redonecollective.sitr.policy ] || fail "files left after removal"
[ -f ~/.local/share/sitr/jobs/20260101-120000/job.json ] || fail "removal deleted a job"
ok "removes cleanly and keeps jobs"
