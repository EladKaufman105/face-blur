#!/usr/bin/env bash
# The version of the Google Play bundle of a release or beta, from its tag and the body of its
# GitHub release (stdin): prints name=<versionName> and code=<versionCode>.
#   ci/play-version.sh <tag> < body
# The first line holds the build number (build.yml writes it; it is the GitHub APK's versionCode).
# On Play: build*10 for a beta, build*10+1 for a release. A release promoted from a beta has its
# build number, and Play takes a versionCode only once: so it can still be uploaded after the beta,
# and any later build is higher than both.
set -euo pipefail

bad() { echo "::error::play-version: $*" >&2; exit 1; }
TAG=${1:?tag}
[[ "$TAG" =~ ^v[0-9]+\.[0-9]+\.[0-9]+(-beta\.[0-9]+)?$ ]] || bad "not a release or beta tag: write it as v1.4.0 or v1.4.0-beta.2"
NAME=${TAG#v}
IFS= read -r FIRST || true
FIRST=${FIRST%$'\r'}
case "$NAME" in
  *-beta.*) BUILD=$(sed -n "s/^Beta ${NAME//./\\.} from develop .*, build \([1-9][0-9]*\)\. .*/\1/p" <<< "$FIRST"); LAST=0 ;;
  *) BUILD=$(sed -n "s/^ONIT ${NAME//./\\.}, build \([1-9][0-9]*\) (the Android versionCode)\..*/\1/p" <<< "$FIRST"); LAST=1 ;;
esac
[ -n "$BUILD" ] || bad "can't read the build number from the first line of release $TAG"
CODE=$((BUILD * 10 + LAST))
[ "$CODE" -le 2100000000 ] || bad "versionCode $CODE is above Play's maximum"
echo "name=$NAME"
echo "code=$CODE"
