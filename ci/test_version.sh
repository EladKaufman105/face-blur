#!/usr/bin/env bash
# Tests ci/version.sh on throwaway git repos: the branch flow from no tags to a major bump. Then
# the release candidate (RC) rules: a release's version is its beta's without -beta.N
# (build.yml's rc build relies on it), ci/promote-check.sh (with a fake GitHub API) and
# ci/verify-rc.sh (with fake aapt2 / apksigner).
set -euo pipefail

CI="$(cd "$(dirname "$0")" && pwd)"
SCRIPT="$CI/version.sh"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
FAILS=0

export GIT_AUTHOR_NAME=t GIT_AUTHOR_EMAIL=t@t GIT_COMMITTER_NAME=t GIT_COMMITTER_EMAIL=t@t
export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1

# expect <what> <wanted> <mode> [ref]
expect() {
  local what=$1 want=$2 got
  shift 2
  got=$(bash "$SCRIPT" "$@" 2> /dev/null) || got="(exit $?)"
  if [ "$got" = "$want" ]; then echo "ok   $what: $* -> $got"
  else echo "FAIL $what: $* -> $got, wanted $want"; FAILS=$((FAILS + 1)); fi
}

# expect_fail <what> <mode> [ref]
expect_fail() {
  local what=$1 got
  shift
  if got=$(bash "$SCRIPT" "$@" 2> "$TMP/err"); then
    echo "FAIL $what: $* -> $got, wanted an error"; FAILS=$((FAILS + 1))
  else echo "ok   $what: $* -> error: $(tail -n 1 "$TMP/err")"; fi
}

commit() { git commit -q --allow-empty -m "$1"; }

# The whole flow, with or without the old v2.1.0-beta.* tags (from before the first release became
# 1.0.0) in the history. They must change nothing.
flow() {
  local old_betas=$1 dir="$TMP/repo$1"
  git init -q -b main "$dir"
  cd "$dir"
  commit "old main"
  expect "no tags, no version.properties" 0.1.0-beta.1 beta
  expect "no tags, no version.properties" 0.0.1 release
  printf '# comment\nmajor=1\n' > version.properties
  git add version.properties
  commit "version.properties"
  expect "no tags" 1.0.0-beta.1 beta
  expect "no tags" 1.0.0 release
  expect "no tags" 0.0.0-dev dev
  git tag build-126; git tag test-127; git tag models-1
  expect "legacy tags" 1.0.0-beta.1 beta
  expect "legacy tags" 1.0.0 release
  if [ "$old_betas" = 1 ]; then
    git tag v2.1.0-beta.57; git tag v2.1.0-beta.58
    expect "old v2.1.0-beta tags" 1.0.0-beta.1 beta
    expect "old v2.1.0-beta tags" 1.0.0 release
  fi

  # develop: two features merged, a beta each.
  git checkout -q -b develop
  commit "feature 1"; git tag v1.0.0-beta.1
  commit "feature 2"; git tag v1.0.0-beta.2
  expect "develop after beta.2" 1.0.0-beta.3 beta develop
  # A feature branch's own commits don't matter until merged.
  git checkout -q -b feature/x
  commit "work"
  expect "dev on a feature" 0.0.0-dev dev feature/x

  # Release: develop merged into main.
  git checkout -q main
  git merge -q --no-ff -m "Merge develop" develop
  expect "develop merged into main" 1.0.0 release main
  expect "next beta before v1.0.0 exists" 1.0.0-beta.3 beta develop
  git tag v1.0.0
  expect_fail "re-run of a tagged release" release main
  expect "after v1.0.0" 1.1.0-beta.1 beta develop
  git checkout -q develop
  git merge -q --no-ff -m "Merge main" main
  commit "feature 3"; git tag v1.1.0-beta.1

  # Hotfix on main, a 1.1.0 beta on develop it can't reach.
  git checkout -q main
  git checkout -q -b hotfix/crash
  commit "fix"
  git checkout -q main
  git merge -q --no-ff -m "Merge hotfix/crash" hotfix/crash
  expect "hotfix after v1.0.0" 1.0.1 release main
  git tag v1.0.1
  expect "after v1.0.1" 1.1.0-beta.2 beta develop
  git checkout -q develop
  git merge -q --no-ff -m "Merge main" main
  expect "develop with the hotfix" 1.1.0-beta.2 beta develop

  # A major bump asked for in version.properties.
  printf 'major=2\n' > version.properties
  git commit -q -am "major 3"
  expect "major=2" 2.0.0-beta.1 beta develop
  expect "major=2" 2.0.0 release develop
  # main still says 2: its hotfixes stay on 2.1.
  git checkout -q main
  commit "another fix"
  expect "main with major=1" 1.0.2 release main
  cd "$TMP"
}

