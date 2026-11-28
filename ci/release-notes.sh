#!/usr/bin/env bash
# "What's new" for a beta or a release: the changes merged since the previous one, as markdown.
#   ci/release-notes.sh beta     a beta from develop: since the newest beta tag before HEAD
#   ci/release-notes.sh release  a release from main: since the newest release tag before HEAD
# Each change is a squashed PR's title ("Title (#12)"), grouped by what it touches: the app (app/,
# shared/ but its perf baseline and test vectors), only the web app (web/), or neither (CI, docs,
# tests). Needs the history and tags (fetch-depth 0). Never fails a build: on any error it prints one line saying the notes are missing.
set -uo pipefail

kind=${1:?beta or release}
repo=${GITHUB_REPOSITORY:-EladKaufman105/face-blur}

notes() {
  local prev range sha subject files app=() web=() other=() line
  if [ "$kind" = beta ]; then
    prev=$(git tag --merged HEAD --no-contains HEAD --list 'v*-beta.*' --sort=-creatordate | head -n1)
  else
    prev=$(git tag --merged HEAD --no-contains HEAD --list 'v[0-9]*.[0-9]*.[0-9]*' --sort=-creatordate | grep -v -- '-' | head -n1)
  fi
  # The tag of HEAD itself (a re-run) is not "previous". With no earlier tag: the last 30 changes.
  if [ -n "$prev" ]; then range="$prev..HEAD"; else range="HEAD~30..HEAD"; fi

  while IFS=$'\t' read -r sha subject; do
    [ -n "$sha" ] || continue
    # A PR number at the end becomes a link: "Title (#12)".
    line="- ${subject}"
    if [[ $subject =~ ^(.*)\ \(#([0-9]+)\)$ ]]; then
      line="- ${BASH_REMATCH[1]} ([#${BASH_REMATCH[2]}](https://github.com/$repo/pull/${BASH_REMATCH[2]}))"
    fi
    files=$(git diff-tree --no-commit-id --name-only -r "$sha")
    if grep -vE '^shared/(perf|vectors)/' <<< "$files" | grep -qE '^(app|shared)/'; then app+=("$line")
    elif grep -qE '^web/' <<< "$files"; then web+=("$line")
    else other+=("$line"); fi
  done < <(git log --no-merges --format='%H%x09%s' "$range")

  echo "## What's new${prev:+ since $prev}"
  if [ ${#app[@]} -eq 0 ] && [ ${#web[@]} -eq 0 ] && [ ${#other[@]} -eq 0 ]; then
    echo; echo "No changes."; return
  fi
  if [ ${#app[@]} -gt 0 ]; then echo; echo "### In the app"; printf '%s\n' "${app[@]}"; fi
  if [ ${#web[@]} -gt 0 ]; then echo; echo "### Web app only"; printf '%s\n' "${web[@]}"; fi
  if [ ${#other[@]} -gt 0 ]; then echo; echo "### Behind the scenes (CI, docs, tests)"; printf '%s\n' "${other[@]}"; fi
}

out=$(notes 2> /dev/null) && [ -n "$out" ] || out="(The list of changes could not be made for this build.)"
printf '%s\n' "$out"
