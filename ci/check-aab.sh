#!/usr/bin/env bash
# Checks the Google Play bundle (.aab) that .github/workflows/play.yml builds. Run from the
# repository root:   ci/check-aab.sh <aab> <versionName> <versionCode>
# versionCode ends in 0 for a beta's versionName and in 1 for a release's (ci/play-version.sh).
# The app id is com.eladkaufman.onit, and so is the prefix of every content provider's authority and
# declared permission (else it couldn't be installed beside the GitHub app), targetSdk is 36 or newer, the native code
# is arm64-v8a only with every library aligned for 16 KB pages, it isn't debuggable or test-only,
# every language stays in every install, the permissions are exactly the list below, and it is
# signed by one certificate that is not the public one in the repository (ci/verify-rc.sh), and no
# Google telemetry library is in it (ci/check-telemetry.py).
# Needs $BUNDLETOOL (the bundletool jar), java, keytool, jarsigner, readelf, unzip, python3.
set -euo pipefail

AAB=${1:?aab}
WANT_NAME=${2:?versionName}
WANT_CODE=${3:?versionCode}

CI="$(cd "$(dirname "$0")" && pwd)"
bad() { echo "::error::check-aab: $*" >&2; exit 1; }

[ -f "$AAB" ] || bad "no file $AAB"
: "${BUNDLETOOL:?set BUNDLETOOL to the bundletool jar}"
# The id on Google Play: permanent. app/build.gradle.kts (playApplicationId) must build this one.
PACKAGE=com.eladkaufman.onit
COMMITTED=$(sed -n 's/^CERT_SHA256=\([0-9a-f]\{64\}\)$/\1/p' "$CI/verify-rc.sh")
[ -n "$COMMITTED" ] || bad "no CERT_SHA256 in ci/verify-rc.sh"

# Every permission the bundle may ask for. A new one (from our manifest or a library's) stops the
# build: add it here only after deciding Play can be told why (docs/google-play.md).
EXPECTED_PERMISSIONS="android.permission.ACCESS_NETWORK_STATE
android.permission.FOREGROUND_SERVICE
android.permission.FOREGROUND_SERVICE_DATA_SYNC
android.permission.FOREGROUND_SERVICE_MEDIA_PROCESSING
android.permission.INTERNET
android.permission.POST_NOTIFICATIONS
android.permission.WAKE_LOCK
$PACKAGE.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"

tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
bundletool() { java -jar "$BUNDLETOOL" "$@"; }

# The manifest, as bundletool prints it: "key value" lines.
bundletool dump manifest --bundle="$AAB" > "$tmp/manifest.xml" || bad "bundletool can't read $AAB"
python3 -I - "$tmp/manifest.xml" > "$tmp/fields" <<'PY' || bad "the manifest can't be parsed"
import sys, xml.etree.ElementTree as ET
A = '{http://schemas.android.com/apk/res/android}'
root = ET.parse(sys.argv[1]).getroot()
app = root.find('application')
sdk = root.find('uses-sdk')
print('package', root.get('package', ''))
print('versionName', root.get(A + 'versionName', ''))
print('versionCode', root.get(A + 'versionCode', ''))
print('targetSdk', '' if sdk is None else sdk.get(A + 'targetSdkVersion', ''))
for name in ('debuggable', 'testOnly', 'extractNativeLibs'):
    print(name, '' if app is None else app.get(A + name, ''))
for e in root.iter('provider'):
    for authority in e.get(A + 'authorities', '').split(';'):
        print('authority', authority)
for e in root.findall('permission'):
    print('declared', e.get(A + 'name', ''))
for e in root:
    if e.tag.startswith('uses-permission'):
        print('permission', e.get(A + 'name', ''))
PY
field() { sed -n "s/^$1 //p" "$tmp/fields"; }

[ "$(field package)" = "$PACKAGE" ] || bad "package $(field package), wanted $PACKAGE"
[ "$(field versionName)" = "$WANT_NAME" ] || bad "versionName $(field versionName), wanted $WANT_NAME"
[ "$(field versionCode)" = "$WANT_CODE" ] || bad "versionCode $(field versionCode), wanted $WANT_CODE"
TARGET=$(field targetSdk)
[[ "$TARGET" =~ ^[0-9]+$ ]] && [ "$TARGET" -ge 36 ] || bad "targetSdk ${TARGET:-missing}, Play wants 36 or newer"
[ "$(field debuggable)" != true ] || bad "the app is debuggable"
[ "$(field testOnly)" != true ] || bad "the app is android:testOnly"
# whisper_jni.cpp loads its CPU libraries from the folder they are installed to.
[ "$(field extractNativeLibs)" = true ] || bad "extractNativeLibs isn't true: the native libraries would not be unpacked"
# build*10 for a beta, build*10+1 for a release (ci/play-version.sh).
case "$WANT_NAME" in *-beta.*) LAST=0 ;; *) LAST=1 ;; esac
[[ "$WANT_CODE" =~ ^[1-9][0-9]+$ ]] && [ $((WANT_CODE % 10)) -eq "$LAST" ] ||
  bad "versionCode $WANT_CODE doesn't fit $WANT_NAME: it must end in $LAST (ci/play-version.sh)"
