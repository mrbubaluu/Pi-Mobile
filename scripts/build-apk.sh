#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ -f .build/env ]]; then source .build/env; fi
dir="${PI_MOBILE_HOME:-$HOME/.config/pi-mobile}"
test -s "$dir/client.properties" && test -s "$dir/signing.p12" || {
  echo 'Primero ejecuta scripts/configure.sh en el servidor.' >&2
  exit 1
}
if [[ -x .build/gradle-8.13/bin/gradle ]]; then
  .build/gradle-8.13/bin/gradle assembleRelease
else
  ./gradlew assembleRelease
fi
mkdir -p out
cp app/build/outputs/apk/release/app-release.apk out/Pi-Mobile.apk
"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --verbose out/Pi-Mobile.apk
(cd out && sha256sum Pi-Mobile.apk >SHA256SUMS)

