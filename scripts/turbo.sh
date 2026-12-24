#!/usr/bin/env bash
# Whisper large-v3-turbo, MIT. CTranslate2 export by Mobius Labs.
set -euo pipefail
umask 077
dir="$HOME/.config/pi-mobile/turbo"
mkdir -p "$dir"
cd "$dir"
repo="https://huggingface.co/mobiuslabsgmbh/faster-whisper-large-v3-turbo/resolve/0a363e9161cbc7ed1431c9597a8ceaf0c4f78fcf"
while read -r hash file; do
  if ! echo "$hash  $file"|sha256sum -c --status; then
    curl -fsSL --retry 3 "$repo/$file" -o "$file.part"
    echo "$hash  $file.part" | sha256sum -c
    mv "$file.part" "$file"
  fi
done <<'FILES'
b0253ea6c0d3bea6b1e19e91a02acfd3b53f4467362efcb5a3e6b16c9b3a9b7e  config.json
e76620f83d5f5b69efd3d87e3dc180c1bd21df9fbebacfd4335e5e1efcc018da  model.bin
7ccc62c6f2765af1f3b46c00c9b5894426835a05021c8b9c01eecb6dfb542711  preprocessor_config.json
297b13372ac43916285644fb9687add3cc62ee2a1adb60da3dc25cc94c1871fd  tokenizer.json
c69260f2ab26d659b7c398f9a2b2b48ed0df16c3b47d7326782fd9cba71690c1  vocabulary.json
FILES
