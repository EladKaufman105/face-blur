#!/usr/bin/env bash
# Tests ci/play-version.sh, with first lines as build.yml writes them.
set -euo pipefail

CI="$(cd "$(dirname "$0")" && pwd)"
FAILS=0

# expect <what> <tag> <body> <wanted "name code", or "error">
expect() {
  local what=$1 tag=$2 body=$3 want=$4 got
  if got=$(printf '%s\n' "$body" | bash "$CI/play-version.sh" "$tag" 2> /dev/null); then
    got=$(sed 's/^[a-z]*=//' <<< "$got" | tr '\n' ' ' | sed 's/ $//')
  else got=error; fi
  if [ "$got" = "$want" ]; then echo "ok   $what: $tag -> $got"
  else echo "FAIL $what: $tag -> $got, wanted $want"; FAILS=$((FAILS + 1)); fi
}

beta() { echo "Beta $1 from develop (installs beside ONIT as \"ONIT Beta\"), build $2. Commit abc"; }
release() { echo "ONIT $1, build $2 (the Android versionCode). APK for arm64 (vivo X300 Pro). Commit abc"; }

expect "a beta" v1.4.0-beta.2 "$(beta 1.4.0-beta.2 400)" "1.4.0-beta.2 4000"
expect "the release promoted from it" v1.4.0 "$(release 1.4.0 400). The release candidate of beta v1.4.0-beta.2" "1.4.0 4001"
expect "the next beta" v1.5.0-beta.1 "$(beta 1.5.0-beta.1 401)" "1.5.0-beta.1 4010"
expect "more lines, CRLF" v1.3.0 "$(release 1.3.0 395)"$'\r\n\r\nbuild 999' "1.3.0 3951"
expect "a beta of the new numbering" v0.9.0-beta.1 "$(beta 0.9.0-beta.1 435)" "0.9.0-beta.1 4350"
expect "its release: a code above 1.4.0's (4321)" v0.9.0 "$(release 0.9.0 435)" "0.9.0 4351"
expect "another version's line" v1.4.0 "$(release 1.3.0 395)" error
expect "a beta's line for a release" v1.4.0 "$(beta 1.4.0-beta.2 400)" error
expect "no build number" v1.4.0 "ONIT 1.4.0" error
expect "an empty body" v1.4.0 "" error
expect "not a tag" build-126 "$(release 1.4.0 400)" error
expect "above Play's maximum" v1.4.0 "$(release 1.4.0 210000000)" error

[ "$FAILS" = 0 ] || { echo "$FAILS test(s) failed"; exit 1; }
echo "all play-version tests passed"
