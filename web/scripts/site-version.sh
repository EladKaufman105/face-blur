#!/usr/bin/env bash
# Prints the version the web app shows (ONIT_VERSION, web.yml's deploy), from ci/version.sh and the git tags, as the app's.
# Run in the checkout being built, with history and tags.
#   beta     "X.Y.Z beta": the line develop is working on.
#   release  "X.Y.Z": the release on main's commit; the last release while only files outside the app changed since it (no release
#            follows such a push); else the version build.yml is about to tag.
# Usage: web/scripts/site-version.sh beta|release
set -euo pipefail
ci=$(cd "$(dirname "${BASH_SOURCE[0]}")/../../ci" && pwd)

case "${1:-}" in
  beta)
    v=$(bash "$ci/version.sh" beta)
    echo "${v%-beta.*} beta"
    ;;
  release)
    # Only tags of the current numbering (ci/version.sh tags).
    tags=$(bash "$ci/version.sh" tags HEAD)
    last=$(git tag -l 'v*' --merged HEAD | grep -Fx -f <(printf '%s\n' "$tags") | grep -E '^v[0-9]+\.[0-9]+\.[0-9]+$' | sort -V | tail -n 1 || true)
    excludes=$(bash "$ci/promote-check.sh" excludes)
    skip=()
    while IFS= read -r path; do skip+=(":(exclude,glob)$path"); done <<< "$excludes"
    # No renames: names and ids are enough, so a checkout without blobs needs none.
    if [ -n "$last" ] && git diff --no-renames --quiet "$last" HEAD -- . "${skip[@]}"; then
      echo "${last#v}"
    else
      bash "$ci/version.sh" release
    fi
    ;;
  *)
    echo "usage: web/scripts/site-version.sh beta|release" >&2
    exit 1
    ;;
esac
