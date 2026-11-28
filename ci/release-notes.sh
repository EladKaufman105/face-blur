#!/usr/bin/env bash
# "What's new" for a beta or a release: the changes merged since the previous one, as markdown.
#   ci/release-notes.sh beta     a beta from develop: since the newest beta tag before HEAD
#   ci/release-notes.sh release  a release from main: since the newest release tag before HEAD
# Each change is a squashed PR's title ("Title (#12)"), grouped: the app (it touches app/ or
# shared/, not only tests, the perf baseline or test vectors), only the web app (web/), or behind
# the scenes (CI, docs, tests: by path or by a "CI:", "Docs:", "Tests:", "Perf:" title). Needs the
# history and tags (fetch-depth 0). Never fails a build: on any error it prints one line saying the notes are missing.
set -uo pipefail

kind=${1:?beta or release}
repo=${GITHUB_REPOSITORY:-EladKaufman105/face-blur}

notes() {
  local prev range sha subject files app=() web=() other=() fixes=() line log merges t
  if [ "$kind" = beta ]; then
    prev=$(git tag --merged HEAD --no-contains HEAD --list 'v*-beta.*' --sort=-creatordate | head -n1)
  else
    prev=$(git tag --merged HEAD --no-contains HEAD --list 'v[0-9]*.[0-9]*.[0-9]*' --sort=-creatordate | grep -v -- '-' | head -n1)
  fi
  # HEAD's own tag (a re-run) is not "previous". With no earlier tag (the first 2.x release): since
  # the newest legacy release tag (build-N).
  [ -n "$prev" ] || prev=$(git tag --merged HEAD --no-contains HEAD --list 'build-*' --sort=-creatordate | head -n1)
  [ -n "$prev" ] || return 1
  range="$prev..HEAD"
  log=$(git log --no-merges --format='%H%x09%s' "$range") || return 1
  merges=$(git log --merges --first-parent --format='%s' "$range") || return 1

  while IFS=$'\t' read -r sha subject; do
    [ -n "$sha" ] || continue
    line="- $(clean "$subject")"
    files=$(git diff-tree --no-commit-id --name-only -r "$sha")
    if [[ $subject =~ ^(CI|Docs|Tests?|Perf):\  ]]; then other+=("$line")
    elif grep -vE '^shared/(perf|vectors)/|^app/src/(test|androidTest)/' <<< "$files" | grep -qE '^(app|shared)/'; then app+=("$line")
    elif grep -qE '^web/' <<< "$files"; then web+=("$line")
    else other+=("$line"); fi
  done <<< "$log"
  # Hotfixes reach main as merge commits (their own commits are listed above too).
  while IFS= read -r subject; do
    [[ $subject =~ ^Merge\ pull\ request\ \#([0-9]+)\ from\ [^/]+/hotfix/(.+)$ ]] || continue
    fixes+=("- $(clean "Hotfix ${BASH_REMATCH[2]} (#${BASH_REMATCH[1]})")")
  done <<< "$merges"

  echo "## What's new since $prev"
  if [ ${#app[@]} -eq 0 ] && [ ${#web[@]} -eq 0 ] && [ ${#other[@]} -eq 0 ] && [ ${#fixes[@]} -eq 0 ]; then
    echo; echo "No changes."; return
  fi
  if [ ${#fixes[@]} -gt 0 ]; then echo; echo "### Hotfixes"; printf '%s\n' "${fixes[@]}"; fi
  if [ ${#app[@]} -gt 0 ]; then echo; echo "### In the app"; printf '%s\n' "${app[@]}"; fi
  if [ ${#web[@]} -gt 0 ]; then echo; echo "### Web app only"; printf '%s\n' "${web[@]}"; fi
  if [ ${#other[@]} -gt 0 ]; then echo; echo "### Behind the scenes (CI, docs, tests)"; printf '%s\n' "${other[@]}"; fi
}

# A title as a safe markdown line: no @mentions, no HTML (an open "<!--" would hide the rest of the
# page), and a PR number at the end ("Title (#12)") becomes a link.
clean() {
  local t=$1
  # Quoted replacements: bash 5.2 reads a bare & in one as the matched text.
  t=${t//'&'/'&amp;'}; t=${t//'<'/'&lt;'}; t=${t//'>'/'&gt;'}; t=${t//'@'/'@&#8203;'}
  if [[ $t =~ ^(.*)\ \(#([0-9]+)\)$ ]]; then
    t="${BASH_REMATCH[1]} ([#${BASH_REMATCH[2]}](https://github.com/$repo/pull/${BASH_REMATCH[2]}))"
  fi
  printf '%s' "$t"
}

out=$(notes 2> /dev/null) && [ -n "$out" ] || out="(The list of changes could not be made for this build.)"
printf '%s\n' "$out"
