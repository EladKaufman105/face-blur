#!/usr/bin/env bash
# Tests the "no app change, no beta" decision (ci/promote-check.sh no-app-change, run through
# ci/plan-mode.sh as build.yml's plan job does) and the promote check's rules, on throwaway git
# repos with tags: only EXCLUDES and PIPELINE files changed since the newest beta -> no beta
# (mode=pipeline); any other file -> a beta; the next beta number and release-guard are not
# affected by a skipped run. On main, PIPELINE-only differences may promote the beta's RC but never
# fall back to the full rebuild.
set -euo pipefail

CI="$(cd "$(dirname "$0")" && pwd)"
PC="$CI/promote-check.sh"
VS="$CI/version.sh"
RG="$CI/release-guard.sh"
PM="$CI/plan-mode.sh"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
FAILS=0

export GIT_AUTHOR_NAME=t GIT_AUTHOR_EMAIL=t@t GIT_COMMITTER_NAME=t GIT_COMMITTER_EMAIL=t@t
export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1

ok() { echo "ok   $*"; }
bad() { echo "FAIL $*"; FAILS=$((FAILS + 1)); }

# change <message> <file>...: one commit that touches the files.
change() {
  local msg=$1 f
  shift
  for f in "$@"; do mkdir -p "$(dirname "$f")"; echo "$msg" >> "$f"; done
  git add -A
  git commit -q -m "$msg"
}

# decide <what> <skip|build> [version]: the decision for HEAD ("skip": exit 0 and the tag printed).
decide() {
  local what=$1 want=$2 version=${3:-1.0.0-beta.2} got=build out
  if out=$(bash "$PC" no-app-change "$version" HEAD 2> "$TMP/err"); then got=skip; fi
  if [ "$got" = "$want" ]; then ok "$what: $got${out:+ ($out)}"; else bad "$what: $got, wanted $want ($(tr '\n' ' ' < "$TMP/err"))"; fi
}

# mode_of <what> <wanted mode> <ref> <event> [VAR=value ...]: plan-mode.sh's mode, and prev_beta
# for pipeline.
mode_of() {
  local what=$1 want=$2 ref=$3 event=$4 out mode
  shift 4
  out=$(env GITHUB_REF="$ref" GITHUB_EVENT_NAME="$event" "$@" bash "$PM" 2> "$TMP/err") || out="mode=(exit $?)"
  mode=$(printf '%s\n' "$out" | sed -n 's/^mode=//p')
  if [ "$mode" = "$want" ]; then ok "plan-mode, $what: $mode"; else bad "plan-mode, $what: $mode, wanted $want ($(tr '\n' ' ' < "$TMP/err"))"; fi
  # stdout goes straight into $GITHUB_OUTPUT: a line that isn't key=value fails the whole plan job
  # ("Invalid format", run 46385487791: release-guard's own "is in no beta yet").
  if grep -qvE '^[A-Za-z_][A-Za-z0-9_]*=' <<< "$out" && [ "$mode" != "(exit $?)" ]; then bad "plan-mode, $what: stdout has a line that isn't key=value: $(grep -vE '^[A-Za-z_][A-Za-z0-9_]*=' <<< "$out" | head -n 1)"; else ok "plan-mode, $what: stdout is only key=value lines"; fi
  LAST_OUT=$out
}
has() { if grep -qxF -- "$2" <<< "$1"; then ok "plan-mode: $2"; else bad "plan-mode: no $2 in: $1"; fi; }

# The history so far: an old v2.1.0-beta.58 tag (from before 1.0.0) on main, an app change and beta 1, then more.
git init -q -b main "$TMP/repo"
cd "$TMP/repo"
printf 'major=1\n' > version.properties
change "old main" app/Main.kt web/index.html
git tag v2.1.0-beta.58
decide "no beta yet" build 1.0.0-beta.1
change "app feature" app/Main.kt
git tag v1.0.0-beta.1
decide "HEAD is the beta" skip 1.0.0-beta.2

