# ONIT: rules for AI agents

ONIT is an Android video editor (blurs faces, subtitles, voice) with a browser version in `web/`. Read README.md for what it does. The app UI is Hebrew + English. Humans: see CONTRIBUTING.md.

## Branches

- `main`: releases only. A merge publishes a public GitHub release (APK): the release candidate of the tested beta when `main`'s tree is that beta's ("promote", a few minutes), else once the emulator e2e passes. The web app from `main` is at https://eladkaufman105.github.io/face-blur/.
- `develop`: integration branch and the default branch. A merge publishes a beta pre-release of "ONIT Beta" (separate app id, installs beside ONIT) once the emulator e2e passes. Merges that change only paths in `EXCLUDES` of `ci/promote-check.sh` (`web/`, `models/`, `shared/perf/`, `shared/vectors/`, `ci/perf_check.py`, `ci/make_bench_vectors.py`, `docs/`, `ios/` and the iOS workflow (`ios.yml`), the Google Play bundle's `play.yml`, `ci/check-aab.sh`, `ci/play-version.sh` and their tests, `.claude/`, the PR template, `parity-hint.yml`, the conflict alert, the ruleset files and the web app's CI files) make no beta. No beta either when everything that changed since the newest beta of the same version line is in `EXCLUDES` or in `PIPELINE` (the second list in `ci/promote-check.sh`, files that change how CI runs, not the APK: `build.yml`, `pr.yml`, `pr-guard.yml`, `ci/promote-check.sh`, `ci/plan-mode.sh`, `ci/release-guard.sh`, `ci/release-notes.sh`, `ci/verify-rc.sh`, `ci/test_version.sh`, `ci/test_pipeline_only.sh`, `ci/gradle-annotate.sh`, `ci/print-shots.py`, `CLAUDE.md`, `CONTRIBUTING.md`, `README.md`). `build.yml` still runs then, in `mode=pipeline`: it tests the build and the e2e, but does not publish or promote anything, uses no version, and keeps its APKs one day under `pipeline-only-*` names. Notice: "no app change since <tag>: tested, no beta". Pipeline mode does not run the `publish` or `promote` jobs, so a change that breaks them shows only at the next real beta or release. Manual runs and the first beta of a version line always publish. The next beta takes the next number and its notes list everything since the previous beta. Merges that change web files run the web tests, then deploy the beta web app. The web app from `develop` is the beta web app, at https://eladkaufman105.github.io/face-blur/beta/.
- Never push, force-push, rebase or delete `main` or `develop`. Repository rulesets enforce this. Do not try to work around them.
- `labs` is retired. Do not push to it. It is kept as history.
- `hotfix/<name>`: branch from `main`, PR into `main`. Then bring the fix back: branch `hotfix-back/<name>` from `origin/main`, merge `origin/develop` into it (resolve conflicts there), and open a PR into `develop`, merged with a merge commit (it keeps `main`'s history, which versioning reads). Never open a PR from `main` itself into `develop`: `develop` requires PRs to be up to date, which `main` can't be.

## Starting work

- Feature work: branch from `origin/develop`. Open the PR into `develop`.
- Humans name branches `feature/<short-name>` or `fix/<short-name>`.
- Cloud sessions keep the branch name the session assigns (for example `ccr-...`). The branch must still be based on `origin/develop`.
- Before the first commit run `git fetch origin develop`. If the branch is not based on it, rebase or recreate the branch on `origin/develop`.
- A cloud session whose branch was deleted after its PR merged recreates the branch from `origin/develop` before new work (pushing recreates it on GitHub).
- Commit messages: one short plain sentence about the user-visible effect. Optional area prefix, like `Editor: ...` or `Web: ...`.

## Pull requests

- Every change reaches `develop` or `main` through a PR. No human approval is required.
- A PR into `develop` must be up to date with `develop` before it merges (ruleset), so nothing merges untested against the latest `develop`. When one is behind or conflicts, merge `origin/develop` into its branch, resolve, and push; the checks run again. Auto-merge, when the user enables it on a PR, then merges it once green.
- `conflict-alert.yml` comments on open PRs into `develop` that conflict with it or are behind it after each merge.
- With the repository setting "Automatically delete head branches" on, a feature branch is deleted when its PR is merged (restore it from the PR page). `main` and `develop` are never deleted (default branch and rulesets), nor are the data branches (rulesets). Side-workflow and old CI branches are never PR heads, so merges don't touch them.
- Required checks (`.github/workflows/pr-guard.yml` runs `source-branch`; `.github/workflows/pr.yml` runs the builds):
  - `source-branch`: PRs into `main` must come from `develop` or `hotfix/*`.
  - `android-build`: i18n check, debug APK build, the instrumented tests compile, JVM unit tests. On a release PR it skips the build when the merged tree is a tested beta's (`ci/promote-check.sh`).
  - `web-build`: web build and the Chromium tests. On a release PR it skips the tests when `web.yml` already tested the same web files on `develop`.
- The Android emulator e2e runs after merge (`build.yml`): the instrumented tests in 4 parallel emulator shards, plus the release build's self-test. It gates the beta, and the release when it isn't promoted. Tests marked `@Weekly` and the full EndToEndTest clip set run only in the weekly run (Sunday) and in manual runs with `full`, which publish nothing. The arm64 APKs are built in parallel with it and published only when every shard passed.
- On `develop`, `build.yml` also builds the release candidate (RC): the next release's APK (app id `com.elad.faceblur`, the beta's version without `-beta.N`), kept 90 days as the run's artifact `release-candidate`. The beta's release body names it (`rc-run`, `rc-sha256`).
- The promote path: on a push to `main`, `build.yml`'s `plan` job runs `ci/promote-check.sh plan`. If `main` differs from the newest beta of the release version only in `EXCLUDES` and `PIPELINE`, that beta's run passed, its RC exists and its versionCode is above the latest release's, `ci/verify-rc.sh` checks the RC (app id, version, versionCode, signing certificate, sha256) and `promote` releases it, with no build and no emulator. Any miss runs the full path (build, e2e, publish), except when `REBUILD` files (`build.yml`; docs and other `PIPELINE` files don't count) differ from the beta's: then the release may only promote the beta's RC, and if that can't be done (or `force_full` is set) `plan` fails with "pipeline files changed since <beta> and its RC can't be promoted: make a new beta first (run Build on develop manually) and release that", because `build.yml` decides how release APKs are built and no beta tested the new one. Hotfixes always take the full path. A beta older than 90 days has no RC left: full path.
- `EXCLUDES` in `ci/promote-check.sh` and `build.yml`'s `paths-ignore` are one list in two places. `pr.yml` fails if they differ. `PIPELINE` in the same script is a second list (`REBUILD`, a subset: `build.yml`, which decides how a rebuild comes out), not in `paths-ignore`: `promote-check lint` fails if it overlaps `EXCLUDES`, has a path matching no file, or matches a file under `app/`, `shared/` (not `perf`, `vectors`), a gradle file, `version.properties`, `ci/fetch-*`, `ci/version.sh`, `ci/e2e.sh`, `ci/ccache.sh`, `ci/i18n_check.py`, `ci/shared_gen.py`, `ci/licences_check.py`, `scripts/`, `ml/`, `THIRD-PARTY-NOTICES.md` or `.gitignore`. `pr.yml` runs `ci/test_version.sh` and `ci/test_pipeline_only.sh` when `ci/` or workflows change. Add a path to `PIPELINE` only when it cannot change the APK's bytes or the app's behaviour; when unsure, leave it out (a beta too many is better than a release that differs from its beta). `ci/test_pipeline_only.sh` tests the no-beta decision.
- `pr.yml` runs the Android debug build only when Android files, `ci/` or workflows change, and the web build and Chromium tests (parallel shards, one per numbered case of `ci/web-tests.sh`) only when `web/`, the models in `models/`, the assets the web app copies from `app/src/main/assets`, or workflows change. `android-build` and `web-build` always report; they pass when their work was skipped. A push to `develop` that changes web files (`web/`, `models/`, the assets it copies from `app/src/main/assets`, `web.yml`, `web-tests.yml`, `ci/web-tests.sh`, `ci/web_i18n_check.py`, `ci/publish-pages.sh`, `ci/pages-build.sh` or `.github/actions/`) runs the web tests on the merged tree, then deploys the beta web app. Such a push to `main` deploys the release web app without tests. Neither touches the other. A manual run of `web.yml` runs every web test (the full versions too, `FULL=1`) on the branch it's started from, then deploys the release (always built from `main`), the beta (always built from `develop`) or both; the weekly run only tests. The subtitles test (Whisper, a 2.2 GB download) runs on a PR into `develop` only when subtitle code changes, and weekly and on manual runs of `web.yml` (not on `develop` pushes or release PRs).
- Every user-visible string needs its English text. `ci/i18n_check.py` checks this.
- Fill in `.github/pull_request_template.md`.

