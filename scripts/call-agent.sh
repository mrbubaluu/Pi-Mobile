#!/usr/bin/env bash
# Qwen3-1.7B (Apache-2.0), Unsloth Q4_K_M, llama.cpp CPU binaries (MIT).
set -euo pipefail
umask 077
dir="${PI_MOBILE_HOME:-$HOME/.config/pi-mobile}/call"
if [[ $# == 1 && $1 == --disable ]]; then
  rm -f "$dir/enabled"
  echo 'Llamada desactivada para el siguiente arranque. Se conservan los pesos.'
  exit 0
fi
if [[ $# != 0 ]]; then echo 'Uso: scripts/call-agent.sh [--disable]' >&2; exit 1; fi
if [[ $(uname -sm) != 'Linux x86_64' ]]; then
  echo 'El instalador de llamada requiere Linux x86_64. Se conserva el dictado.' >&2
  exit 0
fi
mkdir -p "$dir"
cd "$dir"
fetch() {
  local file=$1 hash=$2 url=$3
  if ! echo "$hash  $file" | sha256sum -c --status; then
    curl -fsSL --retry 3 "$url" -o "$file.part"
    echo "$hash  $file.part" | sha256sum -c
    mv "$file.part" "$file"
  fi
}
fetch llama-b13689.tar.gz f84fd92b0566fde76df8951272fa713927506731fb66cfcd00d5c975467a668f \
  https://github.com/ggml-org/llama.cpp/releases/download/b13689/llama-b13689-bin-ubuntu-x64.tar.gz
tar -xzf llama-b13689.tar.gz
./llama-b13689/llama-server --version
fetch Qwen3-1.7B-Q4_K_M.gguf b139949c5bd74937ad8ed8c8cf3d9ffb1e99c866c823204dc42c0d91fa181897 \
  https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/resolve/d7f544eead698dbd1f15126ef60b45a1e1933222/Qwen3-1.7B-Q4_K_M.gguf
touch enabled
echo 'Llamada activada para el siguiente arranque del puente.'