# #68's file set: the workflow, a new CI script, web files.
change "CI: release notes" .github/workflows/build.yml ci/release-notes.sh web/src/a.ts
decide "#68: build.yml, release-notes.sh, web" skip
mode_of "#68 pushed to develop" pipeline refs/heads/develop push
has "$LAST_OUT" prev_beta=v1.0.0-beta.1
has "$LAST_OUT" version=1.0.0-beta.2
has "$LAST_OUT" 'kinds=["beta","rc"]'
mode_of "#68, a manual run" full refs/heads/develop workflow_dispatch
mode_of "#68, the weekly run" test refs/heads/develop schedule TEST_ONLY=true
mode_of "#68 on another branch" full refs/heads/ci/x push
# Every PIPELINE and EXCLUDES path alone.
while read -r f; do
  change "touch $f" "$f"
  decide "only $f" skip
done < <(bash "$PC" pipeline; printf '%s\n' docs/parity.md .claude/agents/x.md web/src/b.ts models/m.json shared/perf/baseline.json shared/vectors/words/repair.json .github/actions/apt-install/action.yml)
# A skipped run took no version: the next beta is still number 2, and HEAD is in no beta.
if [ "$(bash "$VS" beta 2> /dev/null)" = 1.0.0-beta.2 ]; then ok "next beta is still 1.0.0-beta.2"; else bad "next beta number"; fi
# release-guard stops a commit a beta has (a re-run), and lets a skipped run's successor through.
if bash "$RG" beta 1.0.0-beta.2 HEAD > /dev/null 2>&1; then ok "release-guard: HEAD is in no beta"; else bad "release-guard stops the skipped run's commit"; fi
if bash "$RG" beta 1.0.0-beta.2 v1.0.0-beta.1 > /dev/null 2>&1; then bad "release-guard let a commit in a beta through"; else ok "release-guard: stops a commit that is in a beta"; fi
git checkout -q --detach v1.0.0-beta.1
mode_of "a re-run of the beta's own commit" '(exit 1)' refs/heads/develop push
git checkout -q -

# #63's file set: app code, shared data, a test, web-tests.sh, docs.
change "Bleep fix" app/src/main/java/VoiceDsp.kt shared/audio/bleep.json app/src/test/WordTimesTest.kt ci/web-tests.sh docs/parity.md
decide "#63: app and shared files" build
# Each kind of file that goes into the APK or its build, alone, after a pipeline-only change.
git reset -q --hard HEAD~1
for f in app/build.gradle.kts shared/detect/detect.json build.gradle.kts settings.gradle.kts gradle.properties gradle/wrapper/gradle-wrapper.properties version.properties \
  ci/fetch-opencv.sh ci/fetch-whisper.sh ci/fetch-bergamot.sh ci/fetch-tinyasr.sh ci/fetch-sherpa-onnx.sh ci/fetch-models.sh ci/version.sh ci/i18n_check.py ci/shared_gen.py ci/licences_check.py ci/e2e.sh ci/ccache.sh scripts/build_sfx.py ml/retina_up2.py \
  THIRD-PARTY-NOTICES.md .gitignore; do
  change "touch $f" "$f"
  decide "app file $f" build
  git reset -q --hard HEAD~1
done
# A mix: pipeline files and one app file.
change "mixed" .github/workflows/build.yml app/Main.kt
decide "pipeline and app files" build
git reset -q --hard HEAD~1

# A change made and undone since the beta leaves no difference.
change "app change" app/Main.kt
git revert --no-edit HEAD > /dev/null
decide "app change reverted" skip
git reset -q --hard HEAD~2

# The next app change after skipped runs: beta 2, and the notes start at beta 1.
change "app again" app/Main.kt
decide "next app change" build
mode_of "next app change" full refs/heads/develop push
V=$(bash "$VS" beta 2> /dev/null)
if [ "$V" = 1.0.0-beta.2 ]; then ok "next beta: $V"; else bad "next beta: $V"; fi
git tag "v$V"
prev=$(git tag --merged HEAD --no-contains HEAD --list 'v*-beta.*' --sort=-creatordate | head -n1)
if [ "$prev" = v1.0.0-beta.1 ]; then ok "notes since $prev"; else bad "notes since $prev"; fi
# release-notes.sh lists the skipped pipeline commit and the app commit, from beta 1.
git tag -d "v$V" > /dev/null
change "CI: pipeline PR (#70)" .github/workflows/pr.yml
change "Editor: app PR (#71)" app/Editor.kt
notes=$(bash "$CI/release-notes.sh" beta)
if grep -q "since v1.0.0-beta.1" <<< "$notes" && grep -q "pipeline PR" <<< "$notes" && grep -q "app PR" <<< "$notes"; then ok "release notes cover the skipped run"; else bad "release notes: $notes"; fi