## Review loop (PRs into develop, and hotfix PRs into main)

1. Wait for the checks to be green.
2. Spawn a reviewer sub-agent: model Opus, effort high, fresh context. Give it the PR's goal and the diff (or the branch name). Do not give it your reasoning or conclusions.
3. The reviewer tags each finding `blocking` or `nit`. A finding is blocking only when it is a real bug, crash, data loss, security or privacy issue, broken build or CI, or broken release or versioning. Everything else is a nit. A privacy issue (a face left unblurred, a bleeped word that can leak, a privacy alert out of view) is always blocking.
4. Fix each blocking finding, or reject it with a stated reason. The next round judges the rejection.
5. Run at most 3 rounds. Only rounds with blocking findings count.
6. Nits are not fixed before merging: they go into `docs/followups.md` (see step 8).
7. If blocking findings remain after round 3, do not merge:
   - Convert the PR to draft.
   - Add the label `needs-human`.
   - Post a PR comment listing each unresolved finding with the reviewer's view and your view.
   - Tell the user.
8. When a round has no blocking findings and checks are green, merge into `develop`; a hotfix PR into `main` still waits for the owner's clear yes, see Release. Add the nits to `docs/followups.md` in the same PR (or in a follow-up PR into `develop`), instead of fixing them. A docs commit added after the final round waits for green checks again. Deferred items are fixed in dedicated cleanup PRs that also delete the fixed lines. You may merge into `develop` yourself. Use squash merge, except a `hotfix-back/*` PR (hotfix merge-back): merge commit.

