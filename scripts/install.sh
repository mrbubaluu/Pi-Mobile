#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
umask 077
no_voice=0
with_call=0
no_call=0
while [[ $# -gt 0 ]]; do
  case "$1" in
    --server-only) export PI_SERVER_ONLY=1; shift ;;
    --no-voice) no_voice=1; shift ;;
    --with-call) with_call=1; shift ;;
    --no-call) no_call=1; shift ;;
    --help|-h)
      echo 'Uso: scripts/install.sh [--server-only] [--no-voice] [--with-call | --no-call] [carpetas...]'
      echo 'Sin opciones: dictado local, sin instalar el modelo de llamada. Se conserva la activación anterior.'
      echo '  --with-call  Instalar y activar Qwen y llama.cpp para llamadas (requiere voz).'
      echo '  --no-call    Desactivar la llamada sin borrar pesos ni cambiar el dictado.'
      echo '  --no-voice   Desactivar tanto dictado como llamada.'
      exit 0 ;;
    --*) echo "Opción desconocida $1" >&2; exit 1 ;;
    *) break ;;
  esac
done
if (( with_call && (no_voice || no_call) )); then
  echo '--with-call no se puede combinar con --no-voice ni --no-call' >&2
  exit 1
fi
required=(pi node npm openssl tailscale systemctl systemd-run git make g++ python3)
if [[ "$no_voice" == 0 ]]; then required+=(curl); fi
if [[ "${PI_SERVER_ONLY:-0}" != 1 ]]; then required+=(keytool); fi
for program in "${required[@]}"; do
  command -v "$program" >/dev/null || { echo "Falta $program en PATH. Consulta los requisitos del README." >&2; exit 1; }
done
node -e 'const [major,minor]=process.versions.node.split(".").map(Number);process.exit(major<22 || (major===22 && minor<19) ? 1 : 0)' ||
  { echo "Se necesita Node.js 22.19 o posterior." >&2; exit 1; }
root="$HOME/.local/share/pi-mobile"
mkdir -p "$root/server"
cp server/package*.json "$root/server/"
dir="$HOME/.config/pi-mobile"
scripts/configure.sh "$@"
if [[ "$(realpath "$(command -v node)")" == /usr/bin/node && -f /usr/include/node/node.h ]]; then
  export npm_config_nodedir=/usr
fi
npm ci --omit=dev --prefix "$root/server"
if [[ "$no_voice" == 0 ]]; then
  if [[ ! -e "$dir/voice/bin/python" ]]; then
    python3 -m venv "$dir/voice"
  fi
  "$dir/voice/bin/python" -c 'import sys; sys.exit(0 if sys.version_info >= (3,10) else "El dictado requiere Python 3.10 o posterior")'
  "$dir/voice/bin/pip" install 'faster-whisper==1.2.1' 'onnxruntime>=1.20,<2' 'numpy>=1.24,<3'
  scripts/nemotron.sh
  scripts/turbo.sh
fi
if (( with_call )); then
  scripts/call-agent.sh
elif (( no_call )); then
  scripts/call-agent.sh --disable
fi
# Publish the new worker protocol only after the recognizer is installed and verified.
cp server/{*.mjs,*.py} scripts/launcher.sh "$root/server/"
node_dir="$(dirname "$(command -v node)")"
pi_dir="$(dirname "$(command -v pi)")"
mkdir -p "$HOME/.config/systemd/user" "$HOME/.local/bin"
cat > "$HOME/.config/systemd/user/pi-mobile.service" <<EOF
[Unit]
Description=Pi Mobile personal bridge
After=network-online.target
StartLimitIntervalSec=0
[Service]
WorkingDirectory=$root/server
ExecStart=$(command -v node) main.mjs
Environment="PATH=$node_dir:$pi_dir:$HOME/.local/bin:/usr/local/bin:/usr/bin:/bin"
Environment="PI_MOBILE_NO_VOICE=$no_voice"
Environment="PI_MOBILE_USER_SHELL=1"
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
export PATH="$node_dir:$pi_dir:\$PATH"
exec bash ./launcher.sh "\$@"
EOF
chmod 700 "$HOME/.local/bin/pi-mobile"
systemctl --user daemon-reload
systemctl --user enable pi-mobile.service
systemctl --user restart pi-mobile.service
echo "Servicio instalado. Para importar este servidor en Android ejecuta ~/.local/bin/pi-mobile profile"
