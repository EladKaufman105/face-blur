#!/usr/bin/env bash
# Test 3 of docs/specs/long-video.md: one sound whole and chunked through the real chunk loop and real Whisper, on a desktop.
# Needs: kotlinc, a JDK, a host build of the JNI library (libfaceblur_whisper.so: whisper_jni.cpp + whisper.cpp, with a jni.h stub)
# on LIBDIR, a ggml model, and a 16 kHz mono 16-bit wav.
# Usage: scripts/long-video/whisper-compare.sh <model.bin> <clip.wav> <lang> <chunkSec> [threads]
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"; src="$here/../../app/src/main/java/com/elad/faceblur"
out="$(mktemp -d)"
K="$(dirname "$(readlink -f "$(command -v "${KOTLINC:-kotlinc}")")")/.."
"${KOTLINC:-kotlinc}" -nowarn -cp "$K/lib/kotlinx-coroutines-core-jvm.jar" -d "$out" "$src"/subs/{PcmFile,ChunkPlan,WordMerge,ChunkRunner,WhisperWords,WhisperNative,DtwSpan}.kt "$src/gen/BleepConst.kt" "$here/WhisperCompare.kt" 2>&1 | grep -v '^warning' || true
java -Djava.library.path="${LIBDIR:?set LIBDIR to the folder of libfaceblur_whisper.so}" -cp "$out:$K/lib/kotlin-stdlib.jar:$K/lib/kotlinx-coroutines-core-jvm.jar" com.elad.faceblur.subs.WhisperCompareKt "$@"
rm -rf "$out"
