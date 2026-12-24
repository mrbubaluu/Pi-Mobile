#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

for command in tailscale systemctl curl sha256sum; do
  command -v "$command" >/dev/null || { echo "Falta el comando requerido: $command" >&2; exit 1; }
done

# Compila y verifica antes de sustituir un enlace que aún sirva la release anterior.
scripts/build-apk.sh
ip="$(tailscale ip -4)"
ip="${ip%%$'\n'*}"
if [[ ! "$ip" =~ ^100\.(6[4-9]|[7-9][0-9]|1[01][0-9]|12[0-7])\. ]]; then
  echo 'Tailscale no tiene una IPv4 válida disponible; no se publicó la APK.' >&2
  exit 1
fi

# Libera la unidad temporal anterior para poder reutilizar su nombre.
systemctl --user stop pi-mobile-download.service >/dev/null 2>&1 || true
scripts/share-apk.sh
url="http://$ip:8788/Pi-Mobile.apk"

# Comprueba el servicio nuevo antes de informar que la APK está disponible.
for attempt in {1..10}; do
  if curl --fail --silent --head --max-time 3 "$url" >/dev/null; then
    echo "APK disponible: $url"
    printf 'SHA-256: '
    sha256sum out/Pi-Mobile.apk | awk '{print $1}'
    exit 0
  fi
  sleep 1
done

echo 'El servicio de descarga se inició, pero no respondió a la comprobación HTTP.' >&2
exit 1
