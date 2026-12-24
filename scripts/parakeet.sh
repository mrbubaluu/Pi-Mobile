#!/usr/bin/env bash
# NVIDIA Parakeet TDT 0.6B v3, ONNX export by Ilya Stupakov, CC BY 4.0.
set -euo pipefail
umask 077
dir="$HOME/.config/pi-mobile/parakeet"
mkdir -p "$dir"
cd "$dir"
repo="https://huggingface.co/istupakov/parakeet-tdt-0.6b-v3-onnx/resolve/14bad591109f9512ad41f964d38c55b3c5d4a67e"
while read -r hash file; do
  if ! echo "$hash  $file"|sha256sum -c --status; then
    curl -fsSL --retry 3 "$repo/$file" -o "$file.part"
    echo "$hash  $file.part" | sha256sum -c
    mv "$file.part" "$file"
  fi
done <<'FILES'
eaab520009b972fb278a2ecdadb80661031aac7d14cda8b23b6a89eefe1ddd1c config.json
4a4a463225c6fb65618ce2d26b4a38e825a372a170b7dcbc1cd23a3e6d6dc5b0 decoder_joint-model.int8.onnx
9aae7296cc0207f48dab8f983a8a359ec21cf7bdc224d0e70af1a817681cc441 encoder-model.int8.onnx
52a876971ab68a567d3654ae5790234601146ca2808381204e00fdc5b99a3c07 nemo128.onnx
d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d vocab.txt
FILES
