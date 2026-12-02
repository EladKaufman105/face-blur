#!/usr/bin/env bash
# Runs the flat-memory harness (docs/specs/long-video.md, test 2) on the JVM with a 64 MB heap.
# Needs kotlinc (KOTLINC, default: kotlinc on the PATH) and a JDK. Usage: scripts/long-video/flat-memory.sh [hours]
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"; root="$here/../.."
src="$root/app/src/main/java/com/elad/faceblur/subs"
out="$(mktemp -d)"
"${KOTLINC:-kotlinc}" -nowarn -d "$out" "$src/PcmFile.kt" "$src/../audio/Loudness.kt" "$src/../audio/BleepLevel.kt" "$src/../gen/BleepConst.kt" "$src/../edit/SilenceFinder.kt" "$here/FlatMemory.kt" 2>&1 | grep -v '^warning' || true
stdlib="$(dirname "$(readlink -f "$(command -v "${KOTLINC:-kotlinc}")")")/../lib/kotlin-stdlib.jar"
java -Xmx64m -cp "$out:$stdlib" com.elad.faceblur.subs.FlatMemoryKt "${1:-3}"
rm -rf "$out"