echo "check-aab: $PACKAGE $WANT_NAME ($WANT_CODE), targetSdk $TARGET, not debuggable, not testOnly"
# Two installed apps can't share a provider authority or declare the same permission.
OWNED=$( { field authority; field declared; } )
for name in $OWNED; do
  [[ "$name" == "$PACKAGE".* ]] || bad "the provider authority or permission $name doesn't start with $PACKAGE: it would clash with another install"
done
echo "check-aab: provider authorities and declared permissions are the app's own:"
printf '  %s\n' $OWNED

GOT=$(field permission | LC_ALL=C sort -u)
WANT=$(printf '%s\n' "$EXPECTED_PERMISSIONS" | LC_ALL=C sort -u)
if [ "$GOT" != "$WANT" ]; then
  diff <(echo "$WANT") <(echo "$GOT") >&2 || true
  bad "the permissions differ from the expected list (< expected, > in the bundle)"
fi
echo "check-aab: permissions as expected:"
printf '  %s\n' $GOT

bundletool dump config --bundle="$AAB" > "$tmp/config.json" || bad "bundletool can't read the bundle's configuration"
python3 -I - "$tmp/config.json" <<'PY' || bad "the bundle splits by language: Play would install only the phone's languages"
import json, sys
dims = json.load(open(sys.argv[1])).get('optimizations', {}).get('splitsConfig', {}).get('splitDimension', [])
sys.exit(0 if any(d.get('value') == 'LANGUAGE' and d.get('negate') is True for d in dims) else 1)
PY
echo "check-aab: no language splits"

python3 -I "$CI/check-telemetry.py" "$AAB" || bad "a Google telemetry library is in the bundle"

# Native libraries: <module>/lib/<abi>/*.so.
unzip -Z1 "$AAB" > "$tmp/entries" || bad "$AAB isn't a zip"
LIBS=$(grep -E '^[^/]+/lib/.+\.so$' "$tmp/entries" || true)
[ -n "$LIBS" ] || bad "no native libraries"
ABIS=$(awk -F/ '{print $3}' <<< "$LIBS" | sort -u | tr '\n' ' ')
[ "$ABIS" = "arm64-v8a " ] || bad "native code for $ABIS, wanted arm64-v8a only"
n=0
while IFS= read -r f; do
  unzip -p "$AAB" "$f" > "$tmp/lib.so"
  aligns=$(readelf -lW "$tmp/lib.so" | awk '$1=="LOAD" {print $NF}' | sort -u)
  [ -n "$aligns" ] || bad "$f: no LOAD segment"
  for a in $aligns; do
    [ $((a)) -ge 16384 ] && [ $((a % 16384)) -eq 0 ] || bad "$f is aligned to $a, not 16 KB"
  done
  echo "  ${f##*/}: LOAD alignment $(tr '\n' ' ' <<< "$aligns")"
  n=$((n + 1))
done <<< "$LIBS"
echo "check-aab: $n native libraries, arm64-v8a only, all aligned for 16 KB pages"

# The signature (a JAR signature, which apksigner doesn't read).
VERIFY=$(jarsigner -J-Duser.language=en -verify "$AAB" 2>&1) || bad "jarsigner: the signature doesn't verify: $VERIFY"
grep -q 'jar verified' <<< "$VERIFY" || bad "the bundle isn't signed"
! grep -qi 'unsigned entries' <<< "$VERIFY" || bad "the bundle has unsigned entries"
CERTS=$(keytool -J-Duser.language=en -printcert -jarfile "$AAB") || bad "keytool can't read the signer"
DIGESTS=$(sed -n 's/^[[:space:]]*SHA256: *//p' <<< "$CERTS" | tr -d ':\r' | tr 'A-F' 'a-f' | sort -u)
[[ "$DIGESTS" =~ ^[0-9a-f]{64}$ ]] || bad "wanted one signer certificate, got: ${DIGESTS:-none}"
[ "$DIGESTS" != "$COMMITTED" ] || bad "signed with the public key in the repository (app/faceblur.jks): never for Play"
echo "check-aab: signed by $DIGESTS (not the repository's key $COMMITTED)"

echo "check-aab: $AAB passed, $(stat -c %s "$AAB") bytes"
