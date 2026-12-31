#!/usr/bin/env bash
# Tests ci/check-aab.sh's refusals, with fake java (bundletool), jarsigner, keytool and readelf.
set -euo pipefail

CI="$(cd "$(dirname "$0")" && pwd)"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
FAILS=0

COMMITTED=$(sed -n 's/^CERT_SHA256=\([0-9a-f]\{64\}\)$/\1/p' "$CI/verify-rc.sh")
# keytool's form: upper case, with colons.
colons() { printf '%s' "$1" | tr 'a-f' 'A-F' | sed 's/../&:/g; s/:$//'; }

mkdir -p "$TMP/bin"
cat > "$TMP/bin/java" <<'SH'
#!/usr/bin/env bash
case "$4" in
  manifest)
    perms=""
    for p in ${F_PERMS:-ACCESS_NETWORK_STATE FOREGROUND_SERVICE FOREGROUND_SERVICE_DATA_SYNC FOREGROUND_SERVICE_MEDIA_PROCESSING INTERNET POST_NOTIFICATIONS WAKE_LOCK}; do
      perms+="<uses-permission android:name=\"android.permission.$p\"/>"
    done
    cat <<XML
<manifest xmlns:android="http://schemas.android.com/apk/res/android" android:versionCode="${F_CODE:-201}" android:versionName="${F_NAME:-1.0.0}" package="${F_PKG:-com.eladkaufman.onit}">
  <uses-sdk android:minSdkVersion="29" android:targetSdkVersion="${F_TARGET:-36}"/>
  $perms
  <uses-permission android:name="${F_PKG:-com.eladkaufman.onit}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"/>
  <application android:extractNativeLibs="${F_EXTRACT:-true}" android:debuggable="${F_DEBUG:-false}" android:testOnly="${F_TESTONLY:-false}"><provider android:authorities="${F_AUTH:-com.eladkaufman.onit.androidx-startup}"/></application>
</manifest>
XML
    ;;
  config) echo "{\"optimizations\":{\"splitsConfig\":{\"splitDimension\":[{\"value\":\"ABI\"},{\"value\":\"LANGUAGE\",\"negate\":${F_NOLANG:-true}}]}}}" ;;
esac
SH
cat > "$TMP/bin/jarsigner" <<'SH'
#!/usr/bin/env bash
echo "${F_VERIFY:-jar verified.}"
SH
cat > "$TMP/bin/keytool" <<'SH'
#!/usr/bin/env bash
printf 'Signer #1:\n\t SHA1: 00:11\n\t SHA256: %s\n' "$F_CERT"
[ -z "${F_CERT2:-}" ] || printf 'Signer #2:\n\t SHA256: %s\n' "$F_CERT2"
SH
cat > "$TMP/bin/readelf" <<'SH'
#!/usr/bin/env bash
echo "  LOAD           0x000000 0x0000000000000000 0x0000000000000000 0x000100 0x000100 R E ${F_ALIGN:-0x4000}"
SH
chmod +x "$TMP"/bin/*

# bundle <name> <abi>...: a zip with a dex file, a manifest and one library per ABI.
bundle() {
  local name=$1 abi
  shift
  mkdir -p "$TMP/$name/base/lib" "$TMP/$name/base/dex" "$TMP/$name/base/manifest"
  echo "${DEX:-Lcom/eladkaufman/onit;}" > "$TMP/$name/base/dex/classes.dex"
  echo manifest > "$TMP/$name/base/manifest/AndroidManifest.xml"
  for abi in "$@"; do mkdir -p "$TMP/$name/base/lib/$abi"; echo x > "$TMP/$name/base/lib/$abi/liba.so"; done
  (cd "$TMP/$name" && python3 -I -m zipfile -c "$TMP/$name.aab" base)
}
bundle ok arm64-v8a
bundle two arm64-v8a x86_64
DEX="Lcom/google/android/datatransport/runtime/TransportRuntime;" bundle telemetry arm64-v8a

# expect <what> <0|1> <text in the output> [VAR=value ...]
expect() {
  local what=$1 want=$2 text=$3 got=0 out
  shift 3
  out=$(env PATH="$TMP/bin:$PATH" BUNDLETOOL=fake.jar F_CERT="$(colons "$(printf 'ab%.0s' {1..32})")" "$@" \
    bash "$CI/check-aab.sh" "${AAB:-$TMP/ok.aab}" "${WANT_NAME:-1.0.0}" "${WANT_CODE:-201}" 2>&1) || got=1
  if [ "$got" = "$want" ] && grep -qF -- "$text" <<< "$out"; then echo "ok   $what"
  else echo "FAIL $what: exit $got, wanted $want with \"$text\""; printf '%s\n' "$out" | tail -n 8; FAILS=$((FAILS + 1)); fi
}

expect "a good bundle" 0 "passed"
AAB="$TMP/telemetry.aab" expect "Google's telemetry" 1 "com.google.android.datatransport"
expect "the GitHub app id" 1 "package com.elad.faceblur" F_PKG=com.elad.faceblur
expect "an authority of the GitHub app" 1 "would clash" F_AUTH=com.elad.faceblur.androidx-startup
expect "another versionName" 1 "versionName 1.0.1" F_NAME=1.0.1
expect "another versionCode" 1 "versionCode 211" F_CODE=211
expect "an old targetSdk" 1 "targetSdk 35" F_TARGET=35
expect "debuggable" 1 "debuggable" F_DEBUG=true
expect "testOnly" 1 "testOnly" F_TESTONLY=true
expect "libraries not unpacked" 1 "extractNativeLibs" F_EXTRACT=false
expect "a new permission" 1 "permissions differ" F_PERMS="ACCESS_NETWORK_STATE FOREGROUND_SERVICE FOREGROUND_SERVICE_DATA_SYNC FOREGROUND_SERVICE_MEDIA_PROCESSING INTERNET POST_NOTIFICATIONS WAKE_LOCK CAMERA"
expect "a missing permission" 1 "permissions differ" F_PERMS="INTERNET"
expect "language splits" 1 "splits by language" F_NOLANG=false
WANT_NAME=1.0.0-beta.1 WANT_CODE=200 expect "a beta's code" 0 "passed" F_NAME=1.0.0-beta.1 F_CODE=200
WANT_NAME=1.0.0-beta.1 WANT_CODE=201 expect "a release's code on a beta" 1 "must end in 0" F_NAME=1.0.0-beta.1
WANT_CODE=200 expect "a beta's code on a release" 1 "must end in 1" F_CODE=200
AAB="$TMP/two.aab" expect "a second ABI" 1 "arm64-v8a only"
expect "4 KB alignment" 1 "not 16 KB" F_ALIGN=0x1000
expect "64 KB alignment" 0 "passed" F_ALIGN=0x10000
expect "unsigned" 1 "isn't signed" F_VERIFY="jar is unsigned."
expect "unsigned entries" 1 "unsigned entries" F_VERIFY="jar verified. This jar contains unsigned entries"
expect "the repository's key" 1 "public key in the repository" F_CERT="$(colons "$COMMITTED")"
expect "two signers" 1 "one signer" F_CERT2="$(colons "$COMMITTED")"

[ "$FAILS" = 0 ] || { echo "$FAILS test(s) failed"; exit 1; }
echo "all check-aab tests passed"