# A new version line: the first beta of 1.1.0 differs in versionName, so it is never skipped.
git tag v1.0.0
decide "first beta of a new line" build 1.1.0-beta.1
git tag v1.1.0-beta.1
change "CI: only" ci/verify-rc.sh
decide "second beta of the line, CI only" skip 1.1.0-beta.2

# main: promote ignores PIPELINE too. A beta tested on develop, then CI files change, then a
# release: main's tree is the beta's outside EXCLUDES and PIPELINE.
git init -q -b develop "$TMP/promo"
cd "$TMP/promo"
printf 'major=1\n' > version.properties
change "old main" app/Main.kt
git tag v2.1.0-beta.58
change "app feature" app/Main.kt web/a.ts
git tag v1.0.0-beta.1
BETA_SHA=$(git rev-parse HEAD)

# A fake GitHub API where beta 1's run passed and its RC exists (see test_version.sh).
API="$TMP/api"
SHA_RC=$(printf 'rc' | sha256sum | cut -d' ' -f1)
fake() { mkdir -p "$API"; printf '%s\n' "$2" > "$API/$(printf '%s' "$1" | tr '/?&=' '____').json"; }
good_api() {
  rm -rf "$API"
  fake repos/o/r/releases/tags/v1.0.0-beta.1 "{\"prerelease\": true, \"draft\": false, \"body\": \"Beta\\r\\n\\r\\nrc-run: 555\\r\\nrc-sha256: $SHA_RC\"}"
  fake repos/o/r/actions/runs/555 "{\"path\": \".github/workflows/build.yml\", \"event\": \"push\", \"head_branch\": \"develop\", \"head_sha\": \"$BETA_SHA\", \"status\": \"completed\", \"conclusion\": \"success\", \"head_repository\": {\"full_name\": \"o/r\"}, \"run_number\": 200}"
  fake 'repos/o/r/actions/runs/555/jobs?per_page=100' '{"jobs": [{"name": "e2e (shard 1)", "conclusion": "success"}, {"name": "publish", "conclusion": "success"}]}'
  fake 'repos/o/r/actions/runs/555/artifacts?name=release-candidate' '{"artifacts": [{"name": "release-candidate", "expired": false}]}'
  fake repos/o/r/releases/latest '{"body": "ONIT 2.0, build 128. APK"}'
}
# plan_is <what> <promote|full|refused> [VAR=value ...]: promote-check plan HEAD. refused: exit 1
# with the "make a new beta first" message.
plan_is() {
  local what=$1 want=$2 got out
  shift 2
  if out=$(env PROMOTE_FAKE_API="$API" GITHUB_REPOSITORY=o/r "$@" bash "$PC" plan HEAD 2> "$TMP/err"); then
    got=$(printf '%s\n' "$out" | sed -n 's/^mode=//p')
  elif grep -q "make a new beta first" "$TMP/err" && grep -q "run Build on develop manually" "$TMP/err"; then got=refused
  else got="error: $(tr '\n' ' ' < "$TMP/err")"; fi
  if [ "$got" = "$want" ]; then ok "main plan, $what: $got"; else bad "main plan, $what: $got, wanted $want"; fi
  LAST_OUT=$out
}

# main's tree is the beta's: promote, or the full rebuild when it can't (no pipeline files differ).
good_api
plan_is "the beta's own tree" promote
if grep -qx pipeline_changed=true <<< "$LAST_OUT"; then bad "pipeline_changed set for the beta's own tree"; else ok "main plan: no pipeline_changed"; fi
rm -rf "$API"
plan_is "the beta's own tree, RC can't be checked" full
good_api
plan_is "the beta's own tree, force_full" full FORCE_FULL=true

# Docs and other CI-only files change (and a web file): the release check notes them, promote works,
# but they don't block a rebuild: an expired RC or force_full gives the full path.
change "docs and CI-only" CLAUDE.md README.md CONTRIBUTING.md .github/workflows/pr.yml ci/release-notes.sh ci/promote-check.sh ci/test_pipeline_only.sh web/b.ts docs/x.md
if out=$(bash "$PC" HEAD 2> "$TMP/err"); then ok "release check: exit 0 when only PIPELINE files differ"; else bad "release check: $out $(cat "$TMP/err")"; fi
if grep -q "pipeline-only changes since v1.0.0-beta.1 (the release promotes the beta's APK" "$TMP/err" && grep -q "README.md" "$TMP/err" && ! grep -q "web/b.ts" "$TMP/err"; then
  ok "release check: prints the pipeline files as a note"; else bad "release check note: $(cat "$TMP/err")"; fi
