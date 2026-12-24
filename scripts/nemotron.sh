#!/usr/bin/env bash
# Download and verify weights only. With extra arguments, run an isolated benchmark.
set -euo pipefail
umask 077
dir=${1:-${PI_MOBILE_HOME:-$HOME/.config/pi-mobile}/nemotron}
mkdir -p -- "$dir"
dir=$(realpath -- "$dir")
if (( $# )); then shift; fi
python=${PI_MOBILE_HOME:-$HOME/.config/pi-mobile}/voice/bin/python
[[ -x $python ]] || { echo 'Falta el entorno Python del dictado' >&2; exit 1; }
repo='https://huggingface.co/soniqo/Nemotron-3.5-ASR-Streaming-Multilingual-0.6B-ONNX-INT8/resolve/1ce4daedd303e01d4e603634a72c28562f1a6855'
(
  cd "$dir"
  tmp=$(mktemp .download.XXXXXXXX)
  trap 'rm -f -- "$tmp"' EXIT
  while read -r sha name; do
    if [[ ! -e $name ]]; then
      curl --fail --silent --show-error --location --proto '=https' --retry 2 --limit-rate 12M "$repo/$name" -o "$tmp"
      echo "$sha  $tmp" | sha256sum --check --status
      mv -- "$tmp" "$name"
    fi
    echo "$sha  $name" | sha256sum --check
  done <<'FILES'
faba6d952270255f1f9c4c22a44fbc60439638d808cb9feee51bba6a8daf0f87 encoder.onnx
68e7c40e673e94b364476303d687478ed7726bfb984e3496d0234d8e368b0894 decoder.onnx
4f2ced2289e1a62f7576ae9b42a97b972bdbc001eca8b41c4cc4c2421c0982eb decoder.onnx.data
c2839f49ac23e353c60b82ad325afcabee38e5ee6f8238fe575799908f877fc4 joint.onnx
5e96c9d54ee68a924f58fd734cd64ddf6fa0dd0f81c981ceb1a5bac5e860d74c joint.onnx.data
0592a224f30670e00f5e0f1f106f0171428b0abde0fd4cbc64237b02c2241502 config.json
a1efe863e1057d4658bce8175c978020ac35a63a3c9a65ae899f324a32c8e4f6 languages.json
fd726dc25cc0c0b46403675127e831bab56ca56b8c7ae3ee7781f5c6d7692f4f vocab.json
FILES
)
if (( ! $# )); then exit 0; fi
# Do not fall back to an uncapped run if user cgroups are unavailable.
exec systemd-run --user --pipe --wait --collect --working-directory="$PWD" \
  -p MemoryMax=1350M -p MemorySwapMax=0 -p CPUQuota=180% -p Nice=10 \
  -p NoNewPrivileges=yes -p RestrictAddressFamilies=AF_UNIX \
  bash -ec '
    cg=/sys/fs/cgroup$(awk -F: "\$1 == 0 {print \$3}" /proc/self/cgroup)
    [[ $(<"$cg/memory.max") == 1415577600 && $(<"$cg/memory.swap.max") == 0 ]] || {
      echo "No se han aplicado los límites de memoria. Prueba cancelada." >&2
      exit 1
    }
    exec "$@"
  ' bash "$python" -B -u "$(dirname "$0")/benchmark-stream.py" nemotron "$dir" --realtime "$@"