## Parity

- The app (`app/`) and the web app (`web/`) offer the same features. `docs/parity.md` tracks the differences and the accepted exceptions.
- Every PR that changes user-facing behaviour on one platform either includes the same change on the other, or links a follow-up parity PR or issue and updates `docs/parity.md` (status `gap-web` or `gap-app`). Exceptions: a difference listed under "Accepted exceptions" in `docs/parity.md`, or a PR that ticks `platform-only` in the template.
- Use the `parity` agent (`.claude/agents/parity.md`) to port. Its PRs start with `Parity:`. The agent stops when the PR is open and its checks are green: the calling session runs the review loop and merges.
- Privacy behaviour must be identical or stricter on both platforms. Never weaken a gate to match the other one.
- Releases (develop -> main) list the open `gap-*` rows in the release notes.

## Release (develop -> main)

- Open a PR from `develop` into `main`. Skip the code-review loop. Each change was reviewed on its way into `develop`, and the user tests the beta on a device.
- Check that PR checks are green.
- Check that the release is the beta the user tested: run `git fetch origin --tags` and `bash ci/promote-check.sh origin/develop`. It must exit 0 and print no files: nothing outside `EXCLUDES` and `PIPELINE` changed on `develop` since the newest beta (pipeline-only changes make no beta, and don't stop a release). If `PIPELINE` files differ, it still exits 0 but prints a note on stderr, "pipeline-only changes since <beta> (the release promotes the beta's APK, it is not rebuilt; these files are not in it): ...". Tell the user that note and the files before asking "Release X.Y.Z?": the release is the beta's APK, so the changes to those files are not in the APK, and if the promote can't run, the release fails (it never rebuilds) until a new beta is made (run Build on develop manually).
- If it prints files, warn the user. Let them choose: wait for the next beta and test it, or release anyway (then `main` takes the full path, about 20 minutes). If that next beta never came because its e2e failed, fix that first with a normal PR into `develop`.
- After the merge, check the `build.yml` run on `main`: the `plan` job's summary says promote or full path, and why.
- Write release notes in the PR body: the PRs merged into `develop` since the last release, and the open `gap-*` rows of `docs/parity.md`.
- Check that the last weekly `build.yml` and `web.yml` runs on `develop` are green (they run every test, including the `@Weekly` ones and all clips). If one is red, tell the user before asking.
- Ask the user "Release X.Y.Z?". Merge only after a clear yes. Same for hotfix PRs into `main`.
- Merge PRs into `main` with a merge commit. Never squash or rebase. Versioning reads the beta tags from the history of `main`.

## When CI fails

- A release refused with "pipeline files changed since <beta> and its RC can't be promoted": make a new beta first. Run "Build" on `develop` by hand (Actions, Run workflow) with "full" unticked (ticked is a test-only run that publishes nothing), test that beta, then release it.

