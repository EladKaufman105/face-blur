# Follow-ups

Review nits and edge cases that were deferred at merge time. A finding that is not a real bug, crash, data loss, security or privacy issue, broken build or CI, or broken release or versioning does not block a merge: it is added here instead.

Each item is one line: the problem, the platform (`[web]`, `[app]` or `[both]`), the source PR, and a suggested fix after "—".

How items leave this file: a dedicated cleanup PR picks a group of items from one area, fixes them, and deletes their lines from this file in the same PR. Items under "Privacy" are handled first.

Add new items to the right area. Keep each item on one line, and do not duplicate an item that is already here.

## Privacy

Blur coverage, unblurred faces, leaks of bleeped words, and the visibility of privacy alerts. This section holds only known limits and edge cases that a reviewer judged not blocking. A new finding of these kinds blocks the merge and never goes into this file.

- Extended's tiles on the app (the frame at its own size beside the 1280 px one, 8 tiles of RetinaFace and YuNet a frame) are measured only on a desktop port (about 2.7 times the default detection's time per frame) and, once CI has run, on the CI emulator, not on a phone: the time, the memory of a second 1920 px read-back with 3 to 5 frames in flight on a 4 GB phone, and the CPU's time on tiles are unknown. [app] (from the small-faces app port) — needs device: run Extended on a clip of 1080 x 1920 or more on a phone (GPU and CPU), read the stats line ("tiles N (X ms a frame)"), and lower the decode side or the workers if it is too slow or runs out of memory.
- The app's Extended frame at its own size costs a 1920 x 1080 RGBA read-back (8 MB) plus a BGR copy (6 MB) per frame in flight (3 to 6), and a second texture and framebuffer, on every detected frame. [app] (from the small-faces app port, nit N5) — needs device: measure the memory and GL time on a 4 GB phone; if too much, keep the RGBA and convert on the worker, or cap the slots while the tiles run.
- The orientation of the frame at its own size (`DetectEffect.drawNative`: the same flipped draw as the 1280 px frame) is checked only through the detector-level and analyzer tests (a frame fed by hand), not through the GL path on a device. [app] (from the small-faces app port, nit N7) — needs device: run Extended on a portrait clip with a rotation tag on a phone and see that the tiles' faces land on the faces.
 - Extended's tiles re-check at most 36 faces a frame (`MAX_TILE_CHECKS`, in batches of 12), the likeliest first; in a crowd with more small faces the rest are kept by score alone. [web] (from the small-faces PR) — rotate which extras get the re-check from frame to frame, or raise the cap with the crowd's size.
