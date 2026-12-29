#!/usr/bin/env bash
# Checks that an arm64 APK holds ggml's CPU libraries (the kernels the app picks from at run time, app/src/main/cpp/CMakeLists.txt)
# and that every native library in it is aligned for 16 KB pages:   ci/check-native-libs.sh <apk>...
# Prints the size of each ggml / whisper library and of the APK.
set -euo pipefail
[ $# -ge 1 ] || { echo "usage: check-native-libs.sh <apk>..." >&2; exit 1; }
if [ $# -gt 1 ]; then rc=0; for a in "$@"; do echo "$a"; bash "$0" "$a" || rc=1; done; exit $rc; fi
APK=$1
[ -f "$APK" ] || { echo "check-native-libs: no file $APK" >&2; exit 1; }
LIBS=$(unzip -Z1 "$APK" 'lib/arm64-v8a/*.so')
bad=0
for want in libonit_translate.so libfaceblur_whisper.so libwhisper.so libggml.so libggml-base.so \
    libggml-cpu-android_armv8.0_1.so libggml-cpu-android_armv8.2_2.so libggml-cpu-android_armv8.6_1.so libggml-cpu-android_armv9.0_1.so; do
  if ! grep -qx "lib/arm64-v8a/$want" <<<"$LIBS"; then echo "check-native-libs: $want is not in the APK" >&2; bad=1; fi
done
if grep -q -e 'armv9.2' -e 'armv8.2_1' -e 'libparakeet' <<<"$LIBS"; then echo "check-native-libs: a CPU library that should be left out is in the APK" >&2; bad=1; fi
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
while IFS= read -r f; do
  unzip -q -o -j "$APK" "$f" -d "$tmp"
  b=$(basename "$f")
  # Every LOAD segment's alignment must be a multiple of 0x4000.
  al=$(readelf -lW "$tmp/$b" | awk '$1=="LOAD" {print $NF}' | sort -u)
  for a in $al; do
    if [ $((a % 16384)) -ne 0 ]; then echo "check-native-libs: $b is aligned to $a, not 16 KB" >&2; bad=1; fi
  done
  # The whisper / ggml libraries: every library one needs must be in the APK or a system one.
  case "$b" in *ggml*|*whisper*) ;; *) continue ;; esac
  for need in $(readelf -dW "$tmp/$b" | sed -n 's/.*(NEEDED).*\[\(.*\)\]/\1/p'); do
    case "$need" in libc.so|libm.so|libdl.so|liblog.so|libandroid.so) ;; *)
      grep -qx "lib/arm64-v8a/$need" <<<"$LIBS" || { echo "check-native-libs: $b needs $need, which is not in the APK" >&2; bad=1; } ;;
    esac
  done
  case "$b" in *ggml*|*whisper*) echo "  $b: $(stat -c %s "$tmp/$b") bytes" ;; esac
done <<<"$LIBS"
echo "  APK: $(stat -c %s "$APK") bytes"
# What the libraries take in the APK (compressed) and the native libraries in all.
unzip -lv "$APK" 'lib/arm64-v8a/*.so' | awk '/\.so$/ {c+=$3; u+=$1; n++} END {printf "  %d native libraries: %d bytes in the APK (%d bytes unpacked)\n", n, c, u}'
unzip -lv "$APK" 'lib/arm64-v8a/*ggml*' 'lib/arm64-v8a/*whisper*' | awk '/\.so$/ {c+=$3; u+=$1} END {printf "  whisper + ggml libraries: %d bytes in the APK (%d bytes unpacked)\n", c, u}'
exit $bad