flow 0
flow 1

# --- The numbering starts over (version.properties first=0.9.0), on a history like the real one:
# releases v1.0.0..v1.4.0 and their betas, a 1.5.0 beta on develop, v2.1.0-beta.N.
old_history() {
  local dir=$1 m
  git init -q -b main "$dir"
  cd "$dir"
  printf 'major=1\n' > version.properties
  git add version.properties
  commit "old main"
  git tag v2.1.0-beta.57; git tag v2.1.0-beta.58
  git checkout -q -b develop
  for m in 0 1 2 3 4; do
    commit "feature 1.$m"; git tag "v1.$m.0-beta.1"
    git checkout -q main
    git merge -q --no-ff -m "Release 1.$m.0" develop
    git tag "v1.$m.0"
    git checkout -q develop
  done
  commit "feature 1.5"; git tag v1.5.0-beta.1
}
restart() {
  printf 'major=0\nfirst=0.9.0\n' > version.properties
  git commit -q -am "versions go back to 0.9"
}
# notes <beta|release>: the "since" line of ci/release-notes.sh. Tags are ordered by commit date.
notes_since() {
  local got
  got=$(bash "$CI/release-notes.sh" "$1" | head -n 1)
  if [ "$got" = "## What's new since $2" ]; then echo "ok   $1 notes since $2"
  else echo "FAIL $1 notes: $got, wanted since $2"; FAILS=$((FAILS + 1)); fi
}
# tick: later commits get a later date (the notes pick the previous tag by date).
CLOCK=1800000000
tick() { CLOCK=$((CLOCK + 60)); export GIT_COMMITTER_DATE="$CLOCK +0000"; }

eval "real_$(declare -f commit)"
commit() { tick; real_commit "$@"; }
old_history "$TMP/restart"
expect "before the restart" 1.5.0-beta.2 beta develop
tick; restart
expect "first beta" 0.9.0-beta.1 beta develop
expect "release, no beta yet" 0.9.0 release develop
expect "main still has the old numbering" 1.4.1 release "$(git commit-tree -p main -m fix 'main^{tree}')"
notes_since beta v1.5.0-beta.1
git tag v0.9.0-beta.1
commit "fix 1"
expect "second beta" 0.9.0-beta.2 beta develop
notes_since beta v0.9.0-beta.1
git tag v0.9.0-beta.2
tick; git checkout -q main; git merge -q --no-ff -m "Release 0.9.0" develop
expect "release after the betas" 0.9.0 release main
notes_since release v1.4.0
git tag v0.9.0
expect_fail "re-run of v0.9.0" release main
expect "next minor" 0.10.0-beta.1 beta develop
git checkout -q -b hotfix/crash; commit "fix"; git checkout -q main
tick; git merge -q --no-ff -m "Merge hotfix/crash" hotfix/crash
expect "hotfix" 0.9.1 release main
git tag v0.9.1
git checkout -q develop; tick; git merge -q --no-ff -m "Merge main" main
commit "feature"
expect "develop with the hotfix" 0.10.0-beta.1 beta develop
git tag v0.10.0-beta.1
notes_since beta v0.9.0-beta.2
expect "0.10 release" 0.10.0 release develop
# The web app's release label: the 1.x tags on main don't count.
site() {
  local got
  got=$(bash "$CI/../web/scripts/site-version.sh" release 2> /dev/null) || got="(exit $?)"
  if [ "$got" = "$1" ]; then echo "ok   site version: $got"; else echo "FAIL site version: $got, wanted $1"; FAILS=$((FAILS + 1)); fi
}
git checkout -q main
site 0.9.1
# The tags that count.
got=$(bash "$SCRIPT" tags develop | sort | tr '\n' ' ')
if [ "$got" = "v0.10.0-beta.1 v0.9.0 v0.9.0-beta.1 v0.9.0-beta.2 v0.9.1 " ]; then echo "ok   counted tags: $got"
else echo "FAIL counted tags: $got"; FAILS=$((FAILS + 1)); fi
# 1.0.0, asked for: its old tags are in the way. An error that names them, never another number.
git checkout -q develop
sed -i 's/^major=0/major=1/' version.properties
git commit -q -am "major 1"
for mode in beta release; do
  expect_fail "major=1 while v1.0.0 exists" "$mode" develop
  if grep -q 'version 1.0.0 is taken.*v1\.0\.0.*owner has to decide' "$TMP/err"; then echo "ok   $mode: the message names v1.0.0"
  else echo "FAIL $mode: message: $(cat "$TMP/err")"; FAILS=$((FAILS + 1)); fi
