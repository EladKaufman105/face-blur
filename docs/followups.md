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
- SFace has not yet run on a real phone (only compiled and unit-tested; the e2e does not run it). A false merge on the device would unblur a bystander when one person tile is turned off. [app] (from #79) — measure speed and cosine against the web on a device, and check no wrong merges. Needs a device.
- On the tablet and in the no-sheet layouts the app's people-background block is only the timed notice (4 to 10 s), so it can go while the block still holds; the web keeps an alert for as long as it holds. [app] (from #93) — show the block as a held alert there too.
- The "words with no subtitle" list (`orphansOf`) does not include a word that is masked only because a neighbour's bleep covers it, so it is not listed or removable there. [web] (from #191) — build the list over `withCovered`, and check what "remove these bleeps" then removes.
- A line that holds a bleeped word and is on screen for only a little of it ("End here" 20 ms into the word; `CUE_SAID_MIN_MS`, 10 ms, is enough) still counts as covering it, so another line over the rest of the word can show a respelling, or the word itself as its own unbleeped namesake, with no warning. [both] (from #191, as before it) — decide how much of a word a holder must be on screen for.
- A respelling two letters off a short word ("תאני" for "דני") in a line that does not hold the word by its place shows with no warning. [both] (from #191, as before it) — needs a narrower respelling rule; measure the warn rate first.
- A line with a bleeped word as said, or with a prefix ("ודני" for "דני"), and another form of it beside it (also one made by joining two lines) masks the first and shows the second with no warning (for example both as the line's own unbleeped words). [both] (from #191, as before it) — decide if the count rule should ask here; measure the warn rate first.
- A line that ends just before a bleeped word is asked about for a typed respelling when the word's holder was deleted, but not when the holder was moved off the word (only a line on screen for the word is). [both] (from #191, O-1) — decide if a word held only off screen should count for lines near it as one with no subtitle does; measure the warn rate first.
- The notice after deleting a line counts the words no other line holds by `wi` only, so it does not count one that another line holds off screen. [web] (from #191) — count with `orphansOf`'s two lists, and check the app's notice the same way.
- The iOS fixture scripts call `orphansOf` without `words` (`make_fixtures_subs_privacy.mjs`, `make_fixtures_subs_speak_translate.mjs`), so iOS fixtures do not cover words held only off screen. [both] (from #191) — pass `words` when iOS ports the rule, and regenerate.
- A bleeped word whose holder's time was cut out of the video counts as held on screen (the rule looks at the subtitles' own times), so another line over the rest of the word can show a respelling with no warning. [both] (from #191, O2) — decide whether a holder that is never shown should count; measure the warn rate first.
- A split that is allowed can leave a half that warns at once. [both] (from #191, N1) — refuse such a split, or accept it.
- With a subtitle shift, or "no gaps", a line is shown at other times than the rule judges by, so a typed respelling can be on screen while the word is said with no warning (for example: line "שלום קאן" 2.05-4.4 s over "שלום" only, shift +0.5 s, the holder of the bleeped "כהן" still on screen by its stored time). [both] (from #191, O1; accepted by the owner as a known limit) — judge by the shown times too, without letting a timing setting unmask; measure the warn rate first.
- A subtitle that shows its own words as said is left as it was while it sits around them: it starts before its first word ends and reaches at most 1 s (`CUE_TAIL_MAX_MS`) past them. Stretched or moved by less (for example moved wholly before its own word by under 1 s), it can show that word, or a form of it ("לדני" or "דאני" for "דני"), over the bleeped word with no warning, as before. [both] (from #191) — judging every such line would raise warnings on untouched lines from 122 to 898, and asking also that it ends after its last word starts would raise them to 238 (a recognizer's line may leave before that).
- Moving every line by hand far off its words (1.5 s late) makes about 15% of the lines ask (5,688 of 36,748; `develop` before #191: 0). The timing shift does not do this. [both] (from #191) — decide if that is too many.
- A word that began exactly 10 ms before a line can be asked about on the web and not in the app (float seconds against whole ms: 17 of 1.5 million lines; the web is the stricter one). [both] (from #191) — compare in whole ms on the web.
- Two edits in the app can still make subtitles overlap: splitting a line too short for two pieces of 100 ms (the web refuses to split under 0.4 s), and regroup after heavy retiming (159 of 7,076, over 100 ms in 4). A bleeped word under them is judged (`overDrawn`). [app] (from #193, as before it) — refuse such a split, and end each regrouped line at the next one.
- Where subtitles overlap, a line that shares 10 ms or more of a bleeped word with its holder asks even when it is never drawn over the word (about half of the lines that ask), and a line that asks cannot be split or regrouped until an edge is trimmed or the bleep removed. In simulated .srt files with 5 bleeped words in 200 lines, overlaps of 50-300 ms on every line made 1.4% of the lines ask, two speakers on every other line 3.6%. [both] (from #193) — judge the drawn time only, if a saved .srt, which shows both lines, may differ.
- With thousands of subtitles that overlap and many bleeps, an edit is slow (5,000 lines, 650 bleeps, all overlapping: 192 ms per drag step in the app, 153 ms on the web; 3,000 bleeps: 727 ms on the web, not measured in the app). Without overlaps nothing changed. [both] (from #193) — in `overDrawn`, look only at the lines near each word.
- The web's `cueRoom` misses a neighbour that overlaps by exactly 1 ms (float seconds), so an edge can pass it; and a subtitle of zero length can get an end 1 ms before its start. [web; the second on both] (from #193) — compare in whole ms.

## iOS app (`ios/`, from the feature/ios-app review)

- **Privacy.** iOS still has the web's old rules for translations: with a bleeped word, one the translator did not make from the text of now (typed or edited by hand, or with no source) can show, and merging subtitles gives an unknown or stale one a source (`trVisible` in `ios/ONIT/Features/Subs/SubsDerived.swift`, merge in `SubsAlign.swift`). The web and the app no longer do. [ios] (from #203, rounds 1 and 2) — port `trVisible` and the merge from `web/src/lib/subtitles.ts` (hand edits drop the source) and regenerate the fixtures.

- Liquid Glass is off (`UIDesignRequiresCompatibility: true` in `ios/project.yml`) although the app is built with the iOS 26 SDK: the new look was never checked. [ios] — check the screens without the key and remove it (a later SDK ignores it).
- Background processing (iOS 26) was never run on a device: the Live Activity, the software renderer's and the encoder's behaviour in the background, whisper.cpp on the CPU (speed, progress often enough not to be ended as stuck), memory. [ios] — test on an iPhone with iOS 26.
- A mask can be picked from across a cut on the web (`maskIndex`), and on iOS when no face search was made (cuts are known only from the face analysis). [both] — never pick a mask from across a cut; find cuts without the face search.
- A sideloading tool that changes the bundle id leaves the background task identifier not matching it: the request is refused and the work pauses as before. [ios] — check with the tool in use.
- N8: the screenshot base64 in the `ios.yml` job log makes it large. [ios] — remove the `ONITSHOT` grep once the UI is settled. (The push limit to `develop` is done.)
- R2-2: the Vision cross-check now requires 0 misses, but full coverage of the Vision box (e ≤ 0.79 at padding 1.6) is only printed ("boxes not wholly covered N"), not asserted. [ios] — choose the bar from the printed numbers and assert it.
- whisper.cpp is fetched by tag, not by a pinned commit SHA, in the Android build (`ci/fetch-whisper.sh`); the iOS script and XcodeGen are pinned. [app] — pin the commit SHA (check it after the clone).
- Fixtures over 300 KB (`faces_logic.json`, `subs_logic.json`, the cut fixtures) are already minified: shrinking them means dropping cases. [ios] — generate them in CI instead of committing them.
- Hebrew strings written for iOS (not taken from the web) need the owner's review. [ios] — review `ios/ONIT/Features/*/*Strings.swift` (Batch, Cut, Faces, Picture, Sound, Subs incl. `SubsSpeakStrings` and `SubsTranslateStrings`, Templates) and `ios/ONIT/App/ShellStrings.swift`.
- The "not blurred yet" label now goes only once the playhead reaches a composed frame with the blurs, plus 0.2 s. Not verified on a device. [ios] (#164) — check on a phone that no raw frame shows after the label goes.
- `shared/detect/reid.json` says other people reach 0.43 at most; in `headpose.mp4` the two people's means are 0.50 alike on the web and on iOS (single crop pairs reach 0.61). `REID_MERGE` 0.60 still keeps them apart. [all] (#164) — measure on more clips, correct the doc, and decide with the owner whether to raise the thresholds.
- `PicturePeopleRun.run` has no wiring test (also on a clip whose video track starts late). [ios] — add it.
- The export end-to-end test (`RenderE2ETests`) uses the "solid" style: it proves where and when a face is covered, not the blur's strength. [ios] — also check a blurred style's strength.
- `convert_models.py --verify` now runs the models on CPU_AND_GPU too, but the CI Mac is a virtual machine: the log of operations planned for the GPU is the only sign the GPU was used. [ios] — verify on a real Mac or a device.
- New Hebrew sentences from the follow-ups cleanup need the owner's review: "התרגום נעצר כי העורך נסגר.", "אין מקום לשמור את הפרויקט. אפשר להמשיך לערוך ולייצא." (shown for any save failure), "יש אפקט קולי שלא זמין בגרסה הזו, ולכן הוא לא יישמע.", "זיהוי האנשים נעצר ברקע". [ios]
- While paused, the "not blurred yet" label clears only for a composed frame at or after the playhead's frame: with a variable frame rate or rounding it can stay over a blurred picture until play or seek; the "Loading picture…" cover of #174 stays the same way. [ios] (#165, round 1) — accept a frame within one frame interval of the playhead.
- A shot with no people mask of its own becomes entirely the fill (the person vanishes, no notice, the export passes): when the people pass ran before the cuts were known, or on short shots of a long video. Safe for privacy, a wrong picture. [ios] (#165, round 1) — a "find people again" notice, or run the pass again when the cuts change.
- Above about 25 minutes the people pass's samples are more than 1 s apart, so one unreadable frame always fails the pass. [ios] (#165, round 1) — try a neighbouring frame first, or `max(1 s, 1.5 × the spacing)`.
- A following left by a closed editor is dropped silently when the project is reopened, and goes on (writing nothing) after the project is deleted. [ios] (#165, round 1) — a notice on reopen; cancel it on delete.
- The save-failed alert hangs on the root view: under a sheet it may not show, and it is not raised again until a save succeeds. [ios] (#165, round 1) — also show it in the editor's alert strip.
- A template translation's 60 s stall limit also counts time queued behind another request. [ios] (#165, round 1) — start counting when a host takes it.
- `ExportScrub` has no test of a 64-bit box, size 0 or a `udta` inside `trak`, and the sound-only (M4A) export has no metadata test. An export made from a composition carries no `udta` in the simulator, so the scrub is a safety net there; what a real device writes is not known. [ios] (#165) — a test on hand-built bytes, one M4A export, and a check on a device.
- The one-frame hand-blur alert says the face is not blurred in the rest of the video also for a piece a split or trim left (R3-2). [ios] — a second wording for that case, with the owner; no one-tap way past the block.
- The preview of an uncut video plays the source itself and the export a composition of its enabled tracks: not compared on a real recording with several sound tracks (iPhone Spatial Audio). [ios] (#165, round 2) — check on a device that the exported sound is the previewed one.
- A source whose FIRST video track is switched off and a later one on (an editor's multi-track file, not an iPhone recording): the faces are searched on the first track and the export and the cut preview show it, but the uncut preview plays the enabled one (Apple's CI-filter composition uses the first enabled video track). The web uses one primary track everywhere. [ios] (#165, round 3) — one shared "picture track" helper (first enabled, else first) for the builder, `Analyzer`, `BlurFollower`, `FacesReidRunner`, `SteadyMotion`, `PictureSession`, `SoundComposition`, `ProjectStore` and `EditorModel`, with a test that the builder and the analyzer pick the same track.
- The same for sound: `SoundRender`, `SoundOnlyExport`, `SubsPcm` and `CutSilence` take the first audio track even when it is switched off, while the preview and a plain export play the enabled one. Not a leak (a voice change or bleeps export only the processed file). [ios] (#165, round 3) — an "audio track" helper (first enabled, else first).
- The batch setup screen always says to keep the app open, also on iOS 26 (nothing was asked of the system yet). [ios] — decide the wording with the owner.

## Editor & sheet layout

- The palettes other than ONIT are still in `ui/Theme.kt`, though the app always uses ONIT. [app] (from #153) — delete them and the `palette` parameter.
- `MainViewModel.deleteProject` and `ModelsSettingsSheet` are no longer used by the app, only by tests. [app] (from #153) — move the tests to `requestDelete` and `ModelsSettingsContent`, then delete them.
- At 320x568 with the keyboard up and a 40 px font, the focused field is 4 px taller than the sheet's 56 px floor. [web] (from #75) — raise the floor by 4 px there, or shrink the field's padding.
- With one blur on and another turned off, the project's picture shows the turned-off face, as the export does; the `thumbWrite` comment and the parity row say "on or off". [app] (from #153, round 3) — fix the wording.
- A project's first blur added less than 1.5 s before leaving: Home could load the old plain picture before the final save deletes it, if the save queue is busy just then. [app] (from #153, round 3) — mark the card "no picture" in `projects` when the session closes.
- `ProjectStore.delete()` doesn't take `jsonLock`, so the one-time rewrite of an old picture could leave a remnant of a folder being erased; a kill in `writeJpeg` can leave `thumb.jpg.tmp`. [app] (from #153, round 3) — delete under the lock, and the tmp with the picture.
- At font scale 1.3 and up on 360 dp some labels probably end in an ellipsis: "Thorough" in the four-way detection control, "Subtitles" in the group bar, "Background" in the tabs. [app] (from #154) — check on a phone, then step the label's size down before cutting it.
- The Sound group no longer says where bleeps are now (Subtitles > Text). [app] (from #154) — add one quiet line that opens it, if the owner misses it.
- Find and replace is inside an item of the subtitle list, so text typed in it is lost when it scrolls away. [app] (from #154) — keep it in `rememberSaveable` or above the list.
- Back closing the open guides' menu has no test. [app] (from #154) — add it to `EditorScreenTest`.
- The context bar's snap goes to the nearest button even near the end, so letting go just before the end can cut the last button again. [app] (from #154, round 2) — snap to the nearer of the button and `maxValue`.
- The fade behind the timeline's lane icons and the filmstrip's placeholder use the old background color, a slightly darker patch on the new card. [app] (from #154, round 2) — use the card's color for the fade and one step lighter for the placeholder.
- An editor screen saved by the version before #154 holds the old group enum; if Android keeps saved state across an app update, reading it could throw once. [app] (from #154, round 2) — keep the old constants as a legacy type, or check on a phone that an update starts the app fresh. Needs device.
- With guides restored from a project, on the old phone editor with a panel open, the first tap on the guides' row shows nothing until the panel closes. [app] (from #154, round 2) — close the panel or draw the menu over it.

- Reopening the subtitle list with a line left open and a bleep that has no subtitle scrolls to the top instead of the line. [app] (from #155, round 2) — on re-entry only open the fold; scroll for new ones or the export's link.
- "Remove these bleeps" on two bleeps with no subtitle that overlap only partly can need two taps (it fails safe). [app] (from #155, round 2) — leave all of the chosen words out of `keep` in `unbleepWords`.
- Faces menu, web: the note under "Add blur" no longer says that the blur follows what was tapped. [web] (#178, round 1) — say it in the prompt over the video.
- App: an open "Identify speakers" section folds, and its speaker count resets, when a translation starts or ends (`SubtitlesSheet.kt`, `more()` is composed in two places). [app] (#178, round 1) — keep the state above both.
- No JVM test that a tile tapped while faces are compared, in "Merge and separate by hand", changes no blur. [app] (#178, round 2) — add it to `PanelButtonsShotsTest` with `groupOverride`.
- `subsflow.cjs` fails now and then on a slow runner ("the progress is still shown after Cancel"), which also stops that push's web deploy. [web] (seen again after #177) — find what the stall message races with, without loosening the check.
- `playdet.cjs` failed once on a slow runner ("after a seek ...: the picture is not the video's own frame"; it passed on the rerun, cause not known). [web] (#180) — find out whether the drawing is late; if so, wait for the drawn frame instead of a fixed 350 ms. It also failed twice in a row in one run on `develop` (28 Dec 2026, run 52353045619; passed on the rerun of the same commit) with "no draw with the faces the search found": that check looks only at frames drawn in the 700 ms after the search ends, so it probably fails when the playing clip is at a place with no face (not proven). Idea: seek to a time with a known face before the check.

## Alert strip

- With the keyboard up, a detection that waits for speech, people or a followed face says "loading the engine" in the alert strip for every kind of wait. [app] (from #157, round 2) — use the task's own wait text in `blurGate`.
- At 2x font in a very short window (split screen), a task card with a hint plus a long warning can leave the alert strip only a sliver (an estimate). [app] (from #157, round 2) — check on a device; let the task card drop its hint there.
- On a low-memory phone, a template that makes subtitles replaces a run the person queued behind the detection, and cancelling the template ends both. [app] (from #157, round 2) — keep the queued run, or say it was replaced.
- With the keyboard down, the largest font and many alerts, the strip can take the whole video and timeline area (it does scroll). [both] (from #73) — needs the owner's decision: cap the strip's share of the stage.
- With the keyboard up and text at 2x, two privacy cards (the bleeped-word warning and face blur's gate) do not both fit: the strip scrolls, and the gate can start below the fold. [app] (from #156, round 2) — bring the gate into view when it arrives, or merge the two headlines there.

## Subtitles & masking

- False mask: a line shortened off a bleeped word ("End here") keeps the word, so its innocent text ("שלום" for "כהן") can stay `****` until the user retypes or remakes the line. [both] (from #191, as before it) — no simple fully safe unmask: the text alone does not say whether it was typed for the word; one would need to record when the text was typed against the line's time then, a new saved field.
- Far respellings of one-letter bleeped words are not warned (known limit). [both] (from #74, tried in #94 and removed) — the rule "a token of 2 to 3 letters that holds the letter" costs too much: the hand-made-subtitle warn rate with unheard words goes from 9.9% to 19.6% (11.0% against 4.9% in the existing sim), and common words (של, יש, שם, אש for a bleeped ש) all warn. Needs a narrower rule or none.
- Prefix chains do not reach one-letter bleeped words (the rest after the prefix letters is under 2 letters). [both] (from #94) — decide if a one-letter rest may be tried for chains; measure the warn rate first.
- A cue held to the next one ends exactly where it starts (cues are half-open, no gap, so no blank frame), so `Align.analyse` (which counts words up to 10 ms past a cue's end) may take the next cue's first word for an orphan of the held cue when that next cue is deleted: the held cue may then mask more or warn, never less. [both] (from the cue-hold PR, N1) — if the extra warning bothers, narrow the end slack in `Align.kt` and `analyse` in `web/src/lib/subtitles.ts` together (the vectors in `shared/vectors/subs/align.json` pin both).
- A split by hand (`splitCueAtWord`) and a manual edge move use the words' times only, without the sound's earlier start, so a hand-split cue appears with its word, not just before it. [app] (from the cue-hold PR, N2) — pass the decoded sound's envelope there too, if the owner wants it.
- Two recognized words with the same start in single-word sentences make a cue of no length (the cap on the end is last, so it cannot overlap the next); it never shows. [both] (from the cue-hold PR, N4) — merge such a cue into the next one when the cues are made. (Both platforms and the shared vectors: left for a PR of its own.)
- The envelope's speech level (`SilenceFinder.quietBelow`) is sorted again for each run (generation, a regrouping, a silence cut); an hour of sound is 180,000 steps. [app] (from the cue-hold PR, N5) — keep the level beside the envelope in `PcmFile`.
- The subtitle times were measured against the sound on the app's recognizer only (two short clips); the web recognizer's word times were not measured, nor the result on a device. [both] (from the subtitle timing PR) — try both on a longer video.
- Regrouping a project opened again on the web has no sound envelope (nothing was decoded in this visit), so it uses the fixed offsets; the app decodes the sound again. [web] (from the subtitle timing PR) — decode off the main thread there too.
- A subtitle can still appear 0.8 s early when the recognizer puts a word's start inside the end of the speech before it. [both] (from the subtitle timing PR, review round 1, N1) — measure how often on real recordings before changing the start search.
- On the measured recordings 10% of sentences leave more than 0.25 s before their speech ends and 30% stay more than 0.1 s after it. [both] (from the subtitle timing PR, review round 1, N2) — a better end than the 20 ms envelope gives needs real timings to compare against.
- A group of 3 words is cut differently: the app balances the pieces, the web fills them in order. [both] (from the subtitle timing PR, review round 1, N4) — make one rule and pin it with a shared vector.
- A pause of exactly 0.7 s ends a sentence on the web but not in the app (the web compares seconds as fractions, the app whole milliseconds). [web] (from the subtitle timing PR) — compare in milliseconds in `wordsToCues`.
- `restore` (EditorController) trusts the saved split rule: it sets `split` and `splitApplied` without checking that the saved cues were cut with it. [app] (from the PR 97 review, N6) — save the rule with the cues, or check it on load.
- After a subtitle next to a held one is deleted, the earlier start of a cue can drop a false-positive orphan warning that the old start gave; masking is unchanged. [both] (from the cue-hold PR, N6 of round 3) — give `Align.analyse` a lead-sized slack before a cue's start (both platforms' vectors pin it).
- A regroup gives other cues when the sound was decoded than when it was not (the envelope moves starts and ends); typing or a translation spreads karaoke over the held span; a manual cue has fewer gaps, and a silence cut protects the hold. [app] (from the cue-hold PR, round 1 N2, N4, N5) — accept, or make the regroup not depend on the sound.
- The subtitle loop and stock-line hallucination guards were split out to the branch `feature/subs-guards` (no PR). [web] (from #75) — redo them and test them against real Whisper output.
- `rebuildVoice` still reads the `PcmFile` (each bleep's window) on the main thread (an `IOException` there now falls back to the fallback level, and a failed file is not read again); a read failure in the export still fails it instead of falling back; the envelope is read even for a single pass. [app] (from #85) — read off the main thread, catch the failure in the export too, and read the envelope only for a chunked run; needs a phone to check the bleep loudness.
- A short video's input is not bit-identical to before: 16-bit rounding, the sample count and `durationMs` rounding differ a little. [app] (from #85) — keep if no test shows a visible change.
- An `IOException` while opening the video shows "no sound". [app] (from #85) — say the video can't be read.
- There is no free-space check when the track's duration is unknown. [app] (from #85) — check while writing, or estimate from the file size.
- A chunk split after a memory failure can be about 57 s, while the comment says 60. [app] (from #85) — fix the comment or the number.
- The spec says the sound file is memory-mapped, but the code uses positional reads. [app] (from #85) — update the spec.
- `storageNotice` shows `needBytes * 3 / 2`; check that it is the intended number (the free space the decode asks for). [app] (from #85) — confirm and name it in the code.
- `AudioDecoder.decode` drops up to 250 ms of sound past the track's stated duration (the codec's end padding) to avoid a second full-size copy. [app] (from the subtitles OOM fix) — keep it if a real case shows lost words at the very end.
- App: an SRT file that finished loading during a subtitle run is dropped with no message when the run ends well on a phone (the menu closes), and after a cancelled run it asks to replace subtitles that don't exist (`SrtImport.kt`). It fails safe: choose the file again. [app] (#178, round 2) — keep the waiting file above the menu, and import it at once when there is nothing to replace.

## Speech models / Hebrew model

- In the English UI, once the Hebrew model is installed, "Automatic" opens on the Hebrew model (develop's rule: Hebrew is the default whenever it is ready). [app] (from #77) — in `defaultModel`, prefer MULTILINGUAL when `!hebrewSpeech && multilingualReady && remembered != HEBREW`. Left: it changes which model English speech runs on for people who already have both, so it needs the owner's decision.
- The Hebrew-model card is not compact: it sits above Create and takes about 180 dp. [app] (from #77) — make it one row like the web's card, placed after Create. Left: a layout change (design).

## CPU kernels (PR #87): not done in the PR

- i8mm does nothing for the q5_0 model: ggml has no i8mm path for q5_0 (its i8mm kernels cover q4_0, q4_1, q8_0, q4_K, q6_K). On an arm64 CI runner (Neoverse, 4 threads, same ggml, 60 s, beam 3, DTW) encode per 30 s window was q5_0: 27.1 s baseline, 27.1 s i8mm, 27.4 s SVE2, 27.0 s with llamafile; q8_0: 11.3 s baseline, 10.3 s i8mm (-9%), 10.5 s SVE2, 11.1 s with llamafile. The q5_0 model is the slow one (2.4x the q8_0 encode). [app] (from #87) — read the next phone's speed-test report first; if the Standard Hebrew tier stays q5_0 and the speed matters, re-quantize the ivrit model to q8_0 (the Accurate tier already is) or q4_0, and re-measure. Needs device.
- The SVE2 library (`armv9.0_1`) is shipped but never a default: no gain on the CI runner (a bit slower). [app] (from #87) — if a phone's report ("CPU kernels android_armv9.0_1" row) is faster than `armv8.6_1` by more than noise, add it to the default order in `whisper_jni.cpp`; if not, drop it from `ONIT_CPU_VARIANTS` to save about 1 MB. Needs device.
- KleidiAI (`GGML_CPU_KLEIDIAI`, and the SME kernels with it) is not tried: it needs a network download at configure time (ARM's source archive), and SME is not on the CI runner. [app] (from #87) — try it in a branch when a phone with SME shows up in the speed test (the OnePlus CPH2747 has it). Needs device.
- ggml builds the two SME libraries and the build leaves them out of the APK (a minute of CI build time). [app] (from #87) — drop them with a small patch to the pinned whisper.cpp if the build time matters. Not done: a patch to the pinned whisper.cpp for a minute of CI time.
- The default thread count (`min(6, max(2, cores-2))`, `SubtitleEngine.kt`) is unchanged; the next full speed-test report compares 4, 6, 8, all cores and the fastest cores only. [app] (from #87) — set it from that report. Needs device.
- The CMake sets `LIBRARY_OUTPUT_DIRECTORY` and clears the version on `whisper`, `ggml`, `ggml-base` and the variants; part of it may be redundant with what whisper.cpp already does. [app] (from #87) — drop the overrides one by one and check `ci/check-native-libs.sh` still passes. Not done: it needs a native build per override to check; CI only.
- The arm64 benchmark workflow `whisper-bench.yml` is a Linux build, not the NDK one: it shows the direction, not the phone's numbers. [app] (from #87) — the phone's speed-test report is the proof; remove the workflow when it is no longer needed.
- A subtitle job started while a dismissed speed test is still running its row loads on the test's kernels for that job (speed only). [app] (from #87) — in mode-0 `init`, reload the default when `g_live == 0 && g_current != default` and give the speed test's own rows a way to opt out (they use mode 0 with chosen kernels); the speed test now fails a row whose kernels changed under it. Needs device.

## Face grouping (re-ID)

- A phone that already has the face pack gets the grouping model only by a tap. [app] — decide whether a detection may queue it on Wi-Fi.
- The face pack's size on its card and in the first-launch sheet does not include the grouping model that is queued with it. [app] — say so there.

## Playing while faces are searched for (app)

- `FaceAnalyzer.slowFramesMs` is a test's hook in shipped code (the playing test needs a search slow enough to check). [app] — replace it with a test-only analyzer hook.
- The people background's masks are looked up by the player's frame time against the analysis's list; for a video that starts after its sound and was opened without a face search they may be off by the delay (unverified, older than this change). [app] — look them up by the frame's video time (`FrameClock.mediaOf`), as the faces are.
- A video opened without a search places hand-made blurs with the file's rotation (`FaceBlurProcessor.framesOnly`), while a detection's result usually has rotation 0. [app] — check a hand-made blur on a portrait phone video before any search (not verified).
- Not tried on a phone: the decoder load of playing while detecting and the grouping's speed.
- The web's Wi-Fi notice says grouping is "waiting", but nothing resumes it, and it also blocks when the model is already cached. [web] (from #79) — resume on Wi-Fi or reword it, and skip the check when the model is cached.

## Full-screen preview & cuts

- A cut can be jumped twice (a short hiccup that ends by itself): a seek aims at the middle of the gap before a frame, which can be equally far from both frames, and `frameAt` then picks the earlier one, inside the cut. [app] (from #158, round 4) — let ties go to the later frame, or aim at three quarters of the gap.
- In recordings with long still stretches a seek lands up to half the gap before its frame, so Play there (or after a cut) starts with that much earlier sound, also sound that was cut (preview only). [app] (from #158, round 4) — limit the lead to about half a normal frame.
- On Android 10, with a picture that starts after the sound, hand-made blurs and no face search: the frame list ends that much before the video does, so a blur set "to the end" misses the last moment, in the export as before and now in the preview too. [app] (from #158, round 4) — take the list's times from Media3 there as well.

## Safe zones

- None yet.

## Web-only

- With large text a project's date can be cut at the side ("Nov 15, 2025" in list rows at 320 px from 1.3x and at 360 px at 2x; in the grid at 320 px and 2x); the app falls back to a numeric date. [web] (from #162, round 2) — the same fallback, and a check of dates in `homelist.cjs`.
- The comment above `EditsLine` in `Projects.tsx` still says "on exactly one line". [web] (from #162, round 2) — say that the warning may wrap.
- The install sheet pushes a history entry ~1.5 s after load without a user gesture; Chrome's back-button rule may then skip it, so Back can leave ONIT instead of closing the sheet. [web] (from #108) — check on an Android phone; if so, push the entry only after the first tap, or drop it.
- The install sheet's comment says "Got it" never shows it again, but it snoozes 14 days; on iOS someone who already added ONIT sees the steps in Safari every 14 days. [web] (from #108) — decide and fix the comment, or stop after "הבנתי" on iOS.
- `captureInstall` always calls preventDefault (Chrome's own install banner never shows) and `install-done` is never cleared, so after an uninstall neither the sheet nor Chrome's banner returns. [web] (from #108) — clear `install-done` when `beforeinstallprompt` arrives.
- The install sheet checks the home screen only once when it shows; if the file picker is open at 1.5 s it can appear over the Ready screen after the pick. [web] (from #108) — require `document.hasFocus()`/visible, or close it when `.home-grid` goes.
- Chromium browsers that never fire `beforeinstallprompt` (DuckDuckGo, Mi, UC, maybe Samsung Internet) get no offer; Chrome on iPad in desktop mode may get Safari's steps. [web] (from #108) — fall back to the manual steps for non-Chrome Chromium; detect CriOS on iPad.
- The install sheet doesn't make #app inert, so screen readers can reach the page behind it (the Settings sheet has the same pattern). [web] (from #108) — set inert on #app while it's open, as RotateGate does.
- The install sheet's Hebrew uses plural imperatives (הוסיפו, לחצו, בחרו) while the app speaks singular masculine (בחר, נסה). [web] (from #108) — align the voice; check the exact menu labels on Hebrew iOS and Chrome.

## App-only

- In a video with a bleep, a translation line corrected by hand is hidden, with no way to vouch for it and no count before export. [app] (from #203, round 2) — an explicit "I checked it, show it" per line, and a count on the export sheet.
- After "Continue without translation" in a batch or template, a translation pack queued earlier for Wi-Fi stays queued (`ModelDownloads.kt:342`). [app] (from #203, round 2) — decide whether the answer should drop it.
- `ModelDownloads.answer()` clears the question before it enqueues, so a waiter can see neither for a moment. [app] (from #203, round 2) — enqueue first, then clear.
- Closing the editor in mid-translation leaves the subtitle choice "as spoken" when the project is opened again. [app] (from #203, round 2) — save the wanted choice when the translation is asked for.
- No test drives `MainViewModel`: that closing the translation pack question starts neither a batch nor a template, a template's burn choice, and the saved subtitle choice read back on reopen. [app] (from #203, round 1) — a test that sets the batch setup state.
- A batch in "auto" language (and a template applied in the editor) asks only for the Hebrew translation pack: on mobile data, where the rule does not let it through, an Arabic or Persian video is exported untranslated and flagged (the question is never asked mid-batch: it would stall it). [app] (from #201, round 2) — find the videos' languages before the start, or let the start question offer the other packs.
- One-word subtitles in two languages lay out every word of both on each draw. [app] (from #204, round 1) — lay out only words wider than the line, or cache the heights per cue, style and size.
- In one-word mode with two languages, a word that wraps over most of the frame (a 50-letter link at the largest size) keeps the other language's line off the frame for the whole subtitle. [app] (from #204, round 1) — cap the kept height so both places fit.
- With subtitles split to one word and a translation of fewer words, a spoken word without a translated one is drawn a little lower or higher than its neighbours. [app] (from #204) — keep the translation's place empty there.
- A one-word subtitle wider than the frame wraps on Android and runs past the sides on the web. [web] (from #204, round 1) — wrap it on the web too.
- The home's projects section measures every visible row's date on each recomposition, also on each step of a running batch. [app] (from #162, round 2) — `remember` it by rows, width, density and language.
- The home screen's contrast test compares the inherited text colour only with the page: not with the cards (`surfaceContainer`), and not the title's or the gear's drawn colour. [app] (from #160, round 1) — add the card pair and read the drawn colours.
- An export whose result says "HDR kept" now plays on a TextureView on the done screen (the old player used PlayerView's default surface), so its colours there may differ from the saved file; not checked on a phone. [app] (from #159, round 1) — check an HDR file on a real phone; if the colours are off, play HDR files on a SurfaceView.
- While another app holds the sound for a moment (a call), the result player's button shows Pause and the display is kept on though nothing plays. [app] (from #159, round 2) — for `keepScreenOn` also require `playbackSuppressionReason == NONE`.
- At font 1.5 on a 360x640 screen the done screen's line about subtitles left out of the SRT can start above the fold and end below it. [app] (from #159, round 2) — put it before the "SRT saved" line, or let the video go under it too.
- `backEnabled` on the three result routes defaults to true, so a call in `MainScreen` that drops it would pass the tests. [app] (from #159, round 2) — remove the default.
- The MP3 result player doesn't keep the display on, so a long MP3 stops when the display times out. [app] (from #159, round 2) — keep the display on there too, or don't pause audio in the background.
- Opening a batch folder that holds an unfinished video makes every row taller at once with large text (the equal-height rule); a folder's own name is one line, so long names that differ only at the end look alike; English folder dates of an earlier year are day-first numbers ("9.8.25"). [both] (from #162, round 2) — decide if any needs a change.
- The failed-export screen has no Settings gear (the old failed screen had the header with it). [app] (from #159, round 1) — add the gear to its top row.
- A second template applied while the first one's subtitles are being made stops them without saying so. [app] (from #156, round 2) — say that the run was stopped and offer to continue it.

## CI & tests

- `TwoLanguageWordsTest`'s picture strip asserts nothing and sorts after the 240 pictures the CI log prints. [app] (from #204, round 1) — give it an earlier name or drop it.
- `CLAUDE.md`'s Android build command lacks `bash ci/fetch-bergamot.sh`: the native build stops without it. [app] (from PR #201) — add it to the command.
- The `retina-gpu` run has no guard against re-running a size that an earlier `models-N` already holds with a different file (a registry pin names one release per file). [app] (from PR #103) — a reverse check against the registry's file names.
- The `retina-gpu` tool pins: `tensorflow-cpu`, `onnx_graphsurgeon` and `opencv-python-headless` are not all pinned or needed; `verify_tflite.py` looks at one picture (a classroom frame) at four zooms. [app] (from PR #103) — pin or drop them once a run shows byte-identical models; add a picture with faces of other kinds.
- More GPU model sizes (other ratios and long sides below 1280, e.g. 1080x1350 to 1088x1280 are covered, 720x720 and 2.39:1 portrait are not) and cosmetic clean-up of the run's log. [app] (from PR #103) — add them to the `sizes` default with a new `models-N`.
- The `retina-gpu` run of models.yml installs `tensorflow-cpu`, `onnx_graphsurgeon` and an unpinned `opencv-python-headless` that may not all be needed (onnx2tf's direct flatbuffer path); the check uses one frame of `classroom.mp4`. [app] (from PR #103) — drop the unused tools once a run shows byte-identical output without them; add a second frame (a close-up) to `ml/verify_tflite.py`.
- In `portrait.cjs` a screenshot resets the CDP metrics, so the export-under-the-screen checks do not test what they claim; `fullscreen.cjs` no longer runs the landscape geometry checks in the native full screen (headless ignores the window size there). [web] (from #82) — take the screenshots after the checks, or re-apply the metrics; find another way to cover the native landscape geometry.
- The Android unit-test job sometimes hangs in Gradle for 40 minutes. [app] (from #79) — find the hanging task, and set a shorter timeout and a retry in `pr.yml`.
- The `face-model` data branch is not yet in the branch-deletion ruleset. [both] (from #79) — owner action: add it to the ruleset.
- The new instrumented test does not assert that the drag hit a running bring (`sheetStripKeepsAGateThatIsNotWholeInViewAndLetsTheFingerWin`). [app] (from #73) — assert the pending bring before the swipe.
- The comment above `resample.cjs` in `ci/web-tests.sh` still describes the subtitle guards. [web] (from #75) — describe the resampler only.
- No `sheet2.cjs` test for the merged "+N" line (reduced and fast notices together). [web] (from #75) — add the case.
- No tests for a replaced mobile-data question, `pump()` calling `hebrewInstalled`, or the `hebrewSwitch` effect. [app] (from #77) — add JVM or instrumented tests.
- `iosmem.cjs` now waits up to 5 s for the released player to settle, so a release moved late (into a timeout, after the analysis' decoder starts) would still pass. [web] (from #107) — check `src` is gone once right after `.analyze` appears and poll only for `networkState === 0`.

## Long video: found in review round 2, not fixed in the PR

- POST_NOTIFICATIONS is never asked for in the subtitles path. Ask it from the long-run card's Continue.
- The service and its notification also run for short runs.
- The `onSpeed` lambda keeps the closed editor in memory until the run ends.
- A model that is only temporarily missing deletes the journal; it should keep it for a while.
- Language edge cases on resume (auto language, language set after the start).
- A run that failed in the background disappears without a message to the user.
- Two projects of the same video share the sound file and the journal. If every foreground service type is refused, the app can crash with `ForegroundServiceDidNotStartInTimeException`.


## Hebrew Fast tier: not evaluated

Frozen: the evaluation needs runners strong enough, so nothing here is to be done until they exist.

- The Hebrew Fast evaluation (`.github/workflows/hebrew-fast-eval.yml`) could not run: `ivrit-ai/eval-d1` and `ivrit-ai/eval-whatsapp` are gated datasets on Hugging Face and need a token. Both sets read 0 clips, so nothing was measured and no Hebrew Fast tier is offered (the screen says a faster Hebrew model is not available yet).
- To decide it: the owner adds an `HF_TOKEN` Actions secret (read access, accepted dataset terms) and passes it to the eval step; then run the workflow again. Candidates found: `imvladikon/whisper-medium-he` (Apache-2.0, has `ggml-hebrew.bin`), `itayinbar/Ozen-v1` (Apache-2.0, based on whisper-base). The rule stays: within 2 points of Standard on every set, redistributable licence, a ggml conversion that can be repeated from a pinned revision.

## Long video: found in review round 3, not fixed in the PR

- N1: `ensureSound` on a closed editor may delete a sound it did not decode, or the key of the run that is going.
- N3: a MediaStore URI gives `modified = 0` in the sound's key (the key then changes only with the size).
- N5: the 16-bit file rounds the samples of short videos (inaudible, noted in the PR).
- N6: `SubtitleJobs.start` ignores a changed model or language of a run that is going, and drops a finished result nobody picked up.
- N8: the `AudioDecoder.locks` map is never pruned.
- N9: the language a resumed run detected can differ from the first run's.

## Long video: found in review round 4, not fixed in the PR

- N3: an unclaimed finished single-pass result is dropped when another run starts.
- N5: batch editors never call `markClosed`, so their sound keys stay held (`SoundCleanup.hold`) until the process ends.
- N6: the export and a run's sound are not held during the sweeps.
- N8: `ModelRegistry` should accept unpinned files only for the two legacy packs.
- N9: an old stock-model install is never hashed again against the new pin.
- N10: the 16-bit quantization (see N5 of round 3).
- N11: `SpeedTestSheet` writes Compose state from `Dispatchers.Default`.
- The chunk join can still lose a repeated word in a rare case: with a repeated vocabulary and words missing in one chunk or misheard, a word at the very edge of a window can be paired with another spoken copy of itself (about 1 word in 1000 in the random test with 10% missing and 30% misheard words; none without that noise).

## Editor sheet glide (PR #86): found in review, not fixed in the PR

- Round 1, N4: the stage jumps once when `layout.half` toggles at rest. Fix: `snapTo` the new layout's position for the current height first.
- Round 1, N5: the test's tool switch does not go through `openGroup` or `deselect`.
- Round 1, N7: the ContextBar expand/shrink clips its shadow, and `tlH` recomposes the timeline every frame.
- Round 2, N4: the reduced-motion sheet test allows the old size for the first 3 frames.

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
- N33: the pack text "faster on most newer phones" (`ModelsUi.kt` `packDesc`) shows on every phone. [app] (from #88) — show it only when the phone has the i8mm kernels (needs `ModelManager.i8mm` without waiting for the native library on the main thread).
- N34: no Compose test that the Hebrew card decides again when the tier pick changes. [app] (from #88) — add an instrumented test (needs an emulator run).

## Allo Hebrew 1.006 (PR #100): found in review, not fixed in the PR

- The landing page's `web/public/home/fonts/allo-hebrew.woff2` is now the full 830-glyph font (657 KB, preloaded) instead of the old 128 KB subset (opsz pinned at 14, Latin + Hebrew ranges); with opsz in the file, headings also take the opsz-32 design. [web] — subset it again: `fontTools.varLib.instancer <woff2> opsz=14`, then `pyftsubset --unicodes="U+0020-007E,U+00A0-00BF,U+00D7,U+05B0-05C3,U+05C7,U+05D0-05EA,U+05F0-05F4,U+2010-2014,U+2018-201A,U+201C-201E,U+2020-2022,U+2026,U+2032-2033,U+20AA,U+2190-2199,U+FB1D-FB4F" --layout-features='*' --flavor=woff2` (about 169 KB).
- In the font itself, the Yiddish ligatures װ ױ ײ (U+05F0–05F2) have one letter's advance but two letters' outline, so they overlap the next character. [app, web] — fix the advances in the font source (1.007).
- Bold, large Hebrew is wider in 1.006 (headlines +3%, display styles up to +7%); a one-line title near its limit may cut off earlier. [app] — check headings in the next beta's screenshots.
- Size: the app's TTF grew from 1.33 MB to 1.89 MB (APK about +0.2 MB; the web app loads the TTF too, about +0.2 MB compressed). [app, web] — accepted for now.


## iPhone memory and the killed-page note (PR #102): found in review, not fixed in the PR

- The Ready screen's first-frame grab (`grabFrame` in `TemplatePreview.tsx`, via `useFrame`) keeps loading its hidden `<video>` for up to 8 s after Blur is tapped. [web] — give `grabFrame` a cancel called from `useFrame`'s cleanup.
- Detection started from inside the Editor (a home tool, a rerun) keeps the Editor's `<video>` loaded during the analysis. [web] — pause and release it while detecting, then restore.
- `crashmark.ts` clears the note on `pagehide` even when `persisted` (bfcache); a restored page then runs with no note. [web] — clear only when `!e.persisted`, or mark again on `pageshow`.
- A duplicated or session-restored tab copies `sessionStorage` and can show a false "the browser closed the page" message. [web] — ignore the note on `back_forward` navigations or store a per-page id.
- The note's key is fixed (`onit.analysis.running`) while release and beta share an origin. [web] — use `storageKey('analysis.running')`.
- `new Date(n.at).toISOString()` in `app.tsx` throws on a corrupt out-of-range `at`. [web] — validate `Math.abs(at) < 8.64e15` in `takeInterrupted` and test it.
- Template / batch analyses and the export step of "save now" leave no note. [web]
- Not verified on WebKit: whether `sessionStorage` survives a killed tab in Safari / Chrome iOS. [web] Needs device.
- `web/tests/iosmem.cjs`: the "no tiles in Normal" check can never fail (the only tiles log is "tiles stopped"); the "reload leaves no note" check passes even without `pagehide`; a small click race at lines 104-109. [web] — assert on a tiles-started log or tile counters; drop the first; catch the click and wait for the next screen.
- A corrupt MP4 failing with "Array buffer allocation failed" now shows the out-of-memory text. [web] — accepted.

## GPU model sizes pipeline (PR #103): found in review round 3, not fixed in the PR

- `ml/verify_tflite.py` counts faces per stride, not per anchor size: at 12 sizes the 512 px anchor (and at the 8 tall portrait sizes the 16 px anchor) has no reference face, so a model with only that anchor slot broken would pass. [ci] — require ≥3 anchors ≥0.35 per (stride, anchor) pair, add a zoom where the face is ~0.8 × the short side, extend `VERIFY_BREAK` to single anchor slots.
- `verify_tflite.py` skips the name-vs-shape check when the file name has no `-WxH`. [ci] — exit 1 instead.
- A `retina-gpu` run from a branch other than `develop` builds and checks, skips publishing and ends green. [ci] — print a `::notice::` that nothing was published.
- The release-exists check sees a draft release as free (404), and `models.yml` has no `concurrency:` group. [ci] — low risk (`overwrite_files: false`); add a concurrency group.
- More default sizes worth adding: 640x480 / 480x640, 736x480, 640x352. [ci]

## GPU models on demand (PR for `fix/gpu-any-size-v2`)

- The extra GPU models (`gpuModels`) download without a tap when the network rule lets a download of their size start (Wi-Fi, or mobile data under the user's limit), unlike the packs ("nothing downloads without a tap"). [app] — decide with the owner whether a first-use hint or a Settings > Models switch is wanted; they are not listed in Settings > Models or in the storage figure (they go with "delete the face pack").
- A failed on-demand download is tried again only after the app is restarted; a device on mobile data above the user's limit never gets the file. [app] — retry after a network change.
- Not run on a real GPU: the 22 models are verified against the ONNX model on a desktop (TFLite interpreter, per anchor level), not on a phone's GPU delegate; the trust check (3 frames agree with the CPU at the same input) is what guards each shape on a device. [app] — run one clip per family on a phone and read the stats line (`gpu` and its ms).
- Tiles, crop re-checks and the verify crops stay on the CPU unless a tile's shape equals a model's. [app] — measure whether more shapes are worth adding.
- Shapes outside the 22 (e.g. 720 x 720, 2.39:1 portrait) still run on the CPU with "no GPU model for this frame size". [app] — add them to `sizes` with a new `models-N` and pin them in the registry.


## GPU models on demand (PR #104): found in review, not fixed in the PR

- Extra GPU models download without a tap, also on mobile data under the default rule, which contradicts README ("after a tap") and `ModelDownloads`; GitHub sees when a shape is needed. [app] — owner to decide: Wi-Fi only (`net == UNMETERED`) or a Settings switch; update README line 5 either way.
- GPU trust (`agreed`/`strikes`) is shared across shapes; no frame can reach two shapes today, but adding a model that pairs with an existing one (e.g. 1280x704 next to 960x544) would let a new shape run unchecked. [app] — keep trust per shape or reset on shape change; add a test that no frame routes to two registry shapes.
- `GpuModels.file()` hashes on detection threads; a file deleted between `isFile` and open throws into the worker and fails the analysis. [app] — catch I/O errors and return null.
- READY state isn't rechecked after the file is gone (pack deleted): the GPU turns off until restart and the model is never fetched again; a download running during a pack delete puts the file back. [app] — check `isFile` for READY, clear state in `ModelStore.delete`, make the download cancellable.
- Extra models are verified once per process (the face pack before every analysis). [app] — verify again in `GpuFaceNet.create` or hash in `open()`; also check the input tensor shape and anchor count in `open()`.
- Stats: "downloading" can come from another shape's download; a held-back or failed download shows "no GPU model for this frame size"; `side` shows 1280 when the GPU runs at 960. [app] — reason from this video's shape; report the real fine-pass side.
- Tests: no end-to-end `detect()` test with a fake GPU (exact CPU input, `want` order, `onGpu`), none for `file()` under concurrent delete, none for a mid-analysis download keeping the trust check. [app]
- `Downloader.fetch` doesn't recheck the network rule mid-download (Wi-Fi → mobile with "Wi-Fi only"). [app]
- On device: run a 4:3 and a 1:1 clip in Extended mode and read the stats line (coarse skip and tiles now apply to more shapes); check memory on a 4 GB phone (a 1280x1280 input buffer is ~20 MB per worker). [app] Needs device.

## Web UI redesign, phase 1 (`feature/web-ui-phase1`): left for phases 2 and 3 and for the app
- The web's top bar and small icon buttons are 34 to 44 px, the redesign's touch target is 48 px; the top bar needs its re-layout first (five controls and an overflow menu). [web] — phase 2, with the status strip.
- The detection notice pill over the video (`DetectionNotice.tsx` `PILL_LINE`) and the BETA tags on the logo are under 13 px; the notice moves into the status strip in phase 2. [web] — raise to 13 px there.
- Accent palettes (Settings) can still recolor the primary button; the redesign has one palette (coral). [web] — phase 3 (settings): remove the picker, keep dark / light / system.
- The group bar is 60 px (`SHEET.groups`, shared with the app's `EditorSheet.kt`), the redesign says 64. [both] — change both constants together when the app follows.
- Alert rows, the coral text links and a few cards still use the old coral accent for emphasis (`.alert-row.strong`, `.model-state.used`, ...); the redesign uses warning / danger colors with an icon. [web] — phase 2 (status strip) and 3.
- The export sheet still carries its own watermark and bleep summary rows as before; the read-only links to the Picture > Watermark tab and the Subtitles list's bleep fold are phase 2. [web]
- The app has no 5-group bar, group palette or single tab row yet (rows `gap-app` in `docs/parity.md`). [app] — the follow-up PR.
- Web, from PR #109 review: phone Faces panel order (the faces list sits below the "Add blur" card; render the list first). [web]
- Web, PR #109: light-theme face badge contrast is 2.49:1 (`.face .badge`; use #fff in light). [web]
- Web, PR #109: tests that now loop over nothing (`panels.cjs` ~219, 240, 244, 309, 326, 330; `parity.cjs` ~156 `toStyle` ignores its part): patch them to run `[null]` / open `.sub-fine`. [web]
- Web, PR #109: `settings.cjs` reads the `--primary` variable through a probe element instead of a drawn element. [web]
- Web, PR #109: the 8 copies of the "open Picture > Watermark" test snippet become one helper that asserts the tab on phones. [web]
- Web, PR #109: `.sub-fine > .caption.tab-name { display: none }` hides the style headings on phones. [web]
- Web, PR #109: the subtitles alert dot differs from the on dot by color only. [web]
- Web, PR #109: timeline face-lane labels are clipped (13px text in a 14px lane). [web]
- Web, PR #109: two coral filled buttons on one screen (for example "זהה פנים" and Export). [web]
- Web, PR #109: reduced-motion freezes spinners. [web]
- Web, PR #109: leftovers: empty media block (`styles.css` ~1054), duplicate `--text-2` (~128-129), stale "six groups" / "branding" comments, unused `'בטל'` i18n key. [web]
- (web, from PR #109 review round 2) `.chip.on:not(.preset)::before` adds the ✓ to `.chip.fx-card` / `.chip.font-card` (`StyleCards.tsx`), so the grid row grows on every pick (78→95px, 60→79px) — exclude those cards or position the ✓ absolutely.
- (web, from PR #109 review round 2) bleep tone segment (`EditorTabs.tsx` ~745) and watermark Text/Logo `mark-seg` (~285) and the watermark position grid (~325) have no `role=radiogroup`/`radio` + `aria-checked` and no ✓; selected differs by a thin ring only — add them and a ✓ for `.seg button.on`.
- (web, from PR #109 review round 2) chips without `aria-pressed`: `TemplateEditor.tsx:130`, `Speakers.tsx:62-64`, `TemplatePicker.tsx:101`.
- (web, from PR #109 review round 2) `panels.cjs:240` `withBlurSelected` no longer runs `check()` for the faces group (manual blur, privacy group) — loop over `subs.length ? subs : [null]` (priority among the vacuous-loop item above).
- (web, from PR #109 review round 2) the "Add blur" card lost its `<h3>טשטוש ידני</h3>` (`Editor.tsx` ~1631); on a phone before detection the title "פנים" shows twice; `.seg button` is 40px (target 48); the collapsed Look summary shows only the mode (a low saved strength stays hidden — show it in `.more-val`); no test at 320x640 where alert cards are 13px (add to `pins.cjs`); `docs/parity.md` bleep-words row still says "Subtitles > Bleep words" (now "צפצוף").
- Web, PR phase 2: tiles of the first detection appear when it ends, not one by one while it runs. [web]
- Web, PR phase 2: playing the video and detecting at once on a phone with little memory (iPhone): watch for crashes; the killed-page message still covers it. [web]
- Web, PR phase 2: the home hero still says faces are detected and blurred automatically; phase 3 rewrites the home. [web]
- Web, PR phase 2: the three alert cards keep the 12px exception at 600px height (`.lost-bleeps`, `.mask-warn`, `.sound-error`); move them. [web]
- Web, PR phase 2: the quick "save straight away" path and the Ready-screen translation switch are gone; a template's translation still runs when it is applied in the editor. [web]
- App, PR phase 2: the app follows the editor-first flow (see the new `gap-app` rows in docs/parity.md). [app]

## Web UI redesign, phase 2 (PR #110): found in review, not fixed in the PR

- The 150 ms quick save of `blurWanted` is dropped if the editor unmounts within 150 ms of "Turn on". [web] (PR #110 r2, r5) — flush the save on unmount when `blurWanted && !analyzed`.
- `onExport({ blur: analyzed })`: with hand-only blurs or an unfinished detection, the Done screen leaves out the face count and the "review faces" note, unlike the parity row and the `ExportJob.blur` doc. [web] (PR #110 r3, r4, r5) — pass `blurOn`, or fix the parity row and the doc.
- After undoing a successful detection with no blurs, the strip says "הזיהוי לא הסתיים", but the detection finished and was undone. [web] (PR #110 r5) — say "הפנים לא נסרקו" in that case.
- An edit made during a first run records `analyzed=false`, so after the run, undoing past it shows "not searched" or "blocked" with nothing running. [web] (PR #110 r4) — mark those steps searched once the first run succeeds, or merge them.
- A template whose detection is weaker restarts a stricter run that the user started, and that run's results are lost. [web] (PR #110 r2) — restart only when the template's choice is stricter, or merge the flags.
- `applyTpl` calls `startRerun` without `startDetect`'s `following` guard. [web] (PR #110 r2)
- The status strip's `blocked` has no `role="alert"`. [web] (PR #110 r1) — add the role.
- A hand blur still being tracked when the first detection ends with different frame times (`!sameFrames`) is applied with the old frame indices. [web] (PR #110 r1) — check whether `frameTimes()` and the detection's times can differ (variable frame rate, edit lists).
- Parts of the removed Analyzing screen are not carried over: the "slow on this browser" WebGPU note, the stats panel's `{type:'probe'}`, the "keep the tab open" text. [web] (PR #110 r1)
- Leftovers: `const inc = (x) => x` (Editor.tsx ~768); an orphan comment about `wantedBefore` (~167); `innerHeight` read during render (~1238, ~2020); `ci/web-tests.sh` comments still describe the check screen. [web] (PR #110 r1, r5)
- Wording: "מעמיק" is "Thorough" in `flow-en.ts` but "Deep" in `docs/parity.md`; `DetectControls.tsx` still says "רגישות" / "הכי רגישה" under "מידת זהירות". [web] (PR #110 r1)
- Tests: `pins.cjs` variants cut and clone Preact-owned caveat nodes; blurwanted.cjs part 5 does not check the "no new faces" branch was taken; no test covers a first search that changes nothing, the first-run hint with a sound-error card at 360x640, or 320x568 with the new small-screen CSS. [web] (PR #110 r1–r4)
- Looser layout thresholds in `panels.cjs` (alert body 100→74, 30%-video check skipped with a caveat, panel body 20 px at ≤400 px) and `pins.cjs` (panel 36 px, timeline 50 px at ≤560). Layout only; alert cards are still checked in view. [web] (PR #110 r1)
- On a phone the "Template" button is an icon only. [web] (PR #110)

## Web UI redesign, phase 3 (PR #111): found in review, not fixed in the PR

- Phone editor top bar: the grow spacer was replaced by `.top-title.grow`, hidden at ≤440px, so the export bar packs next to Back with a 70–80px gap at the end. [web] (PR #111 r1) — keep a spacer or `margin-inline-start:auto` on `.export-bar`.
- The project name in the editor bar renders only when `narrow` and is hidden ≤440px, so it never shows on phones or desktop; the PR text and the parity row disagree. [web] (PR #111 r1) — fix the code or the doc.
- The home alert names only the newest unfinished project; others (or one inside a collapsed batch folder, whose header shows no status) rely on their pill, and the list is loaded once at mount (a batch item still processing can show unfinished). [web] (PR #111 r1) — show a count ("N projects: faces not blurred yet") and a folder status.
- `FirstModelCard` retries a failed `ivrit` download without cancelling the failed job (unlike `useHebrewModel()`), and shows no failure message. [web] (PR #111 r1) — cancel the failed job first and show the error.
- homethumb.cjs: the `.settings-sheet .models-sheet` assertion runs before Models is opened, so it always passes. [web] (PR #111 r1) — check it after opening Models, or drop it.
- Escape in a model's licence view (Settings → Models → licence) closes the whole Models page; Back goes one level. [web] (PR #111 r1) — make Escape close the licence view first.
- The new `gap-app` rows in docs/parity.md link no follow-up issue or PR. [web] (PR #111 r1) — link the follow-up parity issue or PR in each row.
- At 280 px in English the unfinished pill wraps to 4 lines (70 px) on a 61–66 px thumbnail, so the top of "Face" is clipped (the rest still reads "detection didn't finish"). [web] (PR #111 r2) — put the image and the pill in one grid cell so the thumbnail grows to fit, or use a smaller pill font at ≤300 px.
- homethumb.cjs's pill check never opens a batch folder (the smallest thumbnails) and tests only 320 and 360. [web] (PR #111 r2) — add a folder with an unfinished item, open it, and include 280.
- The timeline's zoom -/+ buttons were removed from the web editor (pinch, Ctrl/⌘+wheel and keys remain); the app still has them. [web] (PR #113 r1) — decide whether the app drops them too; docs/parity.md row "Transport" says so.
- `EditorBrand` (the editor's logo and info bubble) still uses the beta logo variant and note that the home header no longer shows, so the beta marker differs between home and editor. [web] (PR #113 r1) — make the editor use the same single "Beta" tag.
- No test covers the beta's Settings rows ("Import from ONIT" and the link to the regular version). [web] (PR #113 r1) — add a test on the beta build.
- A re-run (Add) groups its new faces among themselves only: a new face of a person already in the list stays a separate person until grouped by hand or after Wi-Fi. [web] (auto grouping) — after an Add re-run, group the new faces against the existing people (the reid worker already accepts them) and stay in the same undo step.
- The 120 s cap on grouping includes the model's download, so a slow connection can end it before the comparing starts. [web] (PR #114 r1) — start the timer after the model has loaded, or cache the model beforehand.
- iOS Safari and Firefox cannot tell mobile data from Wi-Fi (`canTellMetered`), so the 38.7 MB model is fetched by the first detection without a tap there. [web] (PR #114 r1) — consider a one-time question on those browsers.
- Test gaps of automatic grouping: the Settings switch (on, off, a stored `off` kept) has no browser test of its own; a batch and a template run with blur are not checked to group; a failed grouping (model file missing) has no test of the quiet note; the rule changing during the editor's own later grouping is only covered on the detection's path. [web] (PR #114 r1)
- Grouping by a tap ("group") ignores network changes: it runs the model fetch the person asked for even if the network turns to mobile data meanwhile (as before this PR). [web] (PR #114 r2) — decide whether a tap should also stop on a change of network.
- The preview's source texture is uploaded at the video's size and only the canvas is capped at 1280 px; a 4K frame could be sampled from a smaller mip level (texture-size LOD). [web] (PR #112 r1) — downscale the upload or pick the level.
- A redraw after a change uses the last frame's media time, not the player's clock, when frames stop arriving. [web] (PR #112 r1) — redraw from `v.currentTime` when no frame came.
- The player's reload (revive) relies on the browser dropping the queued pause event; the state is set by hand and a timer clears the own-pause flag. [web] (PR #112 r3) — drive the reload from one small state machine (idle, reloading, resumed, cancelled).

## Web playback fix (PR #112): found in review round 3, not fixed in the PR

- The keyboard effect captures `playLocked` from its last run (no `playLocked`/`rerunProgress` dependency), so Space or L can play during detection on a touch device with a keyboard; the watchdog then pauses it. [web] (PR #112 r3) — read `live.current.detecting && live.current.coarse` inside `onKey`.
- playback.cjs test 2 lost its "hidden video ≤ 2 px wide, opacity 0" assertion; `elementFromPoint` skips the video (pointer-events none). [web] (PR #112 r3) — bring the size and opacity assertion back.
- `redraw()` waits for the next frame when one arrived < 250 ms ago, so an eye-on change just before a stall keeps the original frame until the watchdog and cover (~2.8 s). [web] (PR #112 r3) — draw at once when `drawnKey` differs from the current state.
- At the 3-reloads-a-minute limit `revive()` shows the notice but doesn't pause (≈500 ms of "playing" with sounds), and Retry does nothing for that minute. [web] (PR #112 r3) — pause in the rate-limited branch and say when Retry works again.
- A seek during a reload (readyState 0) is overwritten by the `currentTime = t` restore on `loadedmetadata`. [web] (PR #112 r3) — skip the restore if `currentTime` changed since the reload started.
- styles.css ~315: the comment says the hidden video has "a real (small) size", but it is back to 1 px / opacity 0. [web] (PR #112 r3) — confirm 1 px is final and fix the comment.

## Web auto grouping (PR #114): found in review round 4, not fixed in the PR

- After a re-run whose own grouping succeeds, Editor.tsx ~1328 marks the key of the older ungrouped blurs as tried although that run never compared them, so they may never be grouped automatically (more reachable with the redo wait). No privacy impact. [web] (PR #114 r4) — mark only when some of `m.added` are left without a person, and key on those.
- "Tried" is tracked per set of ungrouped blurs: after an Undo of a grouping, an edit that changes the set (delete, split) lets automatic grouping run again and bring the undone grouping back (never mixing off and blurred faces). [web] (PR #114 r4) — track "tried" per blur id.
- After an Undo of a grouping the panel says "Grouping into people did not finish"; while grouping waits on redo steps nothing says why. [web] (PR #114 r4)
- `separateOff` in `applyRerun` has unit tests only; the reidwifi off-face check passes trivially if the model doesn't match track 0. Dead `|| false` in reidwifi.cjs:118. [web] (PR #114 r4)
- The "faces found" snackbar is checked only in the tool-sheet layout (above the alert strip or over the sheet's body); in the other layouts it keeps the screen's bottom edge, where it can cover the tab bar or the transport. [web] (PR #113 r3) — arrange it there too.
- Zooming the timeline now needs two fingers, Ctrl/⌘+wheel or keys; there is no single-pointer way (WCAG 2.5.1) since the -/+ buttons were removed. [web] (PR #113 r3) — add a single-pointer control (for example in the timeline's menu or a slider).

## Web calm UI (PR #113): found in review round 4, not fixed in the PR

- The sheet layout effect (Editor.tsx ~2304) doesn't re-measure when the status strip mounts without `blurStatus.kind` changing (sheet=1, reduced, all blurred, then a person turned off), so the timeline stays clipped 98→50 px until a resize. Likely pre-existing. [web] (PR #113 r4) — add `stripInAlerts` to the deps, or observe `.player`'s children.
- The snackbar's `measure` runs in useEffect (first frame at the CSS bottom) and polls every 200 ms, so an alert that appears after it can sit under it for up to 200 ms. [web] (PR #113 r4) — useLayoutEffect, and re-measure on alert or strip mount.
- The snackbar fallback runs while the snackbar isn't rendered (after another edit, or in full screen) and can turn a stale "Found N faces" into a toast; the toast drops Undo. [web] (PR #113 r4) — return early when `histCount.current !== rerunToast.token || full`.

## Web preview and timeline (PR #117): found in review round 1, not fixed in the PR

- The per-minute reload cap is gone, so automatic reloads can loop (a stall, a reload, a stall again). [web] (PR #117 r1) — count reloads in a minute again.
- `reloadBusy` can stay true after a superseded reload, which leaves a loading pill with no retry. [web] (PR #117 r1) — clear it when a newer reload takes over or the tries end.
- The gone-frame path in the paused watch (about line 827 of Editor.tsx) ignores detecting and hidden. [web] (PR #117 r1) — skip it as the playing path does.
- The stale-seek timeout in `scrubTo` can run two seeks at once. [web] (PR #117 r1) — use a token per seek.
- A mouse move with `buttons === 0` keeps scrubbing, `lostpointercapture` is not handled, and `preventDefault` on pointerdown keeps focus in a text field. [web] (PR #117 r1) — end the drag on those and blur the field.
- A click on the mini timeline both seeks and fires `onTap`. [web] (PR #117 r1) — let a seek swallow the tap.
- Add `disablePictureInPicture` and `disableRemotePlayback` on the source video. [web] (PR #117 r1)
- The dropped-frames margin in `previewcover.cjs` step 1 (229 of 480 against 50%) is close to flaky, and step 6 has an unused `const l`. [web] (PR #117 r1) — widen the margin, delete the variable.
- `onVisible` doesn't check `v.seeking`. [web] (PR #117 r2) — add `&& !v.seeking`.
- The src-swallow hook in `previewcover.cjs` leaves `getAttribute('src')` null, so `reloadFails` resets every tick and the give-up path is never tested by it (step 10 uses a bad source instead). [web] (PR #117 r2) — reset only when `readyState >= 2`, or have the hook keep the attribute.
- A user seek to exactly 0 (≤0.05 s) during retries is ignored (Editor.tsx:785 / metaHandler treat 0 as no time). [web] (PR #117 r3) — record user seeks explicitly (scrubTo, the fullscreen bar, a seeking listener while reloadBusy).
## Web phone bar (PR #115): found in review round 1, not fixed in the PR

- Beta, `sheet=0` editor at 320 px: the top bar overflows (scrollWidth 324). The `.exp-label` rule at styles.css ~1750 overrides the `@container` rules at ~877-880 that hid the label. [web] (PR #115 r1) — hide `.beta-mini` or collapse the label under ~340 px.
- With the original view on and the guides menu open, `.orig-badge` (z 9) covers some guides-menu buttons. [web] (PR #115 r1) — `.screen:has(.orig-badge) .safe-float { top: 40px }`.
- ⋮ menu keyboard: focus does not move into the menu on open, focus is lost after an item is activated, and `aria-haspopup` is paired with `role=group`. [web] (PR #115 r1)
- The guides menu cannot be reopened while the guides are on (only off/on from ⋮), and it has no Escape. [web] (PR #115 r1)
- Tests: sheet2.cjs and phonefeedback.cjs assert ≥40 px but the promise is 44; calm.cjs uses a fixed `waitForTimeout(600)`, a flake risk. [web] (PR #115 r1)
- Stale docs: the parity.md "Home layout" row still mentions the six quick tools and the chip, and the removals should use `differs`, not `gap-app`; the sound.cjs:2 comment still mentions the MP3 tool. [web] (PR #115 r1)

## PR #116 r1: not fixed in the PR

- A transient YuNet fetch failure during the preparation carries into the run as reduced (`analyze.worker.ts` `bootFor`). [web] (from #116) — boot again when the prepared YuNet bytes are null.
- A YuNet worker can be orphaned when the GPU session creation throws (`detector.ts` ~188), and a stale prepared boot is not closed on a key mismatch (`analyze.worker.ts` ~137). [web] (from #116) — close both.
- The `startup.lap` module global mixes the warm boot's marks into a run's marks. [web] (from #116) — cosmetic: give each boot its own lap function.

## #118

- `styles.css` (end, the alert-cards block): with cards and no panel the timeline gets `flex: 1 1 0` and shares the room with the video, so the video changes size when switching between the panel and the timeline (against the comment near line 857). [web] (from #118) — give the timeline a basis that does not count in the video column's minimum.
- `styles.css` (end, the alert-cards block): the side has `max-height: none` and `min-height: 0` and the cards cannot shrink, so the contents run past the side's box and the page scrolls instead of the cards scrolling inside. [web] (from #118) — add a comment; the old comment near lines 926–928 now says the opposite.

## #119

- `tasks.cjs` ran only with the tool sheet off at first; the sheet-on cases of the warning layout (360x640, keyboard up, "+N" list open) are in 3b now, but the other sizes (390x844, 412x915, 360x560) and the panel-closed state of the old layout are not covered. [web] (from #119) — add them.
- With the keyboard up and alerts showing, the task strip (and its Cancel) is hidden so the alerts keep their room; a task cannot be cancelled while typing. [web] (from #119) — put a one-line task into the alert strip's header instead.
- The "off" line and its "הפעל" button are hidden while any task runs (the warnings are not). [web] (from #119) — show the button inside the strip, or after the task.
- The template task's hint repeats the percent (the big number and the hint). [web] (from #119) — drop the hint's percent.
- The download task is always in the Subtitles colour, also for a face or sound model. [web] (from #119) — colour by the model's feature.
- `role="status"` on the strip announces every percent tick to a screen reader. [web] (from #119) — make the number `aria-hidden` and announce the phase only.
- `pins.cjs`: the template card's budgets are easier than the real card since its bar and Cancel went. [web] (from #119) — tighten the numbers.
- The old layout (tool sheet off) gets room for a task's line from `--strip-extra` (56 / 8 px) and a smaller minimum for the panel, not from a measure like the tool sheet. [web] (from #119) — measure it there too.
- (#119, round 2) The old `.player > .task-list` selector in `styles.css` (~1310) matched nothing once the list moved into the strip; it is gone now, but check for other selectors that name the list as a child of `.player`. [web] (from #119)
- Escape on the "+N" list also reaches the editor's own Escape handlers (it may deselect a blur or close the panel). [web] (from #119) — stop the event when the list is open.
- The raised "playback resumes" pill (`.play-hint`, bottom 28 px) overlaps `.preview-stalled` (the overlap is older than #119: the pill was already over it at 10 px). [web] (from #119) — stack them or hide the pill while the stall notice shows.
- The "+N" list can land over the top bar (Export, back) or the tool panel (it closes on an outside tap). [web] (from #119, round 3)
- When the "+N" list scrolls, its first row can show cut at the top edge (tool sheet off, 360x560). [web] (from #119, round 3)
- `setInterval(go, 400)` re-places the list while it is open, so changes show up to 400 ms late. [web] (from #119, round 3) — use a `ResizeObserver` on the strips instead.

## #121

- The card briefly reappears when a delete finishes: `syncHidden()` runs before the list is read again. [web] (from #121) — filter the finished id out of the list state at once.
- If `deleteProject` throws, the project stays hidden and the toast stays. [web] (from #121) — show it again with a message, or retry.
- Undo during a `pagehide`-triggered commit still deletes (a window of milliseconds). [web] (from #121)
- `DeleteSheet`: the async `popstate` of its own `history.back()` can close a sheet opened right after. [web] (from #121)
- Focus after the confirm falls to the body; the toast's progress bar restarts at 6 s when the home comes back; the toast's z-index (35) is above sheets and pages. [web] (from #121)
- `snapshot()` in `Editor.tsx` should check `drawnIsCurrent()` explicitly. [web] (from #121)
- **Priority (privacy-adjacent).** `thumbStamp` is not tied to the picture: an old build in another tab could write an unstamped thumb under a kept stamp. [web] (from #121) — stamp with a hash of the picture (or store the picture and its stamp together).
- The snapshot retry rewrites the project's state up to 30 times over 45 s and bumps its last-edited time. [web] (from #121) — retry only the picture, without touching `updated`.
- `homedelete.cjs`: "come back: still hidden, still undoable" after opening a project meanwhile is not tested. [web] (from #121)
- Two windows write the tombstone list with a read-modify-write on localStorage, which is not atomic (two deletes in the same millisecond can drop an entry; the entry's project then stays). [web] (from #121)
- `projectdelete.ts` `writeTombs`/`dropTomb` read-modify-write: a stale write from another window can re-add an entry that Undo just removed, so other windows delete the project 11 s after the original delete despite Undo. [web] (from #121)
- Delete, Undo, delete again: another window's old timer finds the entry too young and sets no new timer, so the project stays hidden there and is not finished if the owner dies (the next load or storage event finishes it). [web] (from #121)
- If the owner's `deleteProject` throws, the toast and Undo stay but another window deletes after 11 s, so a later Undo seems to work while the project is gone. [web] (from #121)
- If localStorage writes fail, no entry is written and the owner's re-check cancels every delete (the card comes back after 6 s). [web] (from #121)

## #122

- The squeeze's steps do not shrink in the stated order: at 360x740 with both caveats at 130% and the panel open the video is 0 px while the panel keeps 148 px by its flex basis, the page scrolls 14 px and the bar of groups is at 720 to 754 of 740 (fragile on font metrics). [web] (from #122)
- The alert strip's bring-back fires on any alert going away, not only the one that pushed the gate out (the app's rule is the same wording, `docs/parity.md` says "both"). [web] (from #122) — decide whether to tie it to the pusher on both platforms.
- `pickBring` prefers the topmost waiting arrival, not the newest. [web] (from #122)
- `sheet.cjs` (cap-new-alert, the "alert only went away" check) was relaxed to allow the bring-back move. [web] (from #122) — dispatch a wheel or touch event on the strip before it, to keep the strict check.
- Tapping the Faces group while Whisper runs starts preparing the detector again (`Editor.tsx` `pickGroup`). [web] (from #122) — skip preparing while speech runs.
- The squeeze forces up to 4 layouts per DOM change while cards are up, and takes step 1 at normal text with 3 cards at 360x640. [web] (from #122)
- The squeeze's step 3 shrinks the alert cards' buttons to 28 px, below the 44 px target. [web] (from #122, round 2)
- **Priority (privacy-adjacent).** The squeeze's step 3 hides `.pill-ic`, including the subtitles group's alert or busy dot, so a subtitles error is not flagged on the bar of groups while the layout is squeezed. [web] (from #122, round 2) — keep the dot visible at step 3.
- `squeeze.ts` `crowded()` ignores the selected subtitle's `.ctx-bar`, so card 1 covers it by about 41 px at step 3 (older than #122). [web] (from #122, round 2)
- The last squeeze step leaves the video at 0 px and hides the play controls until a card goes. [web] (from #122, round 2) — usability: a smaller last step, or collapse something else first.

## #135

- Desktop lost typing in every row: a line must be opened (a tap) before its text can be typed. [web] (from #135) — decide if a wide screen keeps text boxes.

## #125

- The faces "Found N faces / Undo" toast can cover the last task row when the "+N" list is open with several rows. [web] (from #125)
- `StatusStrip.tsx:82`: the 250 ms poll leaves up to ~200 ms where the alert strip is clipped before the open "+N" list closes. [web] (from #125) — a ResizeObserver on `.alert-strip` for an immediate close.
- `StatusStrip.tsx:30`: `al.clientHeight > 0` would miss an alert strip squeezed to 0. [web] (from #125) — check for an `.alert-row` instead.
- `tasks.cjs` 3e "tasks then alert": `alertUp()` taps a face, which closes the list by itself, so the poll-close path is not exercised in CI. [web] (from #125) — raise the alert without a tap.
- `homestamp.cjs`: the close-up thresholds depend on the 96 px output width. [web] (from #125) — measure the detail at the grid size instead.

## #127 (play while faces are searched for): nits of review round 1

- A re-run after a first search that found 0 faces shows the original frames with no label (the video counts as searched; the status strip says a detection runs): decide whether it should be labelled like a first search. [both]
- On an iPhone the OS media controls can resume the locked player: the original under its label, it only adds decoder contention. [web]
- `containerFps` stops listing the packets only when the next packet arrives after 8 s (a packet that never comes keeps it waiting). [web]

## iPhone memory: the low-memory profile (`fix/web-ios-detect-memory`)

- Not run on a real iPhone: the profile is checked in Chromium with an iPhone / iPad user agent (CPU path). The GPU path on iOS 26's WebGPU (the detector's GPU buffers, the check's CPU session, the spare workers) can only be measured on a device. [web] Needs device. — read the stats line and the device report on an iPhone 16 Pro with a 33 s 1080p clip; the page's `low-memory profile:` log line says the level.
- No checkpoint: a page the browser closed under a detection starts again from the beginning (at the lighter level 2). Resuming from the faces found so far needs the detection to save its tracks as it goes. [web] — save the finished frames' detections to IndexedDB every N seconds, offer "continue" on the home screen.
- The whole sound is read to one 16 kHz mono buffer (64 KB a second: 2 MB for 33 s, 38 MB for ten minutes). Fine for a phone's clips; a very long video would need windows read on demand. [web]
- Settings > Models still lets an iPhone download the Hebrew pack (763 MB); it never runs there. [web] — hide the pack on iOS or say so on its row.
- The low-memory profile's frame decode is mediabunny's own (at most 4 frames queued); a shallower queue would need a library option. [web]

## iPhone playback (#129, `fix/web-ios-playback`)

- A change of the preview's size (the box it fills crossing a 160 px step) empties the canvases at the commit: one frame of black, and a snapshot taken in that window is black. [web] (from #129) — resize the canvases in the same task that redraws them (set `width` in `draw`, not through the JSX attribute).
- `layerClean.move` caches the picture's transform for the one canvas element it knows; a canvas that is mounted again (a remount of the picture) would keep the old transform until it changes. [web] (from #129) — reset `layerClean` when `canvas.current` changes.
- `iosplay.cjs` once saw 1280 px canvases when `.view` measured 0 at the first render; the size now falls back to the last measured width (then the window's), but the cause of the 0 (a hidden editor at the moment of the first draw?) is not found. [web] (from #129) — log the `.view` size when a canvas is over the cap.
- `CutTab.tsx:78`: the "סיים כאן (%s שנ׳)" label still uses the lagging `p.time` (display only; the cut itself uses the player's time). [web] (from #129) — show the length from `p.now()`.
- `Editor.tsx:166`: before the picture is measured the size falls back to the window's width, which on a wide desktop is 1280 until the first measure. [web] (from #129) — harmless (one draw), or start from the first measure.

## #128 (low-memory profile): found in review, not fixed in the PR

- `markAnalysis` is set before `findFaces` waits in `heavy()`, so a kill while the face job only waits for a speech job (and an iOS background eviction) counts as a detection kill and steps the next run down. [web] (from #128) — mark when the wait is over, and clear the note when the page goes to the background.
- A good level 2 run clears the kill flag, so a device where level 1 is killed alternates kill and success; a selfie run that ends well clears it too. [web] (from #128) — decay the count (one step down per good run) instead of clearing, and only a Normal/Extended/Fast run counts.
- `deviceMemory` is rounded and capped by browsers: most 6 GB Android phones and 4 GB laptops are in the profile (more detections marked partial, never silently). [web] (from #128) — decide whether the 4 GB rule should be iOS-only plus the kill flag.
- `SpeechUi.tsx:60`: with the automatic language `spokenLanguage()` is the app's language, so the iOS Hebrew note shows for an English video on a Hebrew UI. [web] (from #128) — show it only when Hebrew was chosen, or say "Automatic is Hebrew here".

## #131 (low-memory notices): found in review, not fixed in the PR

- `analyze.worker.ts`: a reduction "forced for a test" (localhost only) is counted as slow in `reducedBy`. [web] (from #131) — give it its own reason or leave it out of the count.
- `lowmem.cjs`: the export-footer check compares only the first 40 characters of the card text, so a change later in the sentence would not fail it. [web] (from #131) — compare the whole text.
- `lowmem.cjs` "wait" subtitles case: `!(await p.$('.subs-run, .speech-run, .subs-progress'))` may match no real selector (so it always passes), and `.subs-create` being present only proves idle if it is hidden while a run is going. [web] (from #131) — assert on the real running element (or that the create button is enabled again and the strip has no speech task).
- `lowmem.cjs` both "wait" cases (subtitles and template) depend on the `walk.mp4` detection still running when the subtitles are queued; on a fast runner it could finish first and the wait task never shows (flaky). [web] (from #131) — pin the detection's pace in the test (a `?detect` pace option or a delayed model route).

## #133 (lighter preview in crowds): found in review, not fixed in the PR

- `finalTracks` has no time budget: tracks are only switched off after a post that took more than 400 ms (the next posts). [web] (from #133) — give the tracker a budget, or estimate the cost before the first slow post.

- #138: `calm.cjs` no longer checks the strip's layout during the engine phase (it waits for the faces step before measuring); add a layout check of the "טוען את מנוע הזיהוי… n/2" line to `engstart.cjs` if cheap.
- #138: a device with no `deviceMemory` that is not iOS (Firefox on Android) counts as normal, so a CPU-only warm pool can sit beside Whisper there.
## iPhone crash 2 (`fix/web-ios-crash-2`: the filmstrip and the prepared detector give way to faces and speech)

- The editor's `audio.worker` (made per file for the voice change and the bleeps) is alive from the start of the editor and holds its runtime while a detection or a speech recognition runs. [web] — create it on the first sound request on a low-memory device.
- Other workers started by the person (people finder, camera-motion measure, speaker split, the sound's processing, the cut-silence pass) are not behind `heavy()`: on an iPhone they can still run beside a detection. [web] — put each behind `heavy()` or disable the buttons while one runs.
- The memory of the speech model on a real iPhone (Whisper base's download, ORT wasm and the audio decode) is not measured; the headless run has no Hub access. [web] — measure on a device (Safari's Web Inspector), then decide whether level 2 should apply to the first detection after a speech run.

## Phone feedback 4 (`fix/web-phone-feedback-4`, cleanup `fix/web-stack-cleanup`)

- #147: `follow` (tracking a face) is not brought to the front of the task stack; only `faces` and `engine` are. [web]
- #147: focus still falls to the page when the lead jumps to faces/engine while focus is on a Cancel button, and when the focused card's task ends with 3 or more tasks left. [web] — note the focus before the change and put it on the new front card.
- #147: the touch-action ResizeObserver watches the borders of html, body, `.editor` and `.player`; it may miss overflow inside a fixed-height html in the sheet layout. [web] — check on a phone in the sheet layout.
## iPhone detection memory (`fix/web-ios-detect-mem-2`)

- Not measured: the memory of the WebGPU path on a real iPhone (headless Chromium runs the CPU/wasm path), so the table in the PR is the wasm path's. [web] — measure with Safari's Web Inspector on a device; the detector's GPU buffers and the WebGPU runtime (JSEP) are not in it.
- The second decoder of Extended's tiles (`nativeSink`) is cut to a pool of 2 on the profile, not removed; a lower tile decode size on the profile would need the coverage plan to say it is partial. [web]

## iPhone editor memory (`fix/web-ios-mem-3`)

- `preload="auto"` on the preview `<video>` was not changed to `metadata` on the profile: headless Chromium showed no difference (the element is played and seeked at once anyway), and Safari's first-frame behaviour with `metadata` cannot be tried here. [web] — try on a device (Web Inspector's memory timeline) before changing it.
- The filmstrip on the profile shows each key frame for its stretch (a clip with a long GOP gets few distinct pictures). [web] — a denser strip would need a decode of every frame of the stretch, which is what was cut.
- Fast mode's YuNet stream and the normal detection now run YuNet in the analysis thread on the profile: slower per frame (the pace may mark the video reduced sooner, said as always). [web] — measure on a device whether the GPU path (where YuNet used to overlap RetinaFace) still keeps its pace.

## iPhone GPU memory (`fix/web-ios-mem-4`)

- `getImageData` still returns a new `ImageData` (the frame's bytes, w*h*4) on every detection: the canvas API cannot read into a given buffer. [web] — read from a `VideoFrame`/`ImageBitmap` with `copyTo` into one buffer, or let the GPU path take the canvas as `ImageBitmapSource` (a WebGPU external texture) instead of a Float32Array.
- The padded verify batch (12 crops) is 12x the work of a single-face check when it runs on the GPU; on a frame with one uncertain face it is wasted work (a few ms there). [web] — measure on a device whether two shapes (1 and 12) beat one.
- Only a real iPhone confirms whether one verify shape (and fixed buffers) lowers the GPU process's memory: the shapes and the CPU path's memory were measured, not Safari's GPU memory. [web]
- #146: the `pad` test covers only the CPU path. On the GPU a different batch size can change fp16 results slightly (a borderline verify score could flip). [web] — measure on a device.
- #146: no test compares buffer reuse on vs off (the same boxes per frame). [web]
- #146: the verify comment says "black crops", but after mean subtraction they are flat mid-grey. [web] — fix the comment.

## #145 (line edit): found in review, not fixed in the PR

- Escape's `closest('[role=menu],…,details[open]')` check climbs past the line. [web] — limit it to inside `e.currentTarget`.
- About 9px of the open line shows under the stuck warning in peek (the min body height or the fade). [web]
- `lineedit.cjs` has a no-op line `rows2[2].evaluate(e=>e.isConnected)`. [web] — remove it or assert on it.

## #150 (bleep fold): found in review, not fixed in the PR

- A `setTimeout(50)` waits for the fold's scroll (EditorTabs.tsx). [web] — wait for the layout (a frame or the fold's own event) instead.
- The export sheet shows an empty bleeps row when `lostBleeps > 0` and `bleepN === 0` (ExportSheet.tsx). [web] — hide the row or say what was lost.
- `foldOpen` has no doc comment (Editor.tsx). [web] — add one.

## #151 (iPhone safe detection, breadcrumbs): found in review, not fixed in the PR

- The orphan check can mistake a live second tab for a dead page: the crumb has no heartbeat in the silent phases (grouping and the SFace download, thumbs, CPU session create, the selfie pass, speech session create drops its tick), and Safari suspends background tabs. [web] — touch the crumb from a timer in `crumbWriter` while a job runs.
- `takeCrumb()` and the pagehide `clearCrumb()` can remove another live tab's crumb (localStorage is shared). [web] — only take or clear a crumb of this page (`sid`), or one the note's `at` matches.
- The "בפעם הקודמת הדפדפן סגר את הדף" notice shows on probation runs 2 and 3 and on Selfie runs. [web] — show it once, and not for a mode that does not step down.
- `noteDetectionOk()` counts any good run, Selfie and batch included, toward the three needed on iOS. [web] — count only runs at the lighter level in a mode that was stepped down.
- `noGpu()`'s reason says "forced with ?backend=wasm" on iOS; the speech crumb hard-codes level 1 and the first plan's backend. [web] — say that iOS never uses the GPU, and take the level and backend from the job.
- The iOS device report's placement probe and the people-background segmentation (`templaterun.ts` `forcedBackend`) still use WebGPU on iOS. [web] — decide whether they too go to the CPU there.
- iOS detection is now the standard CPU one (960 px, Fast 640) instead of the GPU's 1280: expect more pace-reduced "partial" cards on an iPhone. [web] — look at the reports from real devices.
- `Editor.tsx`'s `clearAnalysis()` on unmount could be `clearAnalysisIf(noteAt)`. [web]
- The subtitles' sound is still decoded into one buffer, not in chunks (a long video holds all of it). [web] — decode and recognize in windows.
- The memory of detection followed by subtitles was not measured (Hugging Face is blocked in the sandbox). [web] — measure with the iPhone user agent where the model can be fetched, and on a real iPhone.
- The breadcrumb's `word()` lets `/` and `:` through. [web] — allow only letters, digits, space, `.`, `+` and `-`.

## Flaky tests seen on PR checks (#151)

- `subsflow.cjs` "the progress is still shown after Cancel" (seen again on #191: web shard 4 failed twice and passed on the third run; likely cause: after Cancel the test waits for the panel's button, then checks once, without waiting, that the strip, which is another component, is gone, so wait for the strip to go); `sheet.cjs` (shard 3) "cap-new-alert"; `exportstats.cjs` (clipboard). [web] — find the race in each.
- A single `keyboard.press('Escape')` right after a sheet shows can be lost (its key handler is attached a moment later): `bleepfold.cjs` and `lineedit.cjs` now use `F.closeSheet`. [web] — check the other tests that press Escape at once (`grep "keyboard.press('Escape')" web/tests`) for the same pattern.
- [web] The unmasked SRT download has the masked file's name (from #155): add `-unmasked`.

## #161 (original video during the first search): found in review, not fixed in the PR

- With the keyboard up in the layout without the tool sheet, the add-mode banner and the guides menu can be pushed off a very short stage (Back still leaves both). [app] — keep both within the stage.
- Where the label has little room (an English 320 px phone, a short stage) it says only "Faces aren't blurred yet", without "the blur appears when it's done". [both] (round 2) — decide if that is fine.
- `SearchPlayingTest`'s paused readings prove that the picture changed and settled, not which frame it is. [app] (round 3) — also check the player's position.
- When a search ends with other frame times (a file that opens with undecodable frames), the player before it can still report a frame until the new one is on screen: playing, the playhead may jump by those frames; paused at the start, it may move to the first drawable one. Found by reading. [app] (from #163, round 1) — ignore reports of a player that is being replaced.
- `aFileThatOpensWithUndecodableFramesStaysInStep` gives every seek 30 s, and no longer seeks while the players are swapped. [app] (from #163, round 1) — shorten the wait after the first seek, and add one seek right after the search.

## #169 (task cards swiped up and down): found in review, not fixed in the PR

- While a card settles from above (about 250 ms) its invisible part can take a tap meant for the video. It cancels nothing. [app] (round 1) — clip the deck's hit area, or make Cancel clickable only at rest.
- With reduced motion, letting go after a full drag shows the old card again for 150 ms. [both] (round 1) — settle at once when the drag already moved the card.
- The next card's icon animates at rest although it can't be seen. [app] (round 1) — `moves = front || (beneath && busy)`.
- A `Paint` and a gradient are made on every moving frame, and hidden cards are redrawn. [app] (round 1) — `drawWithCache`, and return early for cards that aren't front or joined.
- A single task's card changes tone when a second task starts (`--surface` to `--surface-2`). [web] (round 1) — one surface for both, as in the app.
- `docs/parity.md` says "only the words give a little" past a whole card (the whole card does), and `tasks.cjs` still mentions a sideways swipe and dots. [web] (round 1)
- A finger that catches a card in the last pixel of a non-adjacent jump leaves `left` set, so the next drag that way can show the card it came from. [both] (round 1) — clear `left` where `y` is set to 0.

## #167 (export quality and stats): found in review, not fixed in the PR

- The sound in the size estimate is rough: a silent video with sound effects counts 0; on the web a changed voice, effects or cuts re-encode the sound but the source's bitrate is counted, and `docs/parity.md` says "it is copied". [both] (N6, round 1) — count the bitrate of the sound that is really written.
- A batch doesn't report that the device's encoder changed the size asked for. [app] (N7, round 1) — put the note on the batch's row.
- A VP9 or AV1 source is still told "no difference from the original" and "same format": the codec is reduced to "HEVC or not". [both] (round 2) — pass the source's codec itself and treat any other as changed.
- The sizes under the qualities vanish for 20 to 200 ms on every change of size, shape or codec, and the sheet jumps. [web] (round 2) — keep the last numbers while the codec check runs.
- A known but low source bitrate (under 256 kbit/s) is called "unknown". [app] (round 2) — only 0 or less is unknown; don't take off 128k when there is no sound.
- The 150 Mbps ceiling reads as "scaled down to the size and frame rate". [both] (round 2) — a sentence of its own.
- Variable frame rate: the sheet uses the median interval, the worker the average rate. [web] (round 2) — send the average to the sheet.
- No test has a lowered fps end with a full frames bar, nor a heavy source on plain "High"; `HIGH` in `quality.cjs` is unused; the `ExportFacts` comment on `totalFrames` is stale. [web] (round 2)

## #168 (holes in the blur and the "check these faces" notice): not fixed in the PR

- `BatchMath.lowConfidenceTracks` has no caller outside its test now (the batch flag follows the suspected holes). [app] (round 1) — remove it with its test.
- A face gone for more than 3 s (up to 4 s) gets no guessed cover, only a place in the notice; detections under 0.4 are not used to keep a face through such a stretch. [both] (round 1) — measure on more real footage first.
- A project made before this keeps no list of soft cuts, so its notice treats every cut as hard; in the app and web also after detection is run again (iOS takes the new run's list). [both] (round 1) — take the new run's list.
- With one suspected place, a single tap on Check closes the notice for good, so an accidental tap ends it. [both] (round 1) — mark a place as visited only after the person stayed there or edited, or keep the line until it is closed by hand.
- The hole search runs on the UI thread on every pointer move of a drag or a trim (175 ms on desktop for 5 minutes of video and 294 blurs). [both] (round 2) — wait for the gesture's end, index the blurs by frame.
- Moving a blur's end outward deletes its later guessed boxes (`web/src/lib/tracks.ts`). [web] (round 2) — clip only when the new end is earlier.
- The notice's "covered" counts the blur's soft edge as full cover (at radius 1 the mask is about 26% opaque). [both] (round 3) — count up to about 0.93 of the ellipse in blur mode.
- A hole already seen that grows keeps its key and stays seen. [both] (round 3) — put the end frame in the key, or un-see it.
- A hole covered for half its length is never said, however long the bare rest is. [both] (round 3) — say it when one bare run is over about 1 s.
- When two faces are lost on the same frame and one is fixed there, the next tap on Check lands on the frame the person is already on, so nothing seems to happen. [both] (round 4) — flash or select the spot.
- Two places open at the same frame (rare): Check skips the second until it wraps around. [both] (round 4) — compare the place, not only its frame.

## #175 (the X of a detection reminder): found in review, not fixed in the PR

- `AlertStrip.kt`: an alert with both `onClose` and an opening `text` would draw the X 12 dp past its slot, over part of the arrow. No alert has both today. [app] (round 2) — reach over the end padding only when the X is the last in the row.

## iOS alignment with the Android app (PR #170): found in review, not fixed in the PR

- The iOS table of `docs/parity.md` and `ios/ONIT/Features/Faces/README.md` are out of date: the full-screen button on the stage (`editor-full`), the first-run hint (`EditorHint`), the re-run toast's Undo (`EditorUndoToast`), the speaker colour bar, the same-person Settings switch (`FacesIdentity`), the safe zones' platform pill (`PictureSafeZoneChooser`). [ios] (rounds 1 to 3) — refresh the rows.
- The no-faces panel lost its explaining sentence and "Try extended detection" (the alert strip still offers it). [ios] (round 1)
- `TemplateText.summary` lists "Face blur" for a template with the blur off, as the app does. [both] (round 1)
- `editorOpen` may end false when `onOpenURL` swaps one editor for another (onAppear / onDisappear order). [ios] (round 2)

## iOS subtitles and templates as the app (PR #173): found in review, not fixed in the PR

- A new run that reuses a journal updates the split but not `translateAfter`: "Continue" may translate when the switch is off, or not translate a template's run. [ios] (rounds 1, 3)
- A line added during a recognition run gets the first recognized line's id (`firstID` is fixed at the start): a dialog open on it then saves into another line (undo restores it). [ios] (rounds 2, 3)
- A built-in look renamed in the editor gets its old name back at the next launch (`TemplateStore.reload`). [ios] (round 3)
- With no known language, "Save as template" writes HEBREW + "auto" (the app writes "he"): the editor shows no language chosen. [ios] (round 3)
- After "Continue" with a split, the notice counts the lines before the regroup. [ios] (round 3)
- An SRT import does not reset the project's split, which "Save as template" then stores. [ios] (round 2)
- A line with no text: the note says "translate again", but such a line is skipped. [ios] (round 2)
- With no model installed, the template and batch cards offer Standard; the app offers the phone's default tier. [ios] (round 2)
- Once every line has a visible translation the translate card is empty: no other language, no delete (as the app's sheet). [ios] (round 1)
- English UI, language auto, both models: a built-in look uses the Hebrew model in Hebrew, as the app's `settingsOf`. [both] (round 1)
- `SubsSession.acceptAndStart` reuses a template's override after the runner moved on (no model needs acceptance today). [ios] (round 1)
- The faster-model offer's speed factor (0.48) and the long-video warning based on it were measured on Android's CPU kernels only. [ios] (round 1) — measure on an iPhone.
- A line whose unbleeped text was edited after translation also counts as "hidden because of hidden words". [ios] (round 1)
- The line dialog, the template editor and the missing-model card have no screenshot or UI test and were never seen on a device. [ios]
- Not as the app: "replace all" is case-sensitive; tap-to-split drops the translation (as the web); the translate language chips omit the source language; regroup does not use the sound envelope. [ios]
- "Continue" on stopped subtitles does not bring back "Add a translation" (`translateAfter` is in memory only), and in the same session it still translates after the switch was turned off. [ios] (rounds 2, 3) — keep it in the journal.
- When the model of a stopped run was deleted, a tap on "Continue" only makes the card go away. [ios] (round 3) — don't offer the card, or say why.
- A template's language "auto" always means the multilingual model, so someone with only the Hebrew model gets a 574 MB download offered by a built-in look. [ios] (round 3) — the app's `fitSpeechModel` rule.
- "Save as template" reads the stored language, not the one the last template ran with; `pickFamily(.multilingual)` right after an Arabic template stores the multilingual model as remembered. [ios] (round 3)
- No tests for `SubsSession.resume`, `setLangForRun`, the model default with a remembered Hebrew choice, or a model download held by the network rule (a template then goes on without subtitles). [ios] (round 3)

## iOS export as the app (PR #172): found in review, not fixed in the PR

- iOS 17-25: an export that ends "completed" after the app was in the background is now discarded and shown as failed (#184); not checked on a device (that the export really stops or breaks there, and that the message reads right). [ios] Needs device.
- "Save SRT" through templates is not the app's: "Save as template" stores it off when the project never chose (the app and the web store on); a template with subtitles and no export part turns it on for the project for good; one with an export part and no subtitles part does not write it. The files are always masked. [ios] (round 2) — an optional choice, on by default in a template.
- A template's "no subtitles in the video" does not reach the export's burn-in choice, in either direction. [ios] (round 2)
- The launch sweep of `Documents/Inbox` could delete a file about to be opened when the hand-over is very slow, and falls back to the creation date. [ios] (round 2) — delay the first sweep, skip files with no added date.
- In the iOS 26 background (software) attempt, a failure of HDR or passthrough gets no plain retry. [ios] (round 2)
- The export's progress screen, stats panel and done screen have no screenshot or UI test; HDR export and the background export with the new writer were never run on a device. [ios] — add an export step to `ScreenshotTests`, check on a phone.
- The encoder's smaller-size fallback runs only when the writer refuses the settings up front, not when it accepts and then fails. [ios] (round 1)
- The automatic SRT drops warned lines before the mask is worked out, so other lines may be masked more than on the app (the safe direction). [ios] (round 1)
- Export tests assert little on sound: no test of re-encoded sound, voice change in the MP4, blur with cuts, HDR, the retry, a cancel mid-run. [ios] (round 1)

## iOS settings, models, batch and home as the app (PR #171): found in review, not fixed in the PR

- The speed test puts back the "keep the screen on" flag it found, so after a test beside an export the phone may not lock by itself (or the test's own hold is dropped). [ios] — set it off at the end, as the other users of the flag do.
- The speed test can be started while a batch runs: two speech models in memory, and iOS may end the app. [ios] — disable Start while `BatchRunner` is busy.
- The speed test's copy of the picked video can stay in the app's temp folder (the sheet closed before the copy ended, or a crash), and a second pick that arrives during a run deletes the video being measured. [ios] — check "still open" after the copy, disable Start while a pick loads, sweep `import-*` and `speed-*` at launch.
- "Download all": the one answer on the total is not carried into each file's download: offline first, a file under the limit starts on mobile data when it appears; after "Wait for Wi-Fi" a small file starts with mobile use allowed. "Wi-Fi only" is kept. [ios] — pass "not on mobile" with the wait.
- The translation row does not ask the app's network rule and stays enabled offline; declining Apple's sheet reads "Download failed". [ios]
- The batch's space check uses 1.25 x the sources' sizes, so a big source exported small can be refused. [ios] — use the export's estimate (#172).
- `learnRender` stores any finite speed (the app too): one absurd value stays in the average. [both] — clamp before storing.
- The batch times use the wall clock, not a monotonic one. [ios]
- The e2e step that closes the export sheet only prints when it stays open. [ios] — assert it.
- The analysis speed is learned from batch videos only, not from a video in the editor. [ios]
- "יפונו %@. הסרטון המקורי לא יימחק." has two different English texts (`L10n.swift`, `ShellStrings.swift`). [ios]
- Not as the app: the batch's status chips and button styles, the first-launch sheet lists only speech models, Home's small-card warning rules and delete fade, licences open in place. [ios]
- Sharing from Photos needs a share extension (target `ONITShare`, app group, signing of the extension in the unsigned ipa): planned, not built. [ios]

## Release: the candidate check (PR #196, review round 1): not fixed in the PR

- `pr.yml`'s check of the latest release's APK blocks every CI change while that release doesn't match: after a signing key change (the old release has the old key), or a release with no APK or an edited first line. [CI] — write the way out in the step, or only warn when it is not the signer line that can't be read. Its errors are also unclear when the version code or the digest is missing.
- `ci/verify-rc.sh` counts only lines with "certificate SHA-256 digest:". [CI] — also ask for exactly one "certificate DN:" line. An APK signed with v2 and v3 by our own key may be refused (the release is then rebuilt).
- `ci/test_version.sh` has no case for a certificate name that holds a fake digest line, nor for a source stamp. [CI] (the script refuses both.)

## Google Play bundle (PR #197, review round 1): not fixed in the PR

- `play.yml`: a wrong password or alias fails inside Gradle with a long error. [CI] — check the key first with `keytool -list -alias upload` and say which secret is wrong.
- `play.yml`: an empty tag with no stable release among the newest 100 ends without a message. [CI]
- `play.yml` handles the upload key and pins actions by major tag. [CI] — pin them by commit.
- `play.yml` runs from the chosen branch but `ci/check-aab.sh` from the tag. [CI] — keep the script's arguments compatible, or refuse with a clear message.

## Privacy policy (PR #199, review round 1): not fixed in the PR

- The line "Nothing is uploaded" is still in the iOS app; the other two now say that the videos are not uploaded. [ios]

## Web test shards (PR #200, review round 1): not fixed in the PR

- Shard 5 is now the longest: 1,040 to 1,257 s of its 1,500 s limit, so one retry of `calm.cjs` (about 310 s) can pass it. [CI] — move `calm.cjs`, or `maskwarn.cjs` and `fullscreen.cjs`, to shard 7 or 3.

## The old phone editor
- The phone layout before the tool sheet can't be reached any more, but its code is still there for the tests that run on it. [app, web] — move those tests to the tool sheet (`EditorScreenTest`, `LabsTest`, `ProjectsVoiceTest`, `SubtitlesTest`; the web's `U0` and default runs in `ci/web-tests.sh`), then delete the layout, `SheetFlag` and `?sheet=0`.

## #177

- Web status line (`web/src/ui/StatusStrip.tsx` `useSwipeAway`): a second drag within 200 ms of a spring-back lags, then jumps, and the old animation's `onfinish` removes `data-moving` in the middle of the drag.
- `web/src/ui/Editor.tsx`: `seenHoles.flat()` is rebuilt for every hole on every render while the notice shows. [web] (round 2) — build a Set once, as the app does.

## iOS editor, Faces and Picture as the app (PR #174): found in review, not fixed in the PR

- `followsStoredText` watches a Bool: two changes of the stored text inside one SwiftUI transaction would not fire it. No user path found. [ios] (round 3) — observe the pair (stored, base).
- A result that arrives in the background (for example "Translate again") replaces text being typed in that line without a word. [ios] (round 2) — keep the draft while focused with unsaved typing, or say so.
- If a first search ends while the outlines view is on, the stage keeps "faces not blurred yet" instead of the red "Original" badge until that view is left. Errs on the safe side. [ios] (rounds 2, 3) — `.original` when `outlinesOnly`, there are tracks and nothing runs.
- The cover has no way out if no blurred frame is composed (a video that played to its end during the search, audio longer than the picture): the picture stays hidden until play or seek. Fails closed. [ios] (round 1) — one retry that seeks to the last frame; try on a device.
- The alert strip, its scroll-into-view and arrows, the focused-field behaviour and the deck were never run on a device or seen in a screenshot. [ios] — check on a phone, small screen and large text included.
- Small phone with the keyboard up: status row, a 96 pt alert floor and a selected subtitle leave about 16 pt for the sheet (estimate). The app hides the status row then, and its floor is 48. [ios] (round 2) — do the same.
- iPad landscape with the keyboard up may overflow (fixed minimums: stage, alerts, transport, full timeline, bar), pushing the top bar off. Not verified. [ios] (round 2) — compact or mini timeline when short.
- The iPad status height is measured but never read (`onPreferenceChange` is on the phone layout only), so the alert cap can be too high. [ios] (round 2) — move the handler to the common parent.
- The alert strip's arrow is 28 x 28 pt and lies over the card's corner. [ios] (round 2) — 44 pt hit area, pad the cards while it shows.
- "Mark by hand" from the no-faces alert unfolds a folded sheet; the panel's "Add blur" folds it. [ios] (round 2) — fold it here too.
- A short sound render still makes the layout jump: the strip hides it for 700 ms but `hasTasks` counts it at once. [ios] (round 1) — one filtered list for both.
- The export and the batch show in the deck as a download in the subtitles colour (`TaskCard.of`, kind `.other`). [ios] (round 1) — their own icon.
- Closing Properties with the X on iPad hides the side panel and keeps the selection; the app deselects and shows the group's panel. [ios] (round 1)
- "לא נמצאו פנים של אותו אדם" also shows when nothing was compared (no saved crops). [ios] (round 1)
- "Find faces" is not disabled during a people search; sound cleanup and the stabilize failure word things differently from the app; the safe-zone tab strip does not reserve the chooser's height; the add-blur prompt has no Cancel. [ios] — align.
- Templates drop the watermark's roundness (`TemplateApply`, the template codec). [ios] — carry it.
- Not checked: that Allo's weight still changes when roundness is set (two `CTFontDescriptorCreateCopyWithVariation` calls), and that the toast's swipe follows the finger in right-to-left. [ios]

## iOS menu buttons and typed subtitle text (PR #184): found in review, not fixed in the PR

- A recognition that ends ("Create again", a template that makes subtitles) replaces every line without writing a text field being typed in first, so the typed text is lost, also from Undo (`SubsSession.finish`, the `m.mutate(L.s("צור כתוביות"))` call). [ios] (round 1) — `PendingTextEdits.shared.flush()` just before it. The same for a result that arrives in the background (the #174 line above).
- Tapping the subtitle on the video opens the line dialog without writing the Properties text field first (`SubsCueStage.tap`): the dialog can load the old text, and a word split can use an offset of the old text (bounds-safe; Undo recovers). [ios] (round 1) — flush before setting `session.editorCueID`.
- A pending SRT import survives a new, unreadable pick: the panel shows "no subtitles found" with "Replace the subtitles?", and Replace imports the earlier file (the app clears it on every pick, `SrtImport.kt`). [ios] (round 1) — `pendingImport = nil` at the start of `readSrt` and in the failed-read branch of `SubsMakeView.readFile`.
- The Faces panel keeps its own buttons (All/None, group and merge-by-hand rows, "סיום מיזוג" and its quiet style, the re-run row, find faces, the identity model card). [ios] — move them to `ios/ONIT/UI/PanelButtons.swift`.
- The line editor's cut/bleep word buttons have no icons and no filled "on" state, and the model status stays inline (the app: `ModelCard`). Settings, Models, the Export sheet, Batch and the template editor/manager buttons were not compared with the app one by one. [ios]
- `ios/DESIGN.md` still lists `SubsActionRow` (deleted) and its "Buttons" row does not name `PanelPrimaryStyle`, `PanelButtonStyle`, `PanelPair`, `PanelActions`. [ios]
- No test for the list view's "replace subtitles?" question after an SRT import, nor for the split tab following undo; the new menus were not seen in a screenshot or on a device. [ios]

## iOS holes notice and closing the status line (PR #185): found in review, not fixed in the PR

- `DetectorE2ETests.swift:76` still asserts the old rule (`lowConfidence > 0 || fast || selfie`); it passes only because no normal or extended test clip has a weak track. [ios] (round 1) — drop `analysis.lowConfidence > 0 ||`.
- A hole that "Check" visited, closed by a drag and opened again within the same drag, is not said again (`FacesNotice.forgetGoneHoles` does nothing during a gesture; the app and web forget it on every change). The end state is the one already visited. [ios] (round 1) — record the keys that vanish during the gesture and drop their groups in `endGesture`.
- Guessed boxes cut by a finished trim do not come back when the edge is dragged out again (`TrackEdits.setStart`, `setEnd`; the app reads `trimmedOff` from the range, the web loses them too). Another blur's copy of the bridge still draws unless that blur is off or deleted. [ios, web] (round 1) — keep the untrimmed boxes and apply the trim when drawing.
- The hole search runs on the main thread on every live change of a blur or of the blur area (`FacesNotice.holes()`); a drag in a long crowd video can stutter (the web's `holes.ts` in Node: 300 blurs over 18,000 frames about 100 ms, 800 over 36,000 about 670 ms). The app and web search on the UI thread too. [all] (round 1) — while `model.inGesture` keep the last result and search at `endGesture` (with the line above), or search off the main thread.
- Not tried: on a device; the swipe leftwards, in English and with reduced motion; the mid-swipe cancel on the rendered view; taps near the alert X's edges (`AlertCloseTest.kt`). The batch flag for holes has no test of its own. [ios] Needs device.
- Older differences in this area: a severe alert keeps its shield, a blocked status line is hidden when an alert says the same, and there is no "faces not scanned: only the blurs you added are active" state. [ios]

## Cue times apart from the words (PR #187): known limits, not fixed in the PR

- A line typed by hand can, rarely, show a bleeped word on its own line with no warning where the old times hid it, mostly when the same word is also said unbleeped next to it, so the text cannot tell which of the two was typed. [all] — decide ownership and masking from where each token was typed, or warn on any repeated bleeped text near a hand-made line.
- After lines are deleted, an untouched neighbour more often has a namesake of the bleeped word masked than with the old times (the wider look). [all] — record that a line's text is as generated and judge such a line by its own words only.
- `Cue.handEnd` and `Cue.keptFrom` are not saved: in a project opened again, regrouping can lengthen an end set by hand. [app]
- An end set by hand is kept through 1 word per subtitle and back, but a second change to 1 word loses it: a subtitle that is not cut gets neither `handEnd` nor `keptFrom` (`Subtitles.splitAt`, the single-piece return). [app] — copy both there.
- A line typed by hand and then left empty still owns the bleeped word it was over, so a very different spelling typed into its neighbour gets no warning (the old code too). [all] — treat the words of an empty line as unowned.
- A line typed by hand that holds no word does not look past its own end for a bleeped word that starts just after it. [all]
- The warning for a namesake of a bleeped word near an edited line, and two hand lines sharing a word (`handWords`), have no test that fails when the rule is removed. [all]
- More false warnings than with the old times when a bleeped word has a namesake close by. [all]
- App and web differ on a word exactly at a 10 ms edge of a hand line (rounding). [all] — 3 of 20,000 random cases.
- Splitting a subtitle by hand after its start was dragged past its first words can still make a first half of no length, never shown (the old code too, more often). [app] — in `Subtitles.splitAt` (`byHand`) keep 0.2 s for the first half too, as the web does.
- A last word split off by hand can sit on the time of the word before it, so cutting that word out of the video drops the word's subtitle although the word is still heard. [app] — place such a half by its own words when mapping cuts.
- Splitting off a word is refused in a few more cases when the bleeped word has an unbleeped namesake in the same line. [app]
- Subtitles with no matching word times (edited text, SRT, lines typed by hand) keep the 100 ms floor in a split, so very short ones can run over the next (the old code too). [app]
- The KDoc of `EditModel.splitCueAtWord` and the split comment in `Subtitles.splitAt` don't say that a split can start before its word, nor that a subtitle under 0.4 s is split in half (the web refuses to split it). [app]

## No "Blur off" line, blur sliders (PR #188): found in review, not fixed in the PR

- A redo that brings a first detection back must count as blur asked for (`EditorController.redo`, `put()` in the web's `Editor.tsx`); no test covers it. [app, web] — detect, undo, "No face blur", redo, undo: expect blocked.
- The size and strength sliders of a selected blur have no spoken name (`BlurSlider` in `EditorScreen.kt`), and size is read as a percent. [app] — add `contentDescription` and `stateDescription`.
- Undo covers the size slider but not the strength next to it (look settings were never in the history). [app, web]
- Dead code: `ctrl.sizePanel` and `ctrl.sfxGainPanel` with their rows under the timeline [app]; `userStop` in `Editor.tsx` and `SHEET.strip` in `sheet.ts` [web] — delete.
- Texts that still name the removed "Turn on" button: a comment in `Editor.tsx`, `docs/face-reid.md`, `ci/web-tests.sh`, `docs/parity.md` (the action is Faces > Find faces). [all]
- `web/tests/playback.cjs` no longer always presses "try again": it accepts that the cover left first. [web]
- A web project whose first detection was cancelled before this change was saved as "blur not wanted", so it opens with no line and no warning. [web] — the saved file cannot tell the two cases apart.
- Tests that fail now and then on the emulator or the runner: `TaskCancelTest.aCancelledTemplateCutsNothing` (expects the cut to be busy still) and `SearchPlayingTest.theVideoPlaysAsItWasLabelled…` (its failure message also crashes: `playState` nests `main {}`). [app]

## Subtitle timing, "no gaps" and the words' lead: known limits, not fixed in the PR

- The Fade and Word fade effects fade in over 160 ms and 200 ms from the moment a word or subtitle shows, so they can read as later than the other effects. [app, web] — shorten, or start the fade that much earlier, if the owner still finds them late.
- A subtitle whose start was moved by hand after its first word now shows the later words 150 ms before their recognized times, like a generated one (the two cannot be told apart); one that starts exactly at its first word and lasts through its last keeps the recognized times. [app, web]
- The lead of 150 ms was checked against the shared vectors only, not measured against marked speech: no recognized word times of the repo's clips are stored, and the recognizer was not run for it. [all] — mark a few clips by ear and compare.
- The 150 ms lead is still missing for a generated subtitle whose first word is at 0.0, and for the second half of a subtitle split by hand. [app, web]
- Undo does not cover the shift or "no gaps" (settings, like the subtitle look), so undoing an .srt import brings the old subtitles back with the shift still at 0. [app, web]
- With "no gaps" on, an end set by hand (or dragged) is still held until the next subtitle when the silence between them is under 1 s. [app, web] — turn the switch off to see the stored end.
- A shift pushes subtitles together at the video's start and end (each keeps a moment, unless it overlaps its neighbour), so those few can be very short, their words appear almost at once, and "split at the playhead" in one of them can cut at another place than the screen suggests. [app, web]
- With thousands of subtitles and cuts, `times()` scans all the cuts for every subtitle (9000 subtitles and 1000 cuts: 0.8 s), and the app's `exportCues` builds a new `CueShow` for every subtitle. [app, web] — walk the cuts once with the sorted subtitles (or binary search), and build one `CueShow` per export.
- A second blocked try to set a time by hand does not restart the message's timer, so it can leave soon after that try. [app, web] — restart the timer on every try.
- Subtitles that overlap when stored (only from an imported .srt, or an edge set by hand in the app) are not pushed apart, so one of them can get no time on screen when a shift squeezes it at an end of the video: 8-9, 9-9.6 and 9.5-10 s in a 10 s video at +0.5 s lose the last one. [app, web] — push overlapping ones too in `times()`.
- `EveryEffectShowsTest` has no cuts, and neither it nor `subtiming.cjs` has overlapping subtitles; the time noted beside `subtiming.cjs` in `ci/web-tests.sh` (1 s) is now about 3 s. [tests]

## The row of subtitle lengths (PR #194, review rounds 1 and 2): not fixed in the PR

- The row's unit and scroll position don't follow a length changed from outside while the row is on screen (a new transcription goes back to whole sentences: the unit stays "characters"), and in the app a unit picked without a length is forgotten when the row scrolls out of the list and back. [app, web] — key both on the length when the change is not a tap.
- Screen readers hear "Subtitle length" twice: on the control and on its row of chips. [app, web]
- The buttons of the snack bar and of the small menus have a `font: ... inherit` that browsers drop, so they are not bold. [web] — set the size and weight apart, and check that no message gets cut.
- The words / characters menu can stay open when its button hides or moves with no scroll or resize event (the panel closed from the keyboard, an alert that arrives while the menu is open), and then takes the first Escape. [web] — close it when the focus leaves it, and follow the sheet with a `ResizeObserver`; stop the Escape with `stopImmediatePropagation`.
- No test opens that menu while the video plays (the timeline scrolls on every frame). [tests]

## Panel margins (PR #192, review round 1): not fixed in the PR

- `PanelMarginsTest` does not cover `PropertiesPanel` (the selected blur or subtitle). [tests]
- Nothing tests that a subtitle length cell's press ripple is clipped to its rounded corners. [tests]
- The tab width tests use a plain `Density` (probably linear font scaling) at one pixel density. Phones scale text non-linearly: at 1.15 on a 360 dp phone the English Picture tabs fit with only about 1.6 dp to spare (calculated). If they don't, the tabs are equal and "Background" is shortened, as before. [app, tests] — look at that screen on a device, or use Android's font scale converter in the test.

## Tap clears the selection, steady paused picture (PR #205, review round 1): not fixed in the PR

- A tap on the timeline that only stops a fling now also clears the selection (`timelineGestures`; `Timeline.tsx` `onPointerUp`). [both] — remember at the press that the strip was still moving, and don't clear for that gesture. Do this one first.
- Leaving the full screen after the video played to its end may replay the last moment: the new surface's `redraw()` seeks while `playWhenReady` is still on (from the source, not reproduced). [app] — pause in `redraw()` when the player has ended. Do this one second.
- The player view's size is fixed when it is made (`steadyPlayerSize`): an editor opened in split screen or on a folded phone and then enlarged shows a softer picture (its place stays right). [app] — take the size again when the window grows.
- The preview's last pass is drawn at the full-screen size also in a small box (about 3 times the pixels for a wide 4K clip) and is reduced by the view. [app] — look at 4K60 playback on a weak phone, for speed and shimmer.
- A finger tap that moves 6 px or more on the video is ignored (`d.far` in `Editor.tsx`), which may drop sloppy taps on an iPhone. [web] — 10 to 12 px for touch.
- With the guides' menu open, a tap on the black area closes the menu but probably doesn't clear the selection, as a tap on the video does (`ClearTap.kt` keyed on `menu`). [app] — read the menu's state without restarting the gesture.
- What counts as empty differs a little: on the black area a playing video goes on when a tap clears, a tap on a disabled button clears, and empty parts of the top bar and the strips don't. [app] — make them the same, or say so in `docs/parity.md`.
- Not tested: the tablet layout, coming back from the background, leaving the full screen at the end, a rotated clip, the lower effect levels; and `tapclear.cjs` doesn't check that a tap on a timeline clip, subtitle or sound still selects it. [both] — add the cases.

## Translation shown and hidden with bleeps (PR #203, review round 3): not fixed in the PR

- `ios/scripts/make_fixtures_subs_speak_translate.mjs` still calls the web's old signature without `bleeped`, and its cases set only `trm`: a regeneration would test only the no-bleep rule. [ios] — part of the port of the rule (see Privacy).

## The small speech models' phone trial (PR #202): not fixed in the PR

- Over loud noise (a waterfall) the big Hebrew models show a subtitle about a second before it is said. [app] - look at the sound's voicing, not only its level.
- Subtitles made again in "Accurate" after bleeps made in "Fast": the old wide bleeps stay and can take the neighbouring words in. [app] - shrink an old loose bleep to the word that matches it.
- The last word of the sound: the search for quiet starts 100 ms after its start, so with a start far too early its bleep can end after 600 ms. [app] - start the search later.
- The free space checked for the Arabic pack is its packed size; the download and the unpacked files need more. [app]
- `trial-apk.yml` alone makes a new beta (it is in neither list of `ci/promote-check.sh`), and its push trigger on `feature/fast-speech` is dead after the merge. [CI]
- Each time subtitles are made again in "Fast", a wide old bleep can take in one more word on each side. [app] - the same fix as the line above about old loose bleeps.
- Web: the changes of the subtitles themselves are not capped in one very long frozen frame (minutes long, hundreds of subtitles): its pictures are in memory together. [web] - encode them in batches.
- `web/tests/playdet.cjs` fails now and then with "no draw with the faces the search found", on develop too: the test's clip has no face in its first 1.5 s, and when the search ends as the video loops to its start, no frame with a face is drawn in the 0.7 s it looks at. [tests] - wait until the video is past 1.5 s before looking.
- A cut that ends less than 33 ms before the end of a frozen last frame, after another frozen frame with no subtitle change: the exported video can come out up to about 2 s longer. [app] (`HoldFrames.plan`) - leave out a rest shorter than a step after the last cut.
- A frozen frame that starts inside a cut and has no subtitle on it is dropped whole, so the picture before the cut (with its subtitle) stays until the next frame. [app, web; before this PR too] - give a frame that outlasts the cut again at the cut's end, with or without subtitles.
- The two repeats before a stop can land right beside an ordinary step of a moving style (`HoldFrames.plan`). [app] - drop steps within 5 ms of them.
- `HoldEffectTest` has no cut, no frozen end and no moving style on a device. [tests]

## Arabic UI (PR #207, review round 1)

- The first-visit language in `web/src/i18n.ts` (`usedBefore`) can misread a hard reload (no controlling service worker) or blocked storage. [web] — handle both cases.
- `ArabicShotsTest`'s "make" picture of the subtitles shows the text tab. [tests] — open the create view.
- Notification channel names keep the language they were created in. [app] — update the channel's name when the language changes.
- Stale texts: `langpatch.cjs`'s header, the "Hebrew or English" comments in `speech.ts`, the comment in `SubPresets.tsx`, the privacy page's meta description. [web] — bring them up to date.
- The subset font `rubik_arabic.ttf` keeps the family name Rubik. [both] — rename the subset's family.

## Russian subtitles (PR #206, review round 1)

- `rubik_cyrillic.ttf` and `amatic_sc.ttf` have no U+0301: a stress mark is drawn in another font. [app, web]
- The comment at `web/src/lib/template.ts:409` says a Persian template "detects the language": the web has no detection ("Automatic" is the app's language). [web]
- `TranslationText.polish` drops the dot of a Russian abbreviation at a line's end («г.», «руб.»). [app]
- A tie of Cyrillic and Hebrew letters ("аб אב") is read differently by the app (`scriptLang`) and the web (`guessLang`). [app, web]
- `loadSubFont` returns false when only the Cyrillic fallback failed to load, so `Editor.tsx` skips the redraw. [web]
- `CleanUpTest.aRetiredPackIsDeleted` doesn't assert that the `installed.json` line goes. [app]
- iOS compares ё and е as different letters in bleeped words. [ios]

## Russian subtitles (PR #206, review round 2)

- Urdu speech gets the "Persian can't be translated" note. [app]
- Lines an older version imported as `fa` because of one ک/ی stay untranslatable. [app]

## Russian subtitles (PR #206, review round 3)

- Persian lines an older version imported as Arabic (`src=ar`, a line without پچژگکی) are still sent to the Arabic model, as before. [app] — judge the `ar` lines' text too when a document has both `fa` and `ar`.
- Very short or Iraqi-style Arabic can be judged Persian ("هاي هم حلوة", "چنت گاعد بالبيت وگلت لامي"): the person is told Persian can't be translated. [app, web] — dropping "های" from the lookalikes costs at most 0.5 points.
- No test for `TranslationNotes.persian` / `persianHidden` / `EditorController.isPersian` after an edit or undo. [app]
- The batch row's reason says "you can write the translation here by hand", which fits only the editor. [app]
- The web still says "translate again" for a hidden Persian translation (`CueBar.tsx:72`, `EditorTabs.tsx:854`). [web]

## Russian UI (PR #208)

- Sizes built in code say "MB", "GB" and "KB" beside Russian texts that say «МБ». [app, web] — format sizes in one place per platform (today: `ModelsUi`, `DoneScreen`, `ProjectPills`, `BatchScreens`, `SettingsPanels`; web `exportopts`, `Home`, `Batch`, `Projects`, `Models`, `SpeechUi`, `Exporting`, and the two app strings with "39 MB" and "13MB") and give Russian its units.
- The subtitle style previews of the app always say the Hebrew sample text (`SampleBlocks`), in every UI language; the web translates it. [app] (before this PR too) — use `t()` for the first sample.

## Russian UI (PR #208, review round 1)

- If the Russian or Arabic table fails to load at start, tapping that language again doesn't re-render (the signal doesn't change); going through another language or reloading fixes it. [web] (`web/src/i18n.ts` `setLang`) — a "table loaded" signal that `t()` reads.
- A failed language switch says nothing (an old tab after a deploy, 404). [web] (`i18n.ts`, `SettingsPage.tsx`) — show a short message.
- The first render waits for the language file with no time limit (a blank page while a request stalls). [web] (`web/src/main.tsx`) — give up after a few seconds.
- The export note repeats itself («Быстрый поиск: Быстрый поиск…»), in Hebrew and English too. [app] (`SettingsPanels.kt`) — drop the prefix or the first words.
- `"%.1f GB"` in `BatchScreens.kt` uses the phone's locale. [app] — with the sizes item above.
- The `#ru` title of the privacy page breaks mid-word at 320 px. [web] — a smaller size or a shorter title.
- `ci/print-shots.py` prints only the first 240 of 311 screenshots. [tests] — raise `MAX_SHEETS` or print by name.
- `langfirst.cjs` may fail against the dev server (it matches built file names only). [tests]
- Automatic translation of English speech goes to Hebrew in every UI language. [app, web] (`web/src/lib/translate.ts`, `SubLanguages.target`) — an Arabic or Russian UI should get its own language.

## Translate one line, approval, subtitle dialog (PR #209, review round 1)

- An answer of "Translate" that is dropped (the text or the translation changed meanwhile) says nothing. [app, web] (`EditorController.translateLine`/`translateDraft`, `web/src/ui/LineTranslate.tsx`) — a short note to tap again.
- The subtitle editor's draft is lost when the process dies or the font size changes, and Back discards it without asking. [app] (`ui/CueEditorDialog.kt`) — keep the draft with `rememberSaveable`, ask before discarding a changed one.
- The split card shows for a one-word subtitle, where nothing can be split. [app] (`SplitCard`) — show it from two words.

## Translate one line, approval (PR #209, review round 2)

- Some different words count as the same for the approval, as for the masking: `C++`/`C`, `5%`/`5`. [app, web]

## Translations after a bleep

- A "Translate again" of the whole video that is running while a word is bleeped keeps its answers as made from the old text: they are hidden, and not queued again. [app, web] — queue them like the others.
- The question before an export or a save compares the translations too, so one arriving during the wait asks again. [app] (`edit/MaskGate.kt`)
- `.clip .btn.tonal` overrides the new button fill. [web] (`styles.css`)
- No Cancel in the 15 s wait for translations. [web] (`Editor.tsx`)
- A translator that never answers leaves "מתרגם…" until a reload. [web] (`useRetranslate.ts`)
- An export returns silently if the sound is still being processed after the wait. [web] (`Editor.tsx`, `startExport`)
- The question asked again before saving an .srt stays unseen when another tab is open. [web] (`EditorTabs.tsx`)
- The notice that a bleep hid typed translations has no button to open the first of them. [app, web]
- "Export" pressed while an .srt waits for translations closes the sheet and says nothing. [web] (`Editor.tsx`)
- A bleep added during the export's wait is not counted in "not ready". [app, web]
- The app's automatic translation run is not stopped when the editor closes. [app] (`edit/AutoTranslate.kt`)
- `CensorShotsTest.narrowWithLargeText` checks little. [app]
- Joining a sentence that waits after an un-bleep can leave `****` in a video without bleeps. [app]
- The speed test's time limit for a tap on a long video is too loose to catch a small slowdown. [web] (`tests/retranslate.cjs`)
- An approved translation of the bleeped line is hidden without a notice after un-bleep and bleep again. [app, web]
- A video translated again into another language while a word is bleeped: that line can end in the earlier language, with no Translate button. [web] (`ui/EditorTabs.tsx`, `TranslateCard.go`)
- A line whose spoken text is edited (or that is split) during the first translation of the video ends with no translation and no message; the app says how many. [web]
- Typing exactly the same translation again while the video is translated does not keep it. [app, web]
- A word bleeped just before the whole video's answer arrives: the line stays hidden, with its Translate button, and is not translated by itself. [web]
- Many lines waiting for a new translation at once (after find and replace): choosing their languages is slow, up to seconds for 500 lines in Arabic. [app, web] (`useRetranslate.ts`, `linetranslate.ts` `lineTarget`; `edit/AutoTranslate.kt` `review`)
- "Replace all" in the spoken text makes a translation count as edited by hand, so a bleep elsewhere hides it instead of translating it again. [app] (`EditModel.replaceAll`)
- After an un-bleep, an older typed translation that comes back hidden is not counted in the notice. [app, web]
- A sentence with a cleared translation in one of its parts is not translated again when a bleep elsewhere hides it. [app] (`EditModel.kt`, `older`)
- A translation approved while it still has `****` is hidden without a notice when the last bleep is removed. [app]
- Empty translation fields ("add by hand") deleted while the video is being translated come back with the answer. [web] (`ui/EditorTabs.tsx`, `TranslateCard.go`)

## Menu cards (PR #213)

- The export footer is a little taller with boxed notes, so `FOOTER_SHARE` switches to scrolling the whole sheet slightly sooner on small screens or with large text. [app]
- The "find faces again" sheet is a little taller as cards. [web]
- `CardsShotsTest`'s template check compares the visible height of "Apply" with its own height, so a squeezed button would pass: also ask for at least 48 dp. [app]
- Faces with the detection settings open and selfie chosen without its model: the download card sits between the types and the selfie warning. Put it after the warning, as in "run again". [app]
- The Russian add-mode hint reads clipped: "Можно и номера машин" is better than "И номера машин". [app, web]
- The word "כתובית" in the subtitle bar sits about 4 px closer to the edge than the names in the blur and cut bars. [web] (`styles.css`, `.ctx-bar > strong`)

## Hidden mini game (PR #212, review)

- Keyboard focus can leave the game while it is open. [both] (from #212) — keep focus inside it: a focus trap on the web, and in the app no focus for what is under it.
- The end card is cut on screens under about 320 px high. [web] (from #212) — let the panel scroll, or shrink it by height.
- Repeated taps on the version before the game's chunk arrives can open it twice. [web] (from #212) — ignore taps while the chunk is loading.
- Not tested: ON_STOP pausing, the SoundPool's release, a long press on the version opening the speed test, and the capture flag after closing while the page is pictured. [app] (from #212) — add them to `EggShotsTest`.
- The iOS app has no hidden game, and seven taps on its version still open the speed test. [ios] (from #212) — port the game, or move the speed test to a long press there too.
- The game: the browser's Forward button counts as Back (it closes a paused game), and playing after it can leave one extra Back step. [web] (`ui/egg/game.ts`, `pop`)
- The game: "Another round" may show the pause card for one frame. [app] (`ui/egg/EggScreen.kt`, `carded`)

## Subtitle menus in cards (PR #215)

- "Complete translation" on a video spoken in two languages still sends a line already in the chosen language to the other default (English, or Hebrew for English). [app] (`SubtitleEngine.translateLines` with a target) — leave such a line out.
- The template editor's subtitle style is opened by a hand-made row, not a `Fold`. [app] (`ui/TemplateEditor.kt`, `SubsEdit`, from #213) — use `Fold`.
- On a tablet the side panel closes with an X where the phone's sheet says "סיום". [web] — one word for both.
- The browser's Back button in Settings > Models or Templates, and in most questions, leaves the site: only the project-delete question is closed by it. [web] (from #214) — give the pages and `AskSheet` their own history entry.
- After a failed release (`build.yml` on `main`) the site, deployed beside it, shows the version that was about to be released until the next deploy. [web] (from #214, `web/scripts/site-version.sh`) — deploy it after the tag exists, or take only released tags.
- If a question is replaced while a finger is dragging the sheet, the sheet may stay half-dragged until the next touch. [app]

## Shorter export sheet

- The export sheet, its faces line and the name "Balanced" are not in the iOS app yet. [ios] — port them; the faces line says only whether the blur is on, as the app's and the web's.
- The frame's shape changed in Picture does not reset a chosen smaller resolution, as the sheet's own shape chips did: the chips show "source" and the size stored is ignored when the frame has none that big. [app] [web] — reset it where the shape is chosen.
- The export screen's faces line: "off for 1 · 2 places to check" puts two numbers side by side, and with large text the line can break between the number and its word. Give the places a line of their own. [app, web] (`ExportFacesRow`, `ExportSheet.tsx`)

## Faces list pictures (#219)

- One blur whose frame throws (not just missing) ends the pass, so the blurs after it get no picture either: catch per blur, and log the blurs still missing after the last try. [app] (`FaceThumbs.load`)
- When the set of blurs changes, all pictures are read again and the first pass replaces those already shown: keep the old ones until there are new. [app] (`FacesList.kt`)
- The wait between the tries is a `Thread.sleep` (up to 1.6 s on an IO thread after the list was left): a suspending `delay` would end at once, with tests for leaving during the wait. [app] (`FaceThumbs.withRetries`)

## The web's computer layout (#220)

- A screen reader and the Tab key meet the video, the transport and the timeline before the panel also where the panel stands above the timeline (a tall video), as on a tablet: the timeline and the panel are in different boxes, and `reading-flow` does not reorder between them. [web] (`Editor.tsx`)
- At 1366 x 650 with the reduced-detection notice and recognized words, a long subtitle's open line (two rows of word chips) leaves fewer than two more lines in view. [web] (`styles.css`)
- The column a link led to (`jump`) is never cleared and is scrolled to again on a resize.
- A resize gives focus back to a text box that was deliberately blurred, so Space types instead of playing.
- With columns, `.panel-body` is a tabpanel labelled by tabs that are not rendered, and `col-list` is a duplicate id when Faces opens after Subtitles.
- "Merge with the previous", split by tapping a word and adding a missing translation are only in the subtitle's properties, so they are missing while the text column is open.
- In a short window (1280x600) the sound effects' column is very low (58 px) under the voice presets.
- Resizing from 1366 to 1101 px while typing in a subtitle's text can lose the focus.
- At 1101x540 with a tall video, four alerts, three notices, a task and the warning at once, the panel or the properties keep only about 55 px, and an opened alert row leaves some of the alerts under "More" (the export-blocking one stays first).
- In a wide or square video the video shrinks before the timeline does (round 5): with a warning and a chosen blur at 1280x585 the video is 215x121 and the timeline stays at 168 px. [web] — let the timeline shrink first.
- Beside a tall video the timeline gets low (72 px at 1366x650, 10 px at worst) while the side has empty room, when an alert is up and the panel is closed (round 5). [web] — use the larger `--fill-min` only with `.panel-shown`.
- `deskfit.cjs` runs 0 and 4 alerts in CI, not 1 and 3 as its header says, and never an opened alert row or the "More" button (round 5). [web] — add both at two or three sizes.
- The focus of a text box is lost when the window's height crosses 540 px at 1101 px and wider (round 5). [web]

## Versions back to 0.9, no technical numbers in the batch results (PR #221)

- The iPhone app still shows the technical detection line on finished batch rows. [ios] (`BatchQueueView.swift`)
- `ios/project.yml` hard-codes `MARKETING_VERSION: 1.0.0`, though 1.0 is kept for the public release. [ios]
- The batch's detection log line is written only after a detection that succeeded. [app] (`BatchRunner.kt`)
- The "version is taken" message of `ci/version.sh` suggests `major=3`; 2.0.0 would work too.
