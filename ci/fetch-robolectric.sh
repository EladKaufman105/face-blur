#!/usr/bin/env bash
# Puts the Android jar the JVM unit tests run on (Robolectric's android-all-instrumented, SDK 34) into the local Maven
# repository, where Robolectric looks before it downloads. Robolectric tries once, so a busy Maven Central (HTTP 429) failed
# hundreds of tests; this retries, and has mirrors. Change VERSION with the robolectric version in app/build.gradle.kts (its
# DefaultSdkProvider names it) or with the tests' `sdk`: with another version the tests still run, on Robolectric's own download.
set -uo pipefail
VERSION=14-robolectric-10818077-i7
SHA512=7cdc0b1306e7865f1acd25a363073149654caee5b8e278c5ae37ff4724185724eff39f0b0111800b521e640bb28698d9d2e655134a801569a0f07470e7b5f455
P=org/robolectric/android-all-instrumented/$VERSION
F=android-all-instrumented-$VERSION.jar
DIR=${M2_REPO:-$HOME/.m2/repository}/$P

good() { echo "$SHA512  $1" | sha512sum -c --status 2>/dev/null; }
# In CI: the jar is there, so the workflow can keep it.
have() { [ -z "${GITHUB_OUTPUT:-}" ] || echo "have=true" >> "$GITHUB_OUTPUT"; exit 0; }

[ -f "$DIR/$F" ] && { good "$DIR/$F" && have; rm -f "$DIR/$F"; }
mkdir -p "$DIR"
tmp=$(mktemp "$DIR/.fetch.XXXXXX"); trap 'rm -f "$tmp"' EXIT
for round in 1 2 3; do
  for base in https://repo1.maven.org/maven2 https://maven-central.storage-download.googleapis.com/maven2 https://repo.maven.apache.org/maven2; do
    if curl -fsSL --connect-timeout 20 --max-time 300 -o "$tmp" "$base/$P/$F" && good "$tmp"; then
      chmod 644 "$tmp" && mv "$tmp" "$DIR/$F" && echo "fetch-robolectric: from $base" && have
    fi
    echo "fetch-robolectric: $base did not give the file (round $round)" >&2
  done
  [ "$round" = 3 ] || sleep $((round * 30))
done
echo "::warning::fetch-robolectric: no mirror gave $F; the unit tests try it themselves"
exit 0