done
# The release deleted but not its beta: still taken.
git tag -d v1.0.0 > /dev/null
expect_fail "major=1 while v1.0.0-beta.1 exists" beta develop
# Once the owner removed them, 1.0.0 follows.
git tag -d v1.0.0-beta.1 > /dev/null
expect "major=1 after the old tags are gone" 1.0.0-beta.1 beta develop
expect "major=1 release" 1.0.0 release develop
git tag v1.0.0-beta.1
git checkout -q main; tick; git merge -q --no-ff -m "Release 1.0.0" develop
expect "1.0.0" 1.0.0 release main
git tag v1.0.0
expect_fail "1.1.0 is an old number too" beta develop
unset GIT_COMMITTER_DATE
commit() { real_commit "$@"; }
git checkout -q develop
printf 'major=0\nfirst=0.9\n' > version.properties
git commit -q -am "bad first"
expect_fail "first= that isn't X.Y.Z" beta develop
if grep -q 'first= is not X.Y.Z' "$TMP/err"; then echo "ok   the message names first="
else echo "FAIL first=: message: $(cat "$TMP/err")"; FAILS=$((FAILS + 1)); fi
cd "$TMP"

# A tag made meanwhile by another run (hidden from the listing, seen by the final check).
cd "$TMP/repo0"
mkdir -p "$TMP/bin"
REAL_GIT=$(command -v git)
cat > "$TMP/bin/git" <<EOF
#!/usr/bin/env bash
if [ "\$1" = tag ]; then "$REAL_GIT" "\$@" | grep -vx 'v2.0.0-beta.1'; exit 0; fi
exec "$REAL_GIT" "\$@"
EOF
chmod +x "$TMP/bin/git"
git tag v2.0.0-beta.1 develop
PATH="$TMP/bin:$PATH" expect_fail "existing tag" beta develop
expect_fail "bad mode" nightly
expect_fail "bad ref" beta no-such-branch
cd "$TMP"

ok() { echo "ok   $*"; }
bad() { echo "FAIL $*"; FAILS=$((FAILS + 1)); }

# --- The RC's version: build.yml builds it on develop as the beta's version without -beta.N, and
# main promotes it only if that is what ci/version.sh gives the release.
# tag_beta <ref>: tags the beta build.yml would publish at ref.
tag_beta() { BETA_V=$(bash "$SCRIPT" beta "$1" 2> /dev/null); git tag "v$BETA_V" "$1"; }
# expect_rc <what> <release ref>
expect_rc() { expect "$1: the RC's version" "${BETA_V%-beta.*}" release "$2"; }