- e2e fails after a merge into `develop`: no beta. Fix it with a normal PR into `develop`.
- e2e fails after a merge into `main`: no release. Fix it with a `hotfix/*` PR.
- The weekly full e2e (Sunday, `build.yml`) fails: nothing is published. Fix it with a normal PR into `develop`.
- `promote` fails before the release exists: re-run the `build.yml` run, or start `build.yml` on `main` by hand with `force_full` for the full path.
- A release or beta exists but has no APK (upload failed): tell the user. Re-running the whole workflow fails on purpose ("already released"). Do not re-run only the `publish` or `promote` job (it would skip that check); the owner fixes it by hand.
- Until the first release brings the new `web.yml` to `main`, a hotfix into `main` that changes web files runs `main`'s old web workflow (GitHub Actions Pages deploy), which may fail or briefly replace the site: afterwards run "Web app" on `develop` with channel `both`.
- If you change a PR's base branch, push a new commit so the builds run again.
- Never put `[skip ci]` in a commit message or merge title. In a PR it stops the required checks; in a merge into `develop` or `main` it stops the beta or release.

## Versioning

CI computes SemVer from git tags in `ci/version.sh`. Nobody types version numbers.

- Merge into `develop`: pre-release `vX.Y.Z-beta.N` ("ONIT Beta <version>").
- Merge `develop` -> `main`: release `vX.Y.Z`, a minor bump. The first one is 0.9.0, then 0.10.0. Its version is the newest beta's without `-beta.N` (`ci/test_version.sh` tests this), so the beta's RC can be released as it is.
- Hotfix into `main`: patch bump (for example 0.9.1).
- Major bump: a PR into `develop` that raises `major=` in `version.properties`. Only when the user asks. 1.0.0 is kept for the stable public release.
- The numbering started over in January 2027 (`first=0.9.0` in `version.properties`): a `v*` tag counts only if its commit has that same line, so the earlier releases (up to v1.4.0) and all earlier betas count for nothing. Their tags and releases stay. So `major=1` fails on purpose ("version 1.0.0 is taken") until the owner decides what to do with the old `v1.x` releases and tags. Until the first 0.9.0 release, `main` still has the old numbering: a hotfix into it would be released as 1.4.1.
- Never create, move or delete `v*` tags by hand.
- Never hard-code `versionName` or `versionCode` in `app/build.gradle.kts`. Android `versionCode` is the run number of the `build.yml` run that built the APK (for a promoted release, the `develop` run that built its RC).
- Older releases use legacy tags `build-N` (releases) and `test-N` (labs builds). Leave them.

## Other branches

- Side workflow branches are not merged into `develop`. Pushing to one runs its own workflow:
  - `opencv-src` builds `opencv-min2`.
  - `ml-src` builds `ml-models`.
  - `sfx-src` builds `sfx-fs`.
  - `bench` runs the ARM benchmark. It only writes a log.
- Data branches are downloaded at runtime by the shipped app or by CI: `gpu-model`, `speaker-model`, `face-model`, `ml-models`, `test-media`, `sfx-fs` (source of the bundled sounds, see `scripts/build_sfx.py`), `opencv-min2` (SHA-pinned in `ci/fetch-opencv.sh`). The app's models are pinned by commit (or a `models-*` release asset) in `app/src/main/assets/model-registry.json`, with size and sha256. Never delete, rebase or force-push them by hand, nor delete a `models-*` release asset. Installed apps would break.
- `gh-pages` is the web site (GitHub Pages serves it): the release web app at its root, the beta under `beta/`. Only CI writes it (`ci/publish-pages.sh`, one force-pushed commit), and it is the only branch CI writes. Never edit, push or delete it by hand.
- Apart from `gh-pages`, CI no longer writes branches. Its outputs are workflow artifacts (e2e results and screenshots, web test results, build logs on failure; kept 14 days). The old output branches `ci-results`, `ci-results-develop`, `ci-results-labs`, `ci-log`, `model-check` are kept but no longer written. Also kept: `opencv-min`. Do not write to them.

## Build

