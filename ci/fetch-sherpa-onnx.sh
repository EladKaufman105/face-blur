#!/usr/bin/env bash
# sherpa-onnx's Android library (Apache-2.0) into app/libs/sherpa-onnx.aar, for ABIS (default "arm64-v8a x86_64": the phone and
# the emulator). The Kotlin classes are the pinned release's; its native library is not used: that one has text to speech built
# in, and with it espeak-ng (GPL-3.0). So the library is built here from the same version without text to speech and speaker
# diarization, with ONNX Runtime (MIT) inside. Minutes per ABI; the workflows cache app/libs by this file's hash.
# Its work folder (a few GB) is left in the temporary folder.
set -euo pipefail
VERSION=1.13.8
COMMIT=11afbd009a7f8c08f4bcf2fc1b265d0df4670fbf
AAR_SHA256=b22c3fc1b6a45666d28892bb2f7694beeb77a8362d7ebd77c1a5431ec9435471
ORT=1.28.2
NDK=27.3.13750724
declare -A ORT_SHA256=(
  [arm64-v8a]=bc68410f35f13df82c260830bf476ee5565f5efd0ec7622297829a929613c6c0
  [x86_64]=f49dbf456ffe71dd417afb2123ef15202f8f57a4b2a05f12af1cf71f55448137
)
declare -A BUILD=([arm64-v8a]=build-android-arm64-v8a [x86_64]=build-android-x86-64)
ABIS=${ABIS:-arm64-v8a x86_64}
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DIR="$ROOT/app/libs"
FILE="$DIR/sherpa-onnx.aar"
STAMP="$(sha256sum "$ROOT/ci/fetch-sherpa-onnx.sh" | cut -d' ' -f1)"

have=1
[ -f "$FILE" ] && [ "$(head -n 1 "$DIR/.sherpa-onnx" 2>/dev/null)" = "$STAMP" ] || have=0
for abi in $ABIS; do grep -qx "$abi" "$DIR/.sherpa-onnx" 2>/dev/null || have=0; done
[ "$have" = 1 ] && exit 0

get() { # url file sha256
  curl -sSfL --retry 4 --retry-all-errors --max-time 900 -o "$2" "$1"
  echo "$3  $2" | sha256sum -c --status || { echo "fetch-sherpa-onnx: $1: SHA-256 doesn't match" >&2; exit 1; }
}

work=$(mktemp -d)
get "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$VERSION/sherpa-onnx-static-link-onnxruntime-$VERSION.aar" "$work/up.aar" "$AAR_SHA256"
unzip -q "$work/up.aar" -d "$work/aar" -x 'jni/*'
# The marks of espeak-ng, tried on the release's own library, which has it.
GPL='espeak-ng|phontab|mbrola|ESPEAK_DATA_PATH|/tmp/espeak'
unzip -p "$work/up.aar" jni/arm64-v8a/libsherpa-onnx-jni.so > "$work/up.so"
grep -qaE "$GPL" "$work/up.so" || { echo "fetch-sherpa-onnx: the check for espeak-ng finds nothing where it should" >&2; exit 1; }
git -C "$work" init -q src
git -C "$work/src" fetch -q --depth 1 https://github.com/k2-fsa/sherpa-onnx "$COMMIT"
git -C "$work/src" checkout -q FETCH_HEAD
[ "$(git -C "$work/src" rev-parse HEAD)" = "$COMMIT" ]

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
export ANDROID_NDK="$SDK/ndk/$NDK"
[ -d "$ANDROID_NDK" ] || { echo "fetch-sherpa-onnx: no NDK $NDK in $SDK/ndk" >&2; exit 1; }
export BUILD_SHARED_LIBS=OFF SHERPA_ONNX_ENABLE_TTS=OFF SHERPA_ONNX_ENABLE_SPEAKER_DIARIZATION=OFF
# 16 KB pages, as the app's other libraries.
export LDFLAGS="-Wl,-z,max-page-size=16384"
for abi in $ABIS; do
  name="onnxruntime-android-$abi-static_lib-$ORT"
  get "https://github.com/csukuangfj/onnxruntime-libs/releases/download/v$ORT/$name.zip" "$work/$abi.zip" "${ORT_SHA256[$abi]}"
  unzip -q "$work/$abi.zip" -d "$work"
  log="$work/$abi.log"
  (cd "$work/src" && SHERPA_ONNXRUNTIME_LIB_DIR="$work/$name/lib" SHERPA_ONNXRUNTIME_INCLUDE_DIR="$work/$name/include" bash "./${BUILD[$abi]}.sh") > "$log" 2>&1 ||
    { tail -n 60 "$log" >&2; exit 1; }
  so="$work/src/${BUILD[$abi]}-static/install/lib/libsherpa-onnx-jni.so"
  [ -f "$so" ]
  # None of the GPL library may be in it ("espeak" alone is also in "OfflineSpeaker...").
  if grep -qaE "$GPL" "$so"; then echo "fetch-sherpa-onnx: espeak-ng is in the $abi library" >&2; exit 1; fi
  mkdir -p "$work/aar/jni/$abi"
  cp "$so" "$work/aar/jni/$abi/"
  echo "sherpa-onnx $VERSION $abi: $(stat -c %s "$so") bytes, no text to speech"
done
mkdir -p "$DIR"
(cd "$work/aar" && zip -qr "$work/new.aar" .)
cp "$work/new.aar" "$FILE"
{ echo "$STAMP"; tr ' ' '\n' <<< "$ABIS"; } > "$DIR/.sherpa-onnx"