git init -q -b main "$TMP/rc"
cd "$TMP/rc"
printf 'major=1\n' > version.properties
git add version.properties
commit "old main"
git checkout -q -b develop
commit "feature 1"; tag_beta develop
commit "feature 2"; tag_beta develop
git checkout -q main
git merge -q --no-ff -m "Merge develop" develop
expect_rc "first release" main
git tag v1.0.0
git checkout -q develop
git merge -q --no-ff -m "Merge main" main
commit "feature 3"; tag_beta develop
# A hotfix released after that beta was built (the last release moves to 1.0.1)...
git checkout -q main
commit "fix"
expect "hotfix" 1.0.1 release main
git tag v1.0.1
# ...and the release of that beta, without the merge-back (promote-check then sees the tree differ)
git checkout -q -b rel1 main
git merge -q --no-ff -m "Merge develop" develop
expect_rc "release, the hotfix not merged back" rel1
# ...and with it (a new beta).
git checkout -q develop
git merge -q --no-ff -m "Merge main" main
tag_beta develop
git checkout -q -b rel2 main
git merge -q --no-ff -m "Merge develop" develop
expect_rc "release after the merge-back" rel2
# A major bump.
git checkout -q develop
printf 'major=2\n' > version.properties
git commit -q -am "major 3"
tag_beta develop
git checkout -q -b rel3 main
git merge -q --no-ff -m "Merge develop" develop
expect_rc "major release" rel3
cd "$TMP"

# --- ci/promote-check.sh, with a fake GitHub API.
PC="$CI/promote-check.sh"
API="$TMP/api"
SHA_RC=$(printf 'rc' | sha256sum | cut -d' ' -f1)
fake() { mkdir -p "$API"; printf '%s\n' "$2" > "$API/$(printf '%s' "$1" | tr '/?&=' '____').json"; }
good_api() {
  rm -rf "$API"
  fake repos/o/r/releases/tags/v1.0.0-beta.2 "{\"prerelease\": true, \"draft\": false, \"body\": \"Beta 1.0.0-beta.2 from develop, build 200.\\r\\n\\r\\nrc-run: 555\\r\\nrc-sha256: $SHA_RC\"}"
  fake repos/o/r/actions/runs/555 "{\"path\": \".github/workflows/build.yml\", \"event\": \"push\", \"head_branch\": \"develop\", \"head_sha\": \"$BETA_SHA\", \"status\": \"completed\", \"conclusion\": \"success\", \"head_repository\": {\"full_name\": \"o/r\"}, \"run_number\": 200}"
  fake 'repos/o/r/actions/runs/555/jobs?per_page=100' '{"jobs": [{"name": "plan", "conclusion": "success"}, {"name": "e2e (shard 1)", "conclusion": "success"}, {"name": "e2e (shard 2)", "conclusion": "success"}, {"name": "publish", "conclusion": "success"}]}'
  fake 'repos/o/r/actions/runs/555/artifacts?name=release-candidate' '{"artifacts": [{"name": "release-candidate", "expired": false}]}'
  fake repos/o/r/releases/latest '{"body": "ONIT 2.0, build 128. APK for arm64 (vivo X300 Pro).\nFix the build 999 times"}'
}
# plan_expect <what> <wanted mode> [ref]: and, for promote, the outputs.
plan_expect() {
  local what=$1 want=$2 ref=${3:-rel} out mode
  out=$(PROMOTE_FAKE_API="$API" GITHUB_REPOSITORY=o/r bash "$PC" plan "$ref" 2> "$TMP/err") || { bad "$what: plan failed: $(tail -n 1 "$TMP/err")"; return; }
  mode=$(printf '%s\n' "$out" | sed -n 's/^mode=//p')
  if [ "$mode" != "$want" ]; then bad "$what: mode=$mode, wanted $want ($(tail -n 1 "$TMP/err"))"; return; fi
  if [ "$want" = promote ]; then
    for kv in version=1.0.0 beta=v1.0.0-beta.2 rc_run=555 "rc_sha256=$SHA_RC" rc_version_code=200; do
      printf '%s\n' "$out" | grep -qx "$kv" || { bad "$what: no $kv in: $out"; return; }
    done
  fi
  ok "$what: mode=$mode$([ "$want" = full ] && echo " ($(printf '%s\n' "$out" | sed -n 's/^reason=//p'))")"
}
# release_of <branch>: a release branch from main with that branch merged in.
release_of() { git checkout -q -B rel main; git merge -q --no-ff -m "Merge $1" "$1"; }