- Android: `bash ci/fetch-whisper.sh && bash ci/fetch-opencv.sh && ./gradlew assembleDebug`
- Web: `cd web && npm ci && npm run build`. Needs python3 with `onnx`, `numpy` and `onnxconverter-common`.
- Instrumented tests and the release self-test need the models: run `bash ci/fetch-models.sh` first (it puts them in `app/src/androidTest/assets/models`).
- Models are not in the APK. The app downloads them on demand (first-launch sheet, a feature's card, Settings > Models), as `model-registry.json` lists them. The ONNX models the web app shares are in `models/`. A model update takes two PRs: one changes the file (in `models/`, a data branch, or a new `models-N` release through `models.yml`), the next updates its URL pin, size, sha256 and the pack's `version` in the registry. Face blur never runs without its whole pack. The multilingual Whisper is `unpinned` (size check only) until `models.yml` mirrors it.
- Run the i18n check before pushing: `python3 ci/i18n_check.py`.
- Screenshots without a device: a Robolectric + Roborazzi test that saves PNGs to `app/build/shots/` gets them printed small in the `android` job's log on a PR. Read them with `gh api repos/<owner>/<repo>/actions/jobs/<job id>/logs | python3 ci/print-shots.py --decode <folder>`.
- The NDK version is pinned in `app/build.gradle.kts` (the default NDK of GitHub's ubuntu-24.04 runner image), so a beta and its release compile with the same one. Change it on purpose.
- After changing `ci/version.sh`, `ci/promote-check.sh` or `ci/verify-rc.sh`, run `bash ci/test_version.sh`.

## Google Play

- Play gets an Android App Bundle signed with an upload key that is only in the GitHub Actions secrets `PLAY_UPLOAD_KEYSTORE_BASE64` and `PLAY_UPLOAD_KEYSTORE_PASSWORD` (alias `upload`, one password for store and key). The key in the repository is public: never sign anything for Play with it.
- Make it with the workflow "Google Play bundle" (`.github/workflows/play.yml`, run by hand): input `tag` is a release or beta tag, empty for the newest release. versionName comes from the tag. versionCode is `ci/play-version.sh` (tested by `ci/test_play_version.sh`): the build number in the release's first line times 10 for a beta, times 10 plus 1 for a release, so a release promoted from a beta can be uploaded after that beta. Upload each new bundle; never promote a `-beta.N` build to production. The result is the artifact `ONIT-<version>-play.aab`; nothing is uploaded to Play. Tags older than this build are refused.
- The build is `-Pplay=true` (`app/build.gradle.kts`), which needs `-PversionName`, `-PversionCode`, `PLAY_UPLOAD_KEYSTORE` (a file) and `PLAY_UPLOAD_KEYSTORE_PASSWORD`. It has no language splits. Without `-Pplay=true` nothing changes.
- The app id on Play is `com.eladkaufman.onit` (`playApplicationId` in `app/build.gradle.kts`, checked by `ci/check-aab.sh`), permanent. GitHub releases stay `com.elad.faceblur`, betas `com.elad.faceblur.labs`, and keep the old key. The Play app installs beside them; projects, templates, settings and models don't move between them by themselves, and there is no project export or import. Never make anything depend on the literal id.
- `ci/check-aab.sh` checks the bundle (its refusals: `ci/test_check_aab.sh`). A new permission fails it: add it there and to `docs/google-play.md`. PRs that change `play.yml`, the two scripts, `app/build.gradle.kts` or the app's manifest build a bundle with a throwaway key and run the checks.
- The owner's guide, with the Play Console answers, is `docs/google-play.md`.

## iOS app

- `ios/` is the native iPhone/iPad app (SwiftUI, XcodeGen `ios/project.yml`). Every feature group is in `ios/ONIT/Features/<Feature>` (Faces, Cut, Picture, Subs, Sound, Templates, Batch; each has a README that lists what is ported and what is not). Build order: `bash ios/scripts/fetch-whisper.sh` (whisper.cpp v1.9.5 as an XCFramework), then `python3 ios/scripts/convert_models.py` (the models in `models/` and the speaker model, fetched from the `speaker-model` data branch by pinned commit and sha256, to Core ML), then `xcodegen`. See `ios/README.md`, `ios/ARCHITECTURE.md`, `ios/ENGINE.md` and the iOS section of `docs/parity.md`.
- Its workflow is `.github/workflows/ios.yml` (macOS runner): unit and end-to-end tests in the simulator, and an unsigned `.ipa` artifact. Nothing is published, and nothing of it goes into the APK (`ios/**` and `ios.yml` are in `EXCLUDES`).
- Detection constants come from `shared/detect/detect.json` through `ios/scripts/gen_shared.py` (CI checks the generated file). The pure logic of each feature is tested against the web's output, with fixtures written by `ios/scripts/make_fixtures*.mjs` (tracker, fusion, sensitivity: `make_fixtures.mjs`; rerun, reid: `_faces`; cutmap, silence, camera: `_cut`; camera, seg, watermark, safezone: `_picture`; voice, cleanup, sfx, bleep: `_sound`; subtitles, resample, speakers, translate: `_subs*`; template: `_template`). After changing the matching `web/src/lib` file, regenerate the fixtures and port the change (the flags are in `ios/README.md`).
- Review rule: iOS privacy behaviour (a face left unblurred, a bleeped word, voice change, a block on the export) must be identical or stricter than the web's. Never weaken an iOS gate to match it.

## Secrets

- Never add new secrets to the repo. Use GitHub Actions secrets.
- Known issue, being fixed separately: the release signing keystore and its passwords are committed (`app/faceblur.jks`, `app/build.gradle.kts`). Do not copy this pattern. Do not rotate or rewrite it unless asked.