- Extended's second decode (the tiles' frames, 1920 px at most) times the CPU detector workers' copies of both frames is a lot of memory on a phone with 4 GB or less. [web] (from the small-faces PR, nit N-R2-4) — cap the workers, or use a smaller decode side for the tiles, when `deviceMemory` is 4 or less; measure on a phone.
- When the tiles stop for a slow device the video is not marked reduced and the user is told nothing but the log. [web] (from the small-faces PR, nit N-R3-1) — decide whether a notice is wanted.
- A tile that fails on the GPU ends the tiles but the GPU session stays; the model's tile shapes after such an error are unchecked. [web] (from the small-faces PR, nit N-R3-6) — check on a WebGPU device.
- The pairing of the second decode's frames with the main ones (by time) is tested only on a still clip and a short real one; a moving clip with variable frame times, and the GPU path, are not. [web] (from the small-faces PR, nit N-R2-8) — add a pairing test on a clip with variable frame times, and run it on a device with WebGPU.
- The web's tiled Extended has not run on WebGPU (the test browser has no adapter): its tile shapes compile shaders, the second decoder's memory on a phone, and the GPU's tile faces vs the CPU's are unmeasured. [web] (from the small-faces PR, nits N4 and N9) — run Extended once on a device with WebGPU, and on a phone, before the next release: faces found, time, memory.
- SFace has not yet run on a real phone (only compiled and unit-tested; the e2e does not run it). A false merge on the device would unblur a bystander when one person tile is turned off. [app] (from #79) — measure speed and cosine against the web on a device, and check no wrong merges.
- The people tiles have no UI test, and they hold a privacy toggle (turning a person off un-blurs all its stretches). [app] (from #79) — add an instrumented test for tiles, toggle, merge and separate.
- The app's strip ranks a pending gate above a newer gate that arrives behind it, while the web prefers the new arrival. [app] (from #73) — order by `compareBy({ !gate }, { it !in news }, { it })`.
- The web strip loses a pending gate if a minor alert arrives before the rAF; the gate stays in view but is no longer brought into view. [web] (from #73) — keep the pending gate across the rAF.
- In the app, a finger during the bring animation ends the arrival, while a finger already scrolling is waited out. [app] (from #73) — unify the two cases, or document the difference in `docs/parity.md`.
- A mask warning headline is taller than the strip at 320x568 in English at 40 px with the keyboard up. [web] (from #75) — let the strip scroll to the headline, or cap the headline's font there.
- A doubled or stacked quote after a Hebrew prefix is not seen through (`ל''רוני''`, `ל""רוני""`, `ל("רוני")`), so a bleeped word can show with no warning. [both] (from #74) — allow 1 to 2 characters in `PREFIX_QUOTE`.
- `[ { < ‹ ‚` and the backtick (also as a possessive) are not in the quote class. [both] (from #74) — add them to `PREFIX_QUOTE` and the possessive rule, if the budget allows (see the 11.0% item below).
- A Hebrew prefix, a quote and a Latin name (`ל'Danny'` for `Dani`) shows with no warning. [both] (from #74) — widen the lookahead from the Hebrew letters to `\p{L}`.
- Prefix chains of five letters are not tried (known limit). [both] (from #74) — try a fifth letter if the warn rate stays in budget (see the 11.0% item below).
- Far respellings of one-letter bleeped words are not warned (known limit). [both] (from #74) — measure the warn rate, then widen the rule if it fits the budget (see the 11.0% item below).
- `docs/parity.md:130` gives the far-orphan warn rate as 0.3%; 0.4% was measured. [both] (from #74) — correct the number.
- The Hebrew 40-word hand-made warn rate is 11.0% against a 12% budget, so every "widen the rule" item above has little room. [both] (from #74) — re-measure with `web/tests/warnrate.cjs` after each widening.

## iOS app (`ios/`, from the feature/ios-app review)

- N3: no end-to-end test of the render/export path. [ios] — export `portrait_rot90` at 720p and check with Vision that every face is blurred in the output.
- N4: the app runs Core ML on `.cpuAndGPU`, but `convert_models.py --verify` checks the CPU only. [ios] — verify the GPU path too, or run the models on the CPU only.
- N5: `ProjectStore` has a pending-save race, `try?` hides write failures, and a flush has no background task assertion. [ios] — compare identity (`pending[id] === work`) before clearing, report write errors, wrap the flush in `UIApplication.beginBackgroundTask`.
- N6: `AppSettings.look` is never used (new projects start from `Look.default`). [ios] — start new projects from the saved look, or remove the setting.
- N8: `ios.yml` runs twice on PR branches (push on every branch plus `pull_request`), and the screenshot base64 in the job log makes it large. [ios] — limit `push` to `develop`; remove the `ONITSHOT` grep once the UI is settled.
- R2-1: the export's fail-closed metadata check knows only the `mdta`/common names, not QuickTime user data (`udta/©mak`, `©mod`, `©xyz`) or `com.android.manufacturer`; the test writes `mdta` items only and exports H.264 only. [ios] — add the user-data identifiers and "manufacturer", add `udta` items to the test clip, test HEVC too.
- R2-2: the Vision cross-check allows 10% misses and counts a face covered when its center is inside e ≤ 1 (mask alpha ~0.42 there). [ios] — require 0 misses (or ≤ 1 per clip) and full coverage (e ≤ 0.79 at padding 1.6) for the whole Vision box.
- R2-3: importing from Files copies the file on the main thread (`HomeView.importFromFiles`), freezing the UI for a big video. [ios] — copy inside the detached import task.

## Editor & sheet layout

- At 320x568 with the keyboard up and a 40 px font, the focused field is 4 px taller than the sheet's 56 px floor. [web] (from #75) — raise the floor by 4 px there, or shrink the field's padding.

## Alert strip

- The app's opened-text "72 dp at least" floor is dead code: the short mode clamps the text to 40 dp, below one line at font 2.0. [app] (from #73) — remove the floor or the clamp, and fix the docs.
- Comments in `AlertStrip.kt` and `AlertStrip.tsx` still describe the old "whole gate" rule. [both] (from #73) — rewrite them to the current rule: a move never takes any part of a gate out of view.
- `docs/parity.md` still describes the old "whole gate" rule. [both] (from #73) — rewrite it to the same rule.
- With the keyboard down, the largest font and many alerts, the strip can take the whole video and timeline area (it does scroll). [both] (from #73) — needs the owner's decision: cap the strip's share of the stage.

## Subtitles & masking

- A cue held to the next one ends exactly where it starts (cues are half-open, no gap, so no blank frame), so `Align.analyse` (which counts words up to 10 ms past a cue's end) may take the next cue's first word for an orphan of the held cue when that next cue is deleted: the held cue may then mask more or warn, never less. [both] (from the cue-hold PR, N1) — if the extra warning bothers, narrow the end slack in `Align.kt` and `analyse` in `web/src/lib/subtitles.ts` together (the vectors in `shared/vectors/subs/align.json` pin both).
- A split by hand (`splitCueAtWord`) and a manual edge move use the words' times only, without the envelope's earlier start and tail, so a hand-split cue can leave the screen early again. [app] (from the cue-hold PR, N2) — pass the decoded sound's envelope there too, if the owner wants it.
- Two recognized words with the same start in single-word sentences make a cue of no length (the cap on the end is last, so it cannot overlap the next); it never shows. [both] (from the cue-hold PR, N4) — merge such a cue into the next one when the cues are made.
- The envelope's speech level (`SilenceFinder.quietBelow`) is sorted again for each run (generation, a regrouping, a silence cut); an hour of sound is 180,000 steps. [app] (from the cue-hold PR, N5) — keep the level beside the envelope in `PcmFile`.
- The tail and the earlier start are measured only on test data built from the owner's numbers, not on Whisper's own output from the clip (the model could not be downloaded where the work was done). [app] (from the cue-hold PR, N6) — run the 71 s clip on a device and compare the blank time between cues before and after.
- The web clamps the last cue to the video's length only where the editor knows it (`wordsToCues(..., duration)` from the template run in `Editor.tsx`); the Subtitles tab's create and regroup, and `templaterun.ts`, do not pass it. [web] (from the cue-hold PR, N-h) — pass the video's duration in those three calls.
- A cue made on the web starts at its first word's time and ends by the words only, while the app starts it up to 0.6 s earlier and keeps it up to 1.0 s past the last word while the sound speaks (`CueHold.start`, `CueHold.speechEnd`, the 20 ms envelope); the first word is often late after a pause. [web] (from the cue-hold PR) — pass the decoded sound's level envelope (as `findSilences` reads it) to `wordsToCues` and port `CueHold.start` and `speechEnd` (the same threshold: `quietBelow`), then set the `docs/parity.md` row to `same`.
- The subtitle loop and stock-line hallucination guards were split out to the branch `feature/subs-guards` (no PR). [web] (from #75) — redo them and test them against real Whisper output.
- `Resampler` hangs on a sample rate that is NaN or 0 or less. [web] (from #75) — reject such a rate in the constructor or in `audio16k`.
- `rebuildVoice` reads the `PcmFile` on the main thread and an `IOException` there can crash; a read failure fails the export instead of falling back; the envelope is read even for a single pass. [app] (from #85) — read off the main thread, catch the failure and fall back, read the envelope only for a chunked run.
- A short video's input is not bit-identical to before: 16-bit rounding, the sample count and `durationMs` rounding differ a little. [app] (from #85) — keep if no test shows a visible change.
- An `IOException` while opening the video shows "no sound". [app] (from #85) — say the video can't be read.
- There is no free-space check when the track's duration is unknown. [app] (from #85) — check while writing, or estimate from the file size.
- A chunk split after a memory failure can be about 57 s, while the comment says 60. [app] (from #85) — fix the comment or the number.
- The spec says the sound file is memory-mapped, but the code uses positional reads. [app] (from #85) — update the spec.
- `storageNotice` shows `needBytes * 3 / 2`; check that it is the intended number (the free space the decode asks for). [app] (from #85) — confirm and name it in the code.
- `AudioDecoder.decode` drops up to 250 ms of sound past the track's stated duration (the codec's end padding) to avoid a second full-size copy. [app] (from the subtitles OOM fix) — keep it if a real case shows lost words at the very end.

## Speech models / Hebrew model

- In the English UI, once the Hebrew model is installed, "Automatic" opens on the Hebrew model (develop's rule: Hebrew is the default whenever it is ready). [app] (from #77) — in `defaultModel`, prefer MULTILINGUAL when `!hebrewSpeech && multilingualReady && remembered != HEBREW`.
- The Hebrew-model card is not compact: it sits above Create and takes about 180 dp. [app] (from #77) — make it one row like the web's card, placed after Create.
- `hebrewInstalled()` reads the wish outside the lock. [app] (from #77) — make the method `@Synchronized`.
- `hebrewWishOn` is not Compose state, so the card can lag behind a download queued in Settings. [app] (from #77) — make the wish Compose state.
- `docs/parity.md` says the Hebrew-model card sits above Create; on the web it sits after Create. [both] (from #77) — fix the row.
- `docs/parity.md` still says a phone keeps the small model, and the card's title wrap is described wrongly. [both] (from #77) — update the row to the current behaviour.
- The comments on `hebrewInstalled` and `HebrewOfferCard` are stale. [app] (from #77) — rewrite them.
- A Hebrew-model download done only from Settings makes ivrit the Hebrew default on the web; the docs do not say so. [web] (from #77) — document it in `docs/parity.md`.
- At 280 px in Hebrew the card's buttons split onto two rows (below the tested minimum). [web] (from #77) — fix it, or state 320 px as the minimum.

## CPU kernels (PR #87): not done in the PR

- i8mm does nothing for the q5_0 model: ggml has no i8mm path for q5_0 (its i8mm kernels cover q4_0, q4_1, q8_0, q4_K, q6_K). On an arm64 CI runner (Neoverse, 4 threads, same ggml, 60 s, beam 3, DTW) encode per 30 s window was q5_0: 27.1 s baseline, 27.1 s i8mm, 27.4 s SVE2, 27.0 s with llamafile; q8_0: 11.3 s baseline, 10.3 s i8mm (-9%), 10.5 s SVE2, 11.1 s with llamafile. The q5_0 model is the slow one (2.4x the q8_0 encode). [app] (from #87) — read the next phone's speed-test report first; if the Standard Hebrew tier stays q5_0 and the speed matters, re-quantize the ivrit model to q8_0 (the Accurate tier already is) or q4_0, and re-measure.
- The SVE2 library (`armv9.0_1`) is shipped but never a default: no gain on the CI runner (a bit slower). [app] (from #87) — if a phone's report ("CPU kernels android_armv9.0_1" row) is faster than `armv8.6_1` by more than noise, add it to the default order in `whisper_jni.cpp`; if not, drop it from `ONIT_CPU_VARIANTS` to save about 1 MB.
- KleidiAI (`GGML_CPU_KLEIDIAI`, and the SME kernels with it) is not tried: it needs a network download at configure time (ARM's source archive), and SME is not on the CI runner. [app] (from #87) — try it in a branch when a phone with SME shows up in the speed test (the OnePlus CPH2747 has it).
- ggml builds the two SME libraries and the build leaves them out of the APK (a minute of CI build time). [app] (from #87) — drop them with a small patch to the pinned whisper.cpp if the build time matters.
- The default thread count (`min(6, max(2, cores-2))`, `SubtitleEngine.kt`) is unchanged; the next full speed-test report compares 4, 6, 8, all cores and the fastest cores only. [app] (from #87) — set it from that report.
- The CMake sets `LIBRARY_OUTPUT_DIRECTORY` and clears the version on `whisper`, `ggml`, `ggml-base` and the variants; part of it may be redundant with what whisper.cpp already does. [app] (from #87) — drop the overrides one by one and check `ci/check-native-libs.sh` still passes.
- The 8.6 and 9.0 libraries are chosen from dot product, fp16, i8mm and SVE2 bits only; the compiler may also use atomics (LSE) and `ldapr` (LRCPC) there. [app] (from #87) — also require `HWCAP_ATOMICS` and `HWCAP_LRCPC` in `phone_can_run` for them (every i8mm phone has both, so it is a safety margin).
- `SpeedRunner.coreFreqs` counts only cores whose frequency file is readable, so an offline core can make the "fastest cores" counts too small. [app] (from #87) — read `cpu*/cpufreq` for the online cores and fall back to the cluster sizes of `related_cpus`.
- The arm64 benchmark workflow `whisper-bench.yml` is a Linux build, not the NDK one: it shows the direction, not the phone's numbers. [app] (from #87) — the phone's speed-test report is the proof; remove the workflow when it is no longer needed.

## Face grouping (re-ID)

- The app groups faces only when a button is pressed. [app] (from #79) — group by itself after tracking when the `identity` pack is there, as the web does.
- The app's `fingerprint` is a linear hash, so a constructed collision is possible (not a privacy issue). [app] (from #79) — compare the fields directly, or use a non-linear mixer.
- The app's `groupFaces` notice can report merges that did not happen when blurs are deleted mid-run. [app] (from #79) — base the notice on what `addPeople` returns.
- The web's Wi-Fi notice says grouping is "waiting", but nothing resumes it, and it also blocks when the model is already cached. [web] (from #79) — resume on Wi-Fi or reword it, and skip the check when the model is cached.

## Full-screen preview & cuts

- None yet.

## Safe zones

- None yet.

## Web-only


## App-only

- None yet.

## CI & tests

- In `portrait.cjs` a screenshot resets the CDP metrics, so the export-under-the-screen checks do not test what they claim; `fullscreen.cjs` no longer runs the landscape geometry checks in the native full screen (headless ignores the window size there). [web] (from #82) — take the screenshots after the checks, or re-apply the metrics; find another way to cover the native landscape geometry.
- The Android unit-test job sometimes hangs in Gradle for 40 minutes. [app] (from #79) — find the hanging task, and set a shorter timeout and a retry in `pr.yml`.
- The `face-model` data branch is not yet in the branch-deletion ruleset. [both] (from #79) — owner action: add it to the ruleset.
- The new instrumented test does not assert that the drag hit a running bring (`sheetStripKeepsAGateThatIsNotWholeInViewAndLetsTheFingerWin`). [app] (from #73) — assert the pending bring before the swipe.
- The comment above `resample.cjs` in `ci/web-tests.sh` still describes the subtitle guards. [web] (from #75) — describe the resampler only.
- No `sheet2.cjs` test for the merged "+N" line (reduced and fast notices together). [web] (from #75) — add the case.
- No tests for a replaced mobile-data question, `pump()` calling `hebrewInstalled`, or the `hebrewSwitch` effect. [app] (from #77) — add JVM or instrumented tests.

## Long video: found in review round 2, not fixed in the PR

- `SubtitleJobs.start` can return a job that is already stopping; the caller sees a run that ends at once.
- POST_NOTIFICATIONS is never asked for in the subtitles path. Ask it from the long-run card's Continue.
- The service and its notification also run for short runs.
- The `onSpeed` lambda keeps the closed editor in memory until the run ends.
- A model that is only temporarily missing deletes the journal; it should keep it for a while.
- Language edge cases on resume (auto language, language set after the start).
- A run that failed in the background disappears without a message to the user.
- Two projects of the same video share the sound file and the journal. If every foreground service type is refused, the app can crash with `ForegroundServiceDidNotStartInTimeException`.


## Hebrew Fast tier: not evaluated

- The Hebrew Fast evaluation (`.github/workflows/hebrew-fast-eval.yml`) could not run: `ivrit-ai/eval-d1` and `ivrit-ai/eval-whatsapp` are gated datasets on Hugging Face and need a token. Both sets read 0 clips, so nothing was measured and no Hebrew Fast tier is offered (the screen says a faster Hebrew model is not available yet).
- To decide it: the owner adds an `HF_TOKEN` Actions secret (read access, accepted dataset terms) and passes it to the eval step; then run the workflow again. Candidates found: `imvladikon/whisper-medium-he` (Apache-2.0, has `ggml-hebrew.bin`), `itayinbar/Ozen-v1` (Apache-2.0, based on whisper-base). The rule stays: within 2 points of Standard on every set, redistributable licence, a ggml conversion that can be repeated from a pinned revision.

## Long video: found in review round 3, not fixed in the PR

- N1: `ensureSound` on a closed editor may delete a sound it did not decode, or the key of the run that is going.
- N2: `whisper_jni.cpp` resets the cancel flag at the start of `transcribeOpts`, so a cancel that came before is lost.
- N3: a MediaStore URI gives `modified = 0` in the sound's key (the key then changes only with the size).
- N5: the 16-bit file rounds the samples of short videos (inaudible, noted in the PR).
- N6: `SubtitleJobs.start` ignores a changed model or language of a run that is going, and drops a finished result nobody picked up.
- N7: a batch run waits under the 1 hour `IDLE_TIMEOUT_MS`, which is too short for a 90 minute video.
- N8: the `AudioDecoder.locks` map is never pruned.
- N9: the language a resumed run detected can differ from the first run's.

## Long video: found in review round 4, not fixed in the PR

- N1: a stale "Stop" action of the notification stops the current run, which may be a different one. Put the job id in the intent.
- N3: an unclaimed finished single-pass result is dropped when another run starts.
- N4 (extends round 3's N2): `whisper_jni.cpp` resets the cancel flag at the start of `transcribeOpts`, so a cancel that came just before is lost.
- N5: batch editors never call `markClosed`, so their sound keys stay held (`SoundCleanup.hold`) until the process ends.
- N6: the export and a run's sound are not held during the sweeps.
- N8: `ModelRegistry` should accept unpinned files only for the two legacy packs.
- N9: an old stock-model install is never hashed again against the new pin.
- N10: the 16-bit quantization (see N5 of round 3).
- N11: `SpeedTestSheet` writes Compose state from `Dispatchers.Default`.
- The chunk join can still lose a repeated word in a rare case: with a repeated vocabulary and words missing in one chunk or misheard, a word at the very edge of a window can be paired with another spoken copy of itself (about 1 word in 1000 in the random test with 10% missing and 30% misheard words; none without that noise).

## Editor sheet glide (PR #86): found in review, not fixed in the PR

- N2: the keyboard opening eases the timeline down over 280 ms and squeezes the alert strip briefly. Fix: use `kb.timeline` at once when `kb != null`.
- N4: the stage jumps once when `layout.half` toggles at rest. Fix: `snapTo` the new layout's position for the current height first.
- N5: the test's tool switch does not go through `openGroup` or `deselect`.
- N6: `bodyFinal` precedence and comments (`EditorSheet.kt`, near line 369).
- N7: the ContextBar expand/shrink clips its shadow, and `tlH` recomposes the timeline every frame.
- N3: `clearFocus` when the sheet closes is window-wide: it also drops focus from a field outside the sheet.
- N4: the reduced-motion sheet test allows the old size for the first 3 frames.

## Hebrew q8_0 as the default (perf/hebrew-q8-default)

- 8 threads on an 8-core phone is ~6× slower (spin contention); keep 6; consider using big+mid cores only after more phones are measured.
- The estimate's base speed for a phone that has not run Standard yet (`ModelManager.speed`, 0.6) is a guess: the OnePlus CPH2747 measured 1.18 for q5_0 and 0.56 for q8_0 (60 s of Hebrew, beam 3, word timing). Learned speeds replace it after the first run; revisit the guess when more phones are measured.
- The default needs 5 GiB of `totalMem` (a phone sold as 6 GB reports about 5.3 to 5.8 GiB; one sold as 4 GB about 3.8) and the i8mm CPU kernels (`armv8.6` or `armv9`); the 0.48 time factor is used only there, elsewhere the old 1.3 (q8_0 reads more bytes). Both rules rest on one measured phone: recheck them when more phones are measured.
- N5: a saved Accurate pick whose file is not installed keeps "Create subtitles" disabled (the download card shows). Make Standard more obvious there, for example a "use the installed model" button.
- N7: no e2e covers the default rule or the offer card: the emulator has 4 GB of RAM, so Standard stays the default. Add a `totalRamBytes` test hook (and one for the i8mm check) so an instrumented test can run the 8 GB path.
- N3: a model that fails to load is never replaced by another one by itself. The message is the existing one, and for Hebrew Accurate with Standard installed it adds "try the standard model" (`EditorController`, `ModelLoadException`). Not tried on a device.
- The Hebrew offer card and the faster-model card download the default tier's pack (`ModelManager.downloadVariant`), decided once per showing; a pack with a download or a `.part` file is followed instead, and counts as holdable in `TierRules.canHold` callers (`ModelManager.inProgress`).
- N21: the 5 GiB offer threshold (`TierRules.ACCURATE_MIN_RAM_MB` = 5120) is lower than the old 5500 MB: the Accurate chip now also shows on non-i8mm phones between 5120 and 5500 MB, where it is slower than Standard (not the default, only a pick).
- N22: a wish's cancel is matched to the Hebrew packs by "no other Hebrew pack is live", not by the wish's own pack id (`ModelDownloads.cancel`); record the pack in the wish if two Hebrew downloads ever run at once.
- N23: templates and batches ignore the tier saved in the panel and run the default rule (`TierDefault.forBatch`, `ModelManager.runVariant`); give templates their own tier choice if a Standard, Accurate or Fast run is wanted there.
- N30: the Hebrew offer card decides the pack to download again when the Hebrew tier pick changes (`HebrewOfferCard`, `LaunchedEffect(models, hebrewTier)`); while it recomputes (off the main thread) the card is hidden for a moment. Not tested on a device.