git init -q -b main "$TMP/pc"
cd "$TMP/pc"
printf 'major=1\n' > version.properties
mkdir -p .github/workflows app web docs ci
cp "$CI/../.github/workflows/web.yml" "$CI/../.github/workflows/build.yml" .github/workflows/
echo 1 > app/a.txt; echo 1 > web/w.txt
git add -A; commit "old main"
git checkout -q -b develop
commit "feature 1"; tag_beta develop
echo 2 > app/a.txt; git commit -q -am "feature 2"; tag_beta develop
BETA_SHA=$(git rev-parse HEAD)
expect_branch() { git checkout -q -b "$1" develop; mkdir -p "$(dirname "$2")"; echo x >> "$2"; git add -A; commit "$1"; git checkout -q develop; }
expect_branch dev-web web/w.txt
expect_branch dev-docs docs/a.md
expect_branch dev-wi18n ci/web_i18n_check.py
expect_branch dev-app app/a.txt
expect_branch dev-buildyml .github/workflows/build.yml
expect_branch dev-props version.properties
good_api

release_of develop; plan_expect "the beta's own tree" promote
release_of dev-web; plan_expect "a web change after the beta" promote
release_of dev-docs; plan_expect "a docs change after the beta" promote
release_of dev-wi18n; plan_expect "ci/web_i18n_check.py after the beta" promote
release_of dev-app; plan_expect "an app change after the beta" full
release_of dev-buildyml; plan_expect "a build.yml change after the beta (PIPELINE)" promote
release_of dev-props; plan_expect "a version.properties change after the beta" full
release_of develop
FORCE_FULL=true plan_expect "force_full" full
rm -rf "$API"; plan_expect "no API answers" full
good_api; fake repos/o/r/releases/tags/v1.0.0-beta.2 '{"prerelease": true, "draft": false, "body": "Beta 1.0.0-beta.2, an old one"}'
plan_expect "no rc-run in the beta's release" full
good_api; fake repos/o/r/releases/tags/v1.0.0-beta.2 "{\"prerelease\": false, \"draft\": false, \"body\": \"rc-run: 555\\nrc-sha256: $SHA_RC\"}"
plan_expect "the beta's release isn't a pre-release" full
good_api; fake repos/o/r/releases/tags/v1.0.0-beta.2 "{\"prerelease\": true, \"draft\": false, \"body\": \"rc-run: 555\\nrc-run: 556\\nrc-sha256: $SHA_RC\"}"
plan_expect "two rc-run lines" full
# "<from>|<to>" in the run's JSON.
for change in '"event": "push"|"event": "workflow_dispatch"' '"head_branch": "develop"|"head_branch": "main"' \
  "\"head_sha\": \"$BETA_SHA\"|\"head_sha\": \"0000000000000000000000000000000000000000\"" \
  '"path": ".github/workflows/build.yml"|"path": ".github/workflows/web.yml"' '"conclusion": "success"|"conclusion": "failure"' \
  '"status": "completed"|"status": "in_progress"' '"full_name": "o/r"|"full_name": "fork/r"'; do
  good_api
  sed -i "s|$change|" "$API/repos_o_r_actions_runs_555.json"
  plan_expect "the RC's run: ${change##*|}" full
done
good_api; fake 'repos/o/r/actions/runs/555/jobs?per_page=100' '{"jobs": [{"name": "e2e (shard 1)", "conclusion": "success"}, {"name": "e2e (shard 2)", "conclusion": "failure"}, {"name": "publish", "conclusion": "success"}]}'
plan_expect "an e2e shard failed" full
good_api; fake 'repos/o/r/actions/runs/555/jobs?per_page=100' '{"jobs": [{"name": "e2e (shard 1)", "conclusion": "success"}, {"name": "publish", "conclusion": "skipped"}]}'
plan_expect "publish skipped" full
good_api; fake 'repos/o/r/actions/runs/555/artifacts?name=release-candidate' '{"artifacts": [{"name": "release-candidate", "expired": true}]}'
plan_expect "the RC expired" full
good_api; fake 'repos/o/r/actions/runs/555/artifacts?name=release-candidate' '{"artifacts": []}'
plan_expect "no RC artifact" full
good_api; fake repos/o/r/releases/latest '{"body": "ONIT 2.0.9, build 200 (the Android versionCode)."}'
plan_expect "versionCode not above the last release's" full
good_api; fake repos/o/r/releases/latest '{"body": "Something else"}'
plan_expect "the last release's versionCode unreadable" full
good_api
# Released: a re-run fails ("already released"), it doesn't fall back.
git tag v1.0.0 rel
if PROMOTE_FAKE_API="$API" GITHUB_REPOSITORY=o/r bash "$PC" plan rel > /dev/null 2>&1; then bad "re-run of a released commit: no error"
else ok "re-run of a released commit: error"; fi
# A hotfix has no beta of its version: the full path.
git checkout -q -B hot rel; commit "fix"
plan_expect "hotfix" full hot
git tag -d v1.0.0 > /dev/null