good_api
plan_is "docs-only diff, RC fine" promote
if grep -qx pipeline_changed=true <<< "$LAST_OUT"; then bad "pipeline_changed set for a docs-only diff"; else ok "main plan: docs-only diff has no pipeline_changed"; fi
fake 'repos/o/r/actions/runs/555/artifacts?name=release-candidate' '{"artifacts": [{"name": "release-candidate", "expired": true}]}'
plan_is "docs-only diff, RC expired" full
good_api
plan_is "docs-only diff, force_full" full FORCE_FULL=true
rm -rf "$API"
plan_is "docs-only diff, no API answers" full

# Then build.yml changes: how a rebuild comes out. Promote only, never a rebuild.
change "build.yml" .github/workflows/build.yml
good_api
plan_is "build.yml differs, RC fine" promote
if grep -qx pipeline_changed=true <<< "$LAST_OUT"; then ok "main plan: pipeline_changed=true"; else bad "main plan: no pipeline_changed in: $LAST_OUT"; fi
plan_is "build.yml differs, force_full" refused FORCE_FULL=true
rm -rf "$API"
plan_is "build.yml differs, no API answers" refused
good_api
fake 'repos/o/r/actions/runs/555/artifacts?name=release-candidate' '{"artifacts": [{"name": "release-candidate", "expired": true}]}'
plan_is "build.yml differs, RC expired" refused
good_api
fake 'repos/o/r/actions/runs/555/jobs?per_page=100' '{"jobs": [{"name": "e2e (shard 1)", "conclusion": "failure"}, {"name": "publish", "conclusion": "success"}]}'
plan_is "build.yml differs, an e2e shard failed" refused
good_api

# An app change after the beta: not the beta's tree, a genuine full rebuild (also with PIPELINE files changed).
change "app fix" app/Main.kt
if bash "$PC" HEAD > "$TMP/err" 2>&1; then bad "release check: an app change after the beta is still its tree"; else ok "release check: an app change after the beta is not its tree"; fi
# The note comes after the app file list.
if grep -q "pipeline files also changed since v1.0.0-beta.1" "$TMP/err" && grep -q "app/Main.kt" "$TMP/err"; then ok "release check: the pipeline note comes with the app files"; else bad "release check, app files: $(cat "$TMP/err")"; fi
plan_is "an app change" full
plan_is "an app change, force_full" full FORCE_FULL=true
# plan-mode on main passes the refusal on, with its exit code.
git checkout -q -B main HEAD~1
good_api
export PROMOTE_FAKE_API="$API" GITHUB_REPOSITORY=o/r
mode_of "main, pipeline files differ" promote refs/heads/main push
has "$LAST_OUT" pipeline_changed=true
mode_of "main, build.yml differs, force_full" '(exit 1)' refs/heads/main push FORCE_FULL=true
unset PROMOTE_FAKE_API GITHUB_REPOSITORY

# The numbering started over (version.properties first=0.9.0): the old tags don't count, and the
# first beta of 0.9.0 is never skipped, even when only pipeline files changed since an old beta.
git init -q -b develop "$TMP/restart"
cd "$TMP/restart"
printf 'major=1\n' > version.properties
change "old" app/Main.kt
git tag v1.4.0; git tag v1.5.0-beta.1; git tag v2.1.0-beta.58
printf 'major=0\nfirst=0.9.0\n' > version.properties
change "versions go back" app/Main.kt
decide "restart: no beta of 0.9.0 yet" build 0.9.0-beta.1
mode_of "restart: the first 0.9.0 beta" full refs/heads/develop push
has "$LAST_OUT" version=0.9.0-beta.1
git tag v0.9.0-beta.1
change "docs only" README.md
mode_of "restart: pipeline files only after it" pipeline refs/heads/develop push
has "$LAST_OUT" prev_beta=v0.9.0-beta.1
has "$LAST_OUT" version=0.9.0-beta.2

if [ "$FAILS" -gt 0 ]; then echo "$FAILS failed"; exit 1; fi
echo "all passed"
