#!/usr/bin/env bash
# What a build.yml run does: the key=value lines for $GITHUB_OUTPUT (the plan job's "Plan" step runs
# `bash ci/plan-mode.sh | tee -a "$GITHUB_OUTPUT"`, in a clone with the tags fetched). Notices go to
# stderr. Environment: GITHUB_REF, GITHUB_EVENT_NAME, TEST_ONLY (weekly / manual "full"), FORCE_FULL.
#   test      weekly / manual "full": build and e2e only, nothing published
#   promote   main: the beta's release candidate (ci/promote-check.sh plan), or full (rebuild)
#   pipeline  push to develop, nothing but EXCLUDES / PIPELINE paths changed since the newest beta of
#             this version's line (ci/promote-check.sh no-app-change): build and e2e, nothing published,
#             no version tag used. Also prints prev_beta. A manual run, an error or no beta yet: full.
#   full      build, e2e, publish
# Fails (non-zero) when ci/version.sh does ("already released"), when ci/release-guard.sh says the
# commit is in a beta already, and when promote-check plan refuses (see there).
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
TEST_ONLY=${TEST_ONLY:-false}
PIPELINE_ONLY=false
PREV=""
V=""
if [ "$TEST_ONLY" != true ] && [ "${GITHUB_REF:-}" = refs/heads/develop ]; then
  V=$(bash "$HERE/version.sh" beta)
  # A re-run of a run whose commit is in a beta already (its own, or a newer commit's that took
  # over) stops here: no second beta of the same change.
  bash "$HERE/release-guard.sh" beta "$V"
  # Only EXCLUDES / PIPELINE files changed since the newest beta of this version's line: the same
  # app, so no beta. Any doubt (an error, no beta yet) publishes as before. A manual run publishes.
  if [ "${GITHUB_EVENT_NAME:-}" = push ] && PREV=$(bash "$HERE/promote-check.sh" no-app-change "$V" HEAD); then
    PIPELINE_ONLY=true
    echo "::notice::no app change since $PREV: tested, no beta" >&2
  fi
fi
if [ "$TEST_ONLY" = true ]; then
  echo "mode=test"; echo "version=0.0.0-dev"; echo 'kinds=["dev"]'; echo "e2e_full=true"
else
  echo "e2e_full=false"
  case "${GITHUB_REF:-}" in
    refs/heads/main) bash "$HERE/promote-check.sh" plan HEAD; echo 'kinds=["release"]' ;;
    refs/heads/develop)
      if [ "$PIPELINE_ONLY" = true ]; then echo "mode=pipeline"; echo "prev_beta=$PREV"; else echo "mode=full"; fi
      echo "version=$V"; echo 'kinds=["beta","rc"]' ;;
    *) echo "mode=full"; echo "version=0.0.0-dev"; echo 'kinds=["dev"]' ;;
  esac
fi