# The git-only check (CLAUDE.md's release check, the release PR's android-build).
if out=$(bash "$PC" dev-web 2> /dev/null); then ok "tree check, web change: same tree"; else bad "tree check, web change: $out"; fi
if out=$(bash "$PC" dev-app 2> /dev/null); then bad "tree check, app change: same tree"
elif printf '%s\n' "$out" | grep -qx app/a.txt; then ok "tree check, app change: lists app/a.txt"; else bad "tree check, app change: $out"; fi
if bash "$PC" no-such-ref > /dev/null 2>&1; then bad "tree check, bad ref: no error"; else ok "tree check, bad ref: error"; fi

# web-tested: a successful web.yml push run on develop that ran the shards, on the same web files.
git checkout -q -b dev-w1 develop; echo 3 > web/w.txt; git commit -q -am "web 1"; W1=$(git rev-parse HEAD)
git checkout -q -b dev-w1-app dev-w1; echo 3 > app/a.txt; git commit -q -am "app after web 1"
git checkout -q -b dev-w2 dev-w1; echo 4 > web/w.txt; git commit -q -am "web 2"
web_api() {
  fake 'repos/o/r/actions/workflows/web.yml/runs?branch=develop&event=push&status=success&per_page=30' "{\"workflow_runs\": [{\"id\": 901, \"head_sha\": \"$W1\", \"path\": \".github/workflows/web.yml\", \"event\": \"push\", \"head_branch\": \"develop\", \"conclusion\": \"success\"}]}"
  fake 'repos/o/r/actions/runs/901/jobs?per_page=100' "{\"jobs\": [{\"name\": \"web / build\", \"conclusion\": \"success\"}, {\"name\": \"web / test (shard $1)\", \"conclusion\": \"$2\"}, {\"name\": \"deploy (beta)\", \"conclusion\": \"success\"}]}"
}
web_expect() {
  local what=$1 want=$2 ref=$3 got
  got=$(PROMOTE_FAKE_API="$API" GITHUB_REPOSITORY=o/r bash "$PC" web-tested "$ref" 2> /dev/null) || got=none
  if [ "$got" = "$want" ]; then ok "web-tested, $what: $got"; else bad "web-tested, $what: $got, wanted $want"; fi
}
web_api 1 success
release_of dev-w1; web_expect "the tested commit" "$W1" rel
release_of dev-w1-app; web_expect "an app change after it" "$W1" rel
release_of dev-w2; web_expect "a web change after it" none rel
web_api 1 failure
release_of dev-w1; web_expect "a shard failed" none rel
fake 'repos/o/r/actions/runs/901/jobs?per_page=100' '{"jobs": [{"name": "deploy (beta)", "conclusion": "success"}]}'
web_expect "deployed without tests" none rel
rm -rf "$API"; web_expect "no API answers" none rel

# lint: build.yml's paths-ignore == EXCLUDES.
if (cd "$CI/.." && bash "$PC" lint > /dev/null); then ok "lint: the repository's lists match"; else bad "lint: the repository's lists differ"; fi
sed -i "/^      - 'docs\/\*\*'$/d" .github/workflows/build.yml
if bash "$PC" lint > /dev/null 2>&1; then bad "lint: a path missing from paths-ignore passed"; else ok "lint: a path missing from paths-ignore fails"; fi
git checkout -q .github/workflows/build.yml
cd "$TMP"

