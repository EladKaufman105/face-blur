#!/usr/bin/env bash
# Puts the Android jars the JVM unit tests run on (Robolectric's android-all-instrumented) into the local Maven repository, where
# Robolectric looks before it downloads: the tests' own SDK (34) and the newest one this Robolectric knows (35), which it
# reads for every test too. Robolectric tries once, so a busy Maven Central (HTTP 429) failed hundreds of tests; this retries,
# and has a mirror. Change the list with the robolectric version in app/build.gradle.kts (its DefaultSdkProvider names them) or with
# the tests' `sdk`: a jar that is missing here is still downloaded by Robolectric itself.
# In CI it writes have=true to the step's output when every jar is there, so the workflow can keep them.
set -uo pipefail
JARS="
14-robolectric-10818077-i7 7cdc0b1306e7865f1acd25a363073149654caee5b8e278c5ae37ff4724185724eff39f0b0111800b521e640bb28698d9d2e655134a801569a0f07470e7b5f455
15-robolectric-12650502-i7 87bdd0341838f5f630e1ff412ab29cb2f06e0f8cb7751f14679d11b4ee6084873001f8f6a8581ae6e139fa7c9a654b632412827430f984ebecc3c2588674f7e7
"
REPOS="https://repo1.maven.org/maven2 https://maven-central.storage-download.googleapis.com/maven2"
ROOT=${M2_REPO:-$HOME/.m2/repository}
tmp=
trap '[ -z "$tmp" ] || rm -f "$tmp"' EXIT

good() { echo "$2  $1" | sha512sum -c --status 2>/dev/null; }

fetch() { # version sha512
  local path="org/robolectric/android-all-instrumented/$1/android-all-instrumented-$1.jar" base round
  local file="$ROOT/$path"
  if [ -f "$file" ]; then good "$file" "$2" && return 0; rm -f "$file"; fi
  mkdir -p "$(dirname "$file")"
  tmp=$(mktemp "$(dirname "$file")/.fetch.XXXXXX")
  for round in 1 2 3; do
    for base in $REPOS; do
      if curl -fsSL --connect-timeout 20 --max-time 120 -o "$tmp" "$base/$path" && good "$tmp" "$2"; then
        chmod 644 "$tmp" && mv "$tmp" "$file" && echo "fetch-robolectric: $1 from $base" && return 0
      fi
      echo "fetch-robolectric: $1: $base did not give the file (round $round)" >&2
    done
    [ "$round" = 3 ] || sleep $((round * 30))
  done
  rm -f "$tmp"
  echo "::warning::fetch-robolectric: no mirror gave $1; the unit tests try it themselves"
  return 1
}

all=true
while read -r version sha; do
  [ -z "$version" ] || fetch "$version" "$sha" || all=false
done <<< "$JARS"
[ -z "${GITHUB_OUTPUT:-}" ] || echo "have=$all" >> "$GITHUB_OUTPUT"
exit 0
