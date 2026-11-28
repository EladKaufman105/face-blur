#!/usr/bin/env bash
# Tests the "no app change, no beta" decision (ci/promote-check.sh no-app-change, which build.yml's
# plan job runs on develop) and the promote check's tree rule, on throwaway git repos with tags:
# only EXCLUDES and PIPELINE files changed since the newest beta -> no beta (mode=pipeline); any
# other file -> a beta; the next beta number and release-guard are not affected by a skipped run.
set -euo pipefail

CI="$(cd "$(dirname "$0")" && pwd)"
PC="$CI/promote-check.sh"
VS="$CI/version.sh"
RG="$CI/release-guard.sh"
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
  local what=$1 want=$2 version=${3:-2.1.0-beta.2} got=build out
  if out=$(bash "$PC" no-app-change "$version" HEAD 2> "$TMP/err"); then got=skip; fi
  if [ "$got" = "$want" ]; then ok "$what: $got${out:+ ($out)}"; else bad "$what: $got, wanted $want ($(tr '\n' ' ' < "$TMP/err"))"; fi
}

# The history so far: v2.0.0 on main, an app change and beta 1, then more.
git init -q -b main "$TMP/repo"
cd "$TMP/repo"
printf 'major=2\n' > version.properties
change "old main" app/Main.kt web/index.html
git tag v2.0.0
decide "no beta yet" build 2.1.0-beta.1
change "app feature" app/Main.kt
git tag v2.1.0-beta.1
decide "HEAD is the beta" skip 2.1.0-beta.2

# #68's file set: the workflow, a new CI script, web files.
change "CI: release notes" .github/workflows/build.yml ci/release-notes.sh web/src/a.ts
decide "#68: build.yml, release-notes.sh, web" skip
# Every PIPELINE and EXCLUDES path alone.
while read -r f; do
  change "touch $f" "$f"
  decide "only $f" skip
done < <(bash "$PC" pipeline; printf '%s\n' docs/parity.md .claude/agents/x.md web/src/b.ts models/m.json shared/perf/baseline.json shared/vectors/words/repair.json .github/actions/apt-install/action.yml)
# A skipped run took no version: the next beta is still number 2, and HEAD is in no beta.
[ "$(bash "$VS" beta 2> /dev/null)" = 2.1.0-beta.2 ] && ok "next beta is still 2.1.0-beta.2" || bad "next beta number"
bash "$RG" beta 2.1.0-beta.2 HEAD > /dev/null 2>&1 && ok "release-guard: HEAD is in no beta" || bad "release-guard stops a skipped run's successor"

# #63's file set: app code, shared data, a test, web-tests.sh, docs.
change "Bleep fix" app/src/main/java/VoiceDsp.kt shared/audio/bleep.json app/src/test/WordTimesTest.kt ci/web-tests.sh docs/parity.md
decide "#63: app and shared files" build
# Each kind of file that goes into the APK or its build, alone, after a pipeline-only change.
git reset -q --hard HEAD~1
for f in app/build.gradle.kts shared/detect/detect.json build.gradle.kts settings.gradle.kts gradle.properties gradle/wrapper/gradle-wrapper.properties version.properties \
  ci/fetch-opencv.sh ci/fetch-whisper.sh ci/fetch-models.sh ci/version.sh ci/i18n_check.py ci/shared_gen.py ci/licences_check.py ci/e2e.sh ci/ccache.sh scripts/build_sfx.py ml/retina_up2.py \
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
V=$(bash "$VS" beta 2> /dev/null)
[ "$V" = 2.1.0-beta.2 ] && ok "next beta: $V" || bad "next beta: $V"
git tag "v$V"
prev=$(git tag --merged HEAD --no-contains HEAD --list 'v*-beta.*' --sort=-creatordate | head -n1)
[ "$prev" = v2.1.0-beta.1 ] && ok "notes since $prev" || bad "notes since $prev"
# release-notes.sh lists the skipped pipeline commit and the app commit, from beta 1.
git tag -d "v$V" > /dev/null
change "CI: pipeline PR (#70)" .github/workflows/pr.yml
change "Editor: app PR (#71)" app/Editor.kt
notes=$(bash "$CI/release-notes.sh" beta)
grep -q "since v2.1.0-beta.1" <<< "$notes" && grep -q "pipeline PR" <<< "$notes" && grep -q "app PR" <<< "$notes" && ok "release notes cover the skipped run" || bad "release notes: $notes"

# A new version line: the first beta of 2.2.0 differs in versionName, so it is never skipped.
git tag v2.1.0
decide "first beta of a new line" build 2.2.0-beta.1
git tag v2.2.0-beta.1
change "CI: only" ci/verify-rc.sh
decide "second beta of the line, CI only" skip 2.2.0-beta.2

# main: promote ignores PIPELINE too. A beta tested on develop, then CI files change, then a
# release: main's tree is the beta's outside EXCLUDES and PIPELINE.
git init -q -b develop "$TMP/promo"
cd "$TMP/promo"
printf 'major=2\n' > version.properties
change "old main" app/Main.kt
git tag v2.0.0
change "app feature" app/Main.kt web/a.ts
git tag v2.1.0-beta.1
change "CI only" .github/workflows/build.yml ci/promote-check.sh CLAUDE.md README.md ci/test_pipeline_only.sh web/b.ts docs/x.md
if out=$(bash "$PC" HEAD 2> "$TMP/err"); then ok "promote: pipeline-only change after the beta is the beta's tree"; else bad "promote: $out $(cat "$TMP/err")"; fi
reason=$(bash "$PC" plan HEAD 2> /dev/null | sed -n 's/^reason=//p')
case "$reason" in *"tree isn't a beta's"*) bad "promote plan: $reason" ;; *) ok "promote plan: not rejected for the tree (${reason:-promote})" ;; esac
change "app fix" app/Main.kt
if bash "$PC" HEAD > /dev/null 2>&1; then bad "promote: an app change after the beta is still its tree"; else ok "promote: an app change after the beta takes the full path"; fi

if [ "$FAILS" -gt 0 ]; then echo "$FAILS failed"; exit 1; fi
echo "all passed"
