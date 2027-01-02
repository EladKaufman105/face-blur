#!/usr/bin/env bash
# Prints the app's next version (no "v") from the git tags; CI never commits it anywhere.
#   beta    develop: X.Y.Z-beta.N, the next minor's next beta
#   release main: X.Y.0 after betas of it (develop merged in), else X.Y.Z+1 (a hotfix)
#   dev     anything else (PRs, local builds)
# version.properties (at ref) gives major, and may give first=X.Y.Z: the numbering started over at
# that version, and only tags whose commit has the same first= line count.
# Usage: ci/version.sh beta|release|dev [ref]. Needs the tags fetched.
#        ci/version.sh tags [ref]: the v* tags that count for ref.
set -euo pipefail

die() { echo "version.sh: $*" >&2; exit 1; }

MODE="${1:-}"
REF="${2:-HEAD}"
case "$MODE" in
  beta|release|tags) ;;
  dev) echo "0.0.0-dev"; exit 0 ;;
  *) die "usage: ci/version.sh beta|release|dev|tags [ref]" ;;
esac
git rev-parse -q --verify "$REF^{commit}" > /dev/null || die "no such commit: $REF"

# version.properties at the ref.
PROPS=""
HAS_PROPS=0
if git cat-file -e "$REF:version.properties" 2> /dev/null; then
  PROPS=$(git show "$REF:version.properties" | tr -d '\r') || die "can't read version.properties at $REF"
  HAS_PROPS=1
fi
# prop <name> <pattern of the value>
prop() { printf '%s\n' "$PROPS" | sed -n "s/^[[:space:]]*$1[[:space:]]*=[[:space:]]*\($2\)[[:space:]]*\$/\1/p" | tail -n 1; }

FIRST=$(prop first '[0-9][0-9]*\.[0-9][0-9]*\.[0-9][0-9]*')
if [ -z "$FIRST" ] && grep -q '^[[:space:]]*first[[:space:]]*=' <<< "$PROPS"; then
  die "version.properties at $REF: first= is not X.Y.Z"
fi

# TAGS: the v* tags of this numbering. Without first=, every one.
ALL=$(git tag -l 'v*')
TAGS=$ALL
if [ -n "$FIRST" ] && [ -n "$ALL" ]; then
  mapfile -t refs < <(sed 's|^|refs/tags/|' <<< "$ALL")
  rc=0
  found=$(git grep -l -E "^[[:space:]]*first[[:space:]]*=[[:space:]]*${FIRST//./\\.}[[:space:]]*\$" "${refs[@]}" -- ':(top)version.properties') || rc=$?
  # 1: no tag has the line.
  [ "$rc" -le 1 ] || die "can't read version.properties of the tags"
  TAGS=$(printf '%s\n' "$found" | sed -n 's|^refs/tags/\([^:]*\):.*|\1|p')
fi
if [ "$MODE" = tags ]; then
  [ -z "$TAGS" ] || printf '%s\n' "$TAGS"
  exit 0
fi

# The last release: the highest vX.Y.Z tag that counts (legacy build-N / test-N tags don't).
LAST=$(printf '%s\n' "$TAGS" | grep -E '^v[0-9]+\.[0-9]+\.[0-9]+$' | sed 's/^v//' | sort -t. -k1,1n -k2,2n -k3,3n | tail -n 1 || true)
# The numbering started over and nothing is released in it yet.
NEW=0
if [ -n "$FIRST" ] && [ -z "$LAST" ]; then NEW=1; fi
LAST=${LAST:-0.0.0}
IFS=. read -r LMAJ LMIN LPAT <<< "$LAST"
LMAJ=$((10#$LMAJ)); LMIN=$((10#$LMIN)); LPAT=$((10#$LPAT))

# The major asked for in version.properties at the ref.
if [ "$HAS_PROPS" = 1 ]; then
  MAJOR=$(prop major '[0-9][0-9]*')
  [ -n "$MAJOR" ] || die "version.properties at $REF has no major=<number>"
  MAJOR=$((10#$MAJOR))
else
  MAJOR=$LMAJ
fi

# The line being worked on: first= while nothing is released yet, a new major if asked for, else
# the next minor.
if [ "$NEW" = 1 ] && [ "$MAJOR" = "${FIRST%%.*}" ]; then
  NEXT="$FIRST"
elif [ "$MAJOR" -gt "$LMAJ" ]; then
  NEXT="$MAJOR.0.0"
else
  [ "$MAJOR" -eq "$LMAJ" ] || echo "version.sh: major=$MAJOR is below the last release $LAST, ignored" >&2
  NEXT="$LMAJ.$((LMIN + 1)).0"
fi
BETA_RE="^v${NEXT//./\\.}-beta\\.[0-9]+\$"

if [ "$MODE" = beta ]; then
  N=$(printf '%s\n' "$TAGS" | grep -E "$BETA_RE" | sed 's/.*-beta\.//' | sort -n | tail -n 1 || true)
  VERSION="$NEXT-beta.$(( 10#${N:-0} + 1 ))"
else
  # A release is already tagged here: a re-run must not make it a hotfix.
  DONE=$(git tag -l 'v*' --points-at "$REF" | grep -E '^v[0-9]+\.[0-9]+\.[0-9]+$' || true)
  [ -z "$DONE" ] || die "$REF is already released as ${DONE//$'\n'/ }"
  BETAS=$(git tag -l "v$NEXT-beta.*" --merged "$REF" | grep -E "$BETA_RE" | grep -Fx -f <(printf '%s\n' "$TAGS") || true)
  if [ "$NEW" = 1 ] || [ "$MAJOR" -gt "$LMAJ" ] || [ -n "$BETAS" ]; then
    VERSION="$NEXT"
  else
    VERSION="$LMAJ.$LMIN.$((LPAT + 1))"
  fi
fi

# A number the old numbering used is taken: stop, never skip to another one.
if [ -n "$FIRST" ]; then
  LINE=${VERSION%-beta.*}
  OLD=$(printf '%s\n' "$ALL" | grep -E "^v${LINE//./\\.}(-beta\\.[0-9]+)?\$" | grep -vFx -f <(printf '%s\n' "$TAGS") || true)
  if [ -n "$OLD" ]; then
    die "version $LINE is taken by the old numbering (${OLD//$'\n'/ }). The owner has to decide: remove or rename those old releases and tags (and any later ones of the same major), or ask for a major no old tag uses (major=3)."
  fi
fi

if git rev-parse -q --verify "refs/tags/v$VERSION" > /dev/null; then
  die "tag v$VERSION already exists"
fi
echo "version.sh: last release $LAST, major $MAJOR, $MODE at $REF -> $VERSION" >&2
echo "$VERSION"
