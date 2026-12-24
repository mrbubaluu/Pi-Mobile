#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
test -s out/Pi-Mobile.apk
ip=$(tailscale ip -4 | head -1)
systemd-run --user --collect --unit=pi-mobile-download --property=RuntimeMaxSec=24h \
  "$(command -v node)" "$PWD/scripts/download.mjs" "$ip" "$PWD/out/Pi-Mobile.apk"
echo "http://$ip:8788/Pi-Mobile.apk"