# --- After the restart: the promote path of 0.9.0-beta.N -> 0.9.0, and a hotfix 0.9.1.
old_history "$TMP/pc09"
mkdir -p .github/workflows app
cp "$CI/../.github/workflows/web.yml" "$CI/../.github/workflows/build.yml" .github/workflows/
echo 1 > app/a.txt; git add -A; commit "app"
restart
tag_beta develop
echo 2 > app/a.txt; git commit -q -am "app 2"; tag_beta develop
BETA_SHA=$(git rev-parse HEAD)
if [ "v$BETA_V" = v0.9.0-beta.2 ]; then ok "restart: betas up to v$BETA_V"; else bad "restart: last beta v$BETA_V"; fi
release_of develop
api09() {
  good_api
  fake repos/o/r/releases/tags/v0.9.0-beta.2 "$(cat "$API/repos_o_r_releases_tags_v1.0.0-beta.2.json")"
  fake repos/o/r/releases/latest '{"body": "ONIT 1.4.0, build 150 (the Android versionCode)."}'
}
api09
out=$(PROMOTE_FAKE_API="$API" GITHUB_REPOSITORY=o/r bash "$PC" plan rel 2> "$TMP/err") || out=""
got=$(grep -E '^(version|mode|beta)=' <<< "$out" | tr '\n' ' ')
if [ "$got" = "version=0.9.0 mode=promote beta=v0.9.0-beta.2 " ]; then ok "restart: $got"; else bad "restart promote: $got ($(cat "$TMP/err"))"; fi
git tag v0.9.0 rel
git checkout -q -B hot rel; commit "fix"
out=$(PROMOTE_FAKE_API="$API" GITHUB_REPOSITORY=o/r bash "$PC" plan hot 2> "$TMP/err") || out=""
got=$(grep -E '^(version|mode)=' <<< "$out" | tr '\n' ' ')
if [ "$got" = "version=0.9.1 mode=full " ]; then ok "restart hotfix: $got"; else bad "restart hotfix: $got ($(cat "$TMP/err"))"; fi
cd "$TMP"

# --- ci/release-guard.sh: a superseded or re-run build.yml run publishes nothing.
RG="$CI/release-guard.sh"
git init -q -b develop "$TMP/rg"
cd "$TMP/rg"
commit "a"; A=$(git rev-parse HEAD); git tag v1.0.0-beta.1
commit "b"; B=$(git rev-parse HEAD)
commit "c"; C=$(git rev-parse HEAD); git tag -a -m "annotated" v1.0.0-beta.2
# guard_expect <what> <0|1> <args...>
guard_expect() {
  local what=$1 want=$2 got=0
  shift 2
  bash "$RG" "$@" > "$TMP/out" 2>&1 || got=$?
  if [ "$got" = "$want" ]; then ok "release-guard, $what: exit $got $(tail -n 1 "$TMP/out")"; else bad "release-guard, $what: exit $got, wanted $want ($(cat "$TMP/out"))"; fi
}
commit "d"
guard_expect "a new commit" 0 beta 1.0.0-beta.3 HEAD
guard_expect "a re-run of a published beta" 1 beta 1.0.0-beta.2 "$C"
guard_expect "an older commit a newer beta has" 1 beta 1.0.0-beta.3 "$B"
guard_expect "an old run after a release (the line before's beta)" 1 beta 1.1.0-beta.1 "$A"
guard_expect "not a beta version" 2 beta 1.0.0 HEAD
export RELEASE_GUARD_REMOTE="$TMP/rg"
guard_expect "a free tag" 0 new v1.0.0-beta.3
guard_expect "a taken tag" 1 new v1.0.0-beta.1
GITHUB_SHA=$A guard_expect "a tag an earlier attempt made" 1 new v1.0.0-beta.1
guard_expect "a free tag, again" 0 retry v1.0.0-beta.3
GITHUB_SHA=$A guard_expect "the first try's own tag" 0 retry v1.0.0-beta.1
GITHUB_SHA=$B guard_expect "another run's tag" 1 retry v1.0.0-beta.1
GITHUB_SHA=$C guard_expect "an annotated tag, this commit" 0 retry v1.0.0-beta.2
GITHUB_SHA=$B guard_expect "an annotated tag, another commit" 1 retry v1.0.0-beta.2
guard_expect "a prefix isn't the tag" 0 new v1.0.0-beta
RELEASE_GUARD_REMOTE="$TMP/no-such-repo" guard_expect "an unreadable remote" 2 new v1.0.0-beta.3
unset RELEASE_GUARD_REMOTE
cd "$TMP"

