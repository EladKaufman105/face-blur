#!/bin/sh
# The sound effects as AAC for the iOS app. The Android assets (app/src/main/assets/sfx) are Ogg Vorbis, which
# AVFoundation cannot decode, so this converts them exactly as web/scripts/copy-assets.mjs does for the web app
# (ffmpeg, AAC 96 kbps) into ios/ONIT/Resources/sfx. Rerun after the Android sounds change.
# Usage (repo root): sh ios/scripts/make_sfx_m4a.sh
set -e
src=app/src/main/assets/sfx
dst=ios/ONIT/Resources/sfx
mkdir -p "$dst"
for f in "$src"/*.ogg; do
  out="$dst/$(basename "$f" .ogg).m4a"
  ffmpeg -v error -y -i "$f" -c:a aac -b:a 96k -movflags +faststart "$out"
done
cp "$src/CREDITS.txt" "$dst/CREDITS.txt"
