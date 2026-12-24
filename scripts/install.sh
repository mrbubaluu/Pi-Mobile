#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
root="$HOME/.local/share/pi-mobile"
mkdir -p "$root/server"
cp server/{*.mjs,*.py,package*.json} "$root/server/"
dir="$HOME/.config/pi-mobile"
scripts/configure.sh "$@"
if [[ -f /usr/include/node/node.h ]]; then export npm_config_nodedir=/usr; fi
npm ci --omit=dev --prefix "$root/server"
if [[ ! -e "$dir/voice/bin/python" ]]; then
  python3 -m venv "$dir/voice"
fi
"$dir/voice/bin/pip" install 'faster-whisper==1.2.1' 'onnx-asr==0.13.0'
scripts/parakeet.sh
scripts/turbo.sh
"$dir/voice/bin/python" -c 'from faster_whisper import WhisperModel; WhisperModel("small",device="cpu",compute_type="int8")'
mkdir -p "$HOME/.config/systemd/user" "$HOME/.local/bin"
cat > "$HOME/.config/systemd/user/pi-mobile.service" <<EOF
[Unit]
Description=Pi Mobile personal bridge
After=network-online.target
StartLimitIntervalSec=0
[Service]
WorkingDirectory=$root/server
ExecStart=$(command -v node) main.mjs
Environment="PATH=$HOME/.local/bin:/usr/local/bin:/usr/bin:/bin"
Restart=on-failure
RestartSec=10
UMask=0077
NoNewPrivileges=true
[Install]
WantedBy=default.target
EOF
cat > "$HOME/.local/bin/pi-mobile" <<EOF
#!/bin/bash
set -eu
cd "$root/server"
case "\$1" in
  pair) exec "$(command -v node)" main.mjs pair ;;
  revoke) "$(command -v node)" main.mjs revoke; systemctl --user kill --kill-whom=main -s USR1 pi-mobile.service ;;
  *) echo 'pi-mobile pair | revoke' ;;
esac
EOF
chmod 700 "$HOME/.local/bin/pi-mobile"
systemctl --user daemon-reload
systemctl --user enable pi-mobile.service
systemctl --user restart pi-mobile.service
