#!/usr/bin/env bash
# Fetches sherpa-onnx's Android library (Apache-2.0) at a pinned release into app/libs, checked by SHA-256. The
# "static-link-onnxruntime" build: one native library with ONNX Runtime (MIT) inside, the only one in the app.
set -euo pipefail
VERSION=1.13.8
SHA256=b22c3fc1b6a45666d28892bb2f7694beeb77a8362d7ebd77c1a5431ec9435471
DIR="$(cd "$(dirname "$0")/.." && pwd)/app/libs"
FILE="$DIR/sherpa-onnx.aar"

check() { [ -f "$1" ] && echo "$SHA256  $1" | sha256sum -c --status; }
check "$FILE" && exit 0
mkdir -p "$DIR"
curl -sSfL --retry 4 --retry-all-errors --max-time 600 -o "$FILE.part" \
  "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$VERSION/sherpa-onnx-static-link-onnxruntime-$VERSION.aar"
check "$FILE.part" || { echo "fetch-sherpa-onnx: SHA-256 doesn't match" >&2; rm -f "$FILE.part"; exit 1; }
mv "$FILE.part" "$FILE"