# --- ci/verify-rc.sh, with fake aapt2 and apksigner.
VR="$CI/verify-rc.sh"
CERT=d8a7cc0dab1725c83d419e49e064e6aedca969c7896524ffc0d07625d0dc83fd
printf 'rc' > "$TMP/rc.apk"
cat > "$TMP/bin/aapt2" << 'EOF'
#!/usr/bin/env bash
printf "package: name='%s' versionCode='%s' versionName='%s' platformBuildVersionName='16'\nsdkVersion:'29'\nnative-code: %s\n" "${F_PKG:-com.elad.faceblur}" "${F_CODE:-200}" "${F_NAME:-1.0.0}" "${F_NATIVE:-'arm64-v8a'}"
EOF
cat > "$TMP/bin/apksigner" << 'EOF'
#!/usr/bin/env bash
[ "${F_SIGN_FAIL:-}" = 1 ] && { echo "DOES NOT VERIFY"; exit 1; }
S=${F_SIGNER-Signer #1}
for d in ${F_CERTS?}; do echo "$S certificate DN: CN=FaceBlur, O=Elad"; echo "$S certificate SHA-256 digest: $d"; echo "$S certificate SHA-1 digest: ef03"; done
[ -z "${F_MORE:-}" ] || echo "$F_MORE certificate SHA-256 digest: 0000"
EOF
chmod +x "$TMP/bin/aapt2" "$TMP/bin/apksigner"
export AAPT2="$TMP/bin/aapt2" APKSIGNER="$TMP/bin/apksigner"
# verify_expect <what> <0|1> [VAR=value ...]
verify_expect() {
  local what=$1 want=$2 got=0
  shift 2
  env F_CERTS="$CERT" "$@" bash "$VR" "$TMP/rc.apk" 1.0.0 200 "$SHA_RC" > /dev/null 2> "$TMP/err" || got=1
  if [ "$got" = "$want" ]; then ok "verify-rc, $what: exit $got $(cat "$TMP/err")"; else bad "verify-rc, $what: exit $got, wanted $want"; fi
}
verify_expect "the RC" 0
verify_expect "the beta's app id" 1 F_PKG=com.elad.faceblur.labs
verify_expect "another versionName" 1 F_NAME=1.0.0-beta.2
verify_expect "another versionCode" 1 F_CODE=199
verify_expect "an x86_64 build" 1 "F_NATIVE='arm64-v8a' 'x86_64'"
verify_expect "another signer" 1 F_CERTS=0000000000000000000000000000000000000000000000000000000000000000
verify_expect "two signers" 1 "F_CERTS=$CERT $CERT"
# (build-tools 37 prints the signer another way.)
verify_expect "the RC, a new apksigner" 0 "F_SIGNER=V2 Signer:"
verify_expect "another signer, a new apksigner" 1 "F_SIGNER=V2 Signer:" F_CERTS=0000000000000000000000000000000000000000000000000000000000000000
verify_expect "two signers, a new apksigner" 1 "F_SIGNER=V2 Signer:" "F_CERTS=$CERT $CERT"
verify_expect "a second signer of another kind" 1 "F_SIGNER=V2 Signer:" "F_MORE=V3 Signer:"
verify_expect "no signer printed" 1 F_CERTS=
verify_expect "a bad signature" 1 F_SIGN_FAIL=1
printf 'other' > "$TMP/rc.apk"
verify_expect "other bytes" 1
unset AAPT2 APKSIGNER

if [ "$FAILS" -gt 0 ]; then echo "$FAILS failed"; exit 1; fi
echo "all passed"
