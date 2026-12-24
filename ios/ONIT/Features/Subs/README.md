# Subtitles (iOS)

`ios/ONIT/Features/Subs/`, prefix `Subs`. Written without a compiler: the first CI run is the first compile.

## Where things come from

| File | Ported from |
| --- | --- |
| `SubsEdit.swift` | web `Word`, `Cue`, `SubStyle` (substyle.ts); keys are forgiving, old JSON decodes |
| `SubsMatch.swift`, `SubsAlign.swift` | web subtitles.ts: `normWord`, `alignCue`, `analyse` (both the current and develop's quote rule), masks, warnings, orphans, split / merge / retime |
| `SubsWords.swift` | `wordsToCues`, `holdEnd`, `repairWordTimes`, `bleepSpan`, `withCovered`, `dtwSpanMs`; Android `DtwSpan`, bleep.json constants |
| `SubsCuts.swift` | `dropCutWords`, `CutMap` (the words a cut takes out of the burned text) |
| `SubsSrt.swift` | `parseSrt`, `toSrt`; Android `Srt.kt` file names (`<base>.<lang>.srt`) |
| `SubsResample.swift` | resample.ts (Kaiser polyphase sinc, 16 kHz) |
| `SubsChunk.swift`, `SubsEngine.swift`, `SubsPcm.swift` | Android `ChunkPlan`, `ChunkRunner`, `WordMerge`, `SubtitleEngine`, the journal |
| `SubsWhisper.swift` | `whisper_jni.cpp` parameters on whisper.cpp v1.9.5 (`import whisper`) |
| `SubsModels.swift`, `SubsNetwork.swift` | `model-registry.json` (bundled), tiers (Android `SpeechTiers`), resumable download with size + sha256 |
| `SubsRender.swift`, `SubsFonts.swift` | web subrender.ts `drawCue` on CoreGraphics / CoreText |
| `SubsFeature.swift` | hooks: bridges, export blocker, alert, timeline lane |
| `SubsSession.swift`, `SubsOps.swift` | the run (TaskCenter), the list's edits as pure functions |
| `Subs*View.swift`, `SubsPanel.swift` | Create / Text / Style tabs |
| `SubsSpeakFbank.swift` | web speakers.ts `fbank` (Android `Fbank.kt`): log mel filterbank, same arithmetic (Float stores, Double expressions) |
| `SubsSpeakCluster.swift` | web speakers.ts `assignSpeakers` (Android `SpeakerClusters`): average linkage, automatic or chosen count |
| `SubsSpeak.swift` | speakers.worker.ts `embed` / `run` + Speakers.tsx `start`: windows, mean removal, summing, cue assignment, `speakerColor` |
| `SubsSpeakModel.swift` | `SpeakerEmbed.mlpackage` (WeSpeaker ResNet34-LM) on Core ML, optional resource |
| `SubsSpeakJob.swift`, `SubsSpeakViews.swift`, `SubsSpeakOps.swift` | the run (TaskCenter), the card, the line dot, Style > "Speaker colors", edits |
| `SubsTranslate.swift` | translate.ts `guessLang` / `autoTarget`, subtitles.ts `shownText` / `trVisible`, the card's `go`, Android `target`; protocol `SubsTranslating` |
| `SubsTranslateCoordinator.swift` | the one `SubsTranslating` the app uses: a queue of requests, run by the host view that appeared last; waits and redoes around the background |
| `SubsTranslateApple.swift`, `SubsTranslatePlatform.swift` | Apple's Translation framework (iOS 18): the invisible host view, and what the device says about a pair |
| `SubsTranslateJob.swift`, `SubsTranslateViews.swift`, `SubsTranslateFiles.swift` | the run (TaskCenter), the card and the line's translation, the SRT files per language |

## Rules kept

- **Fail closed.** A bleeped word is never in the burned text, the SRT or the sound: the mask and the warning come from ONE
  place (`SubsDerived`, cached by ALL of their inputs compared whole (`SubsDerivedInputs`: words, lines with their times, bleeps, the cut ranges), not by a hash or a version number; the cuts take part in the masking as on the web: a word mostly cut out of the video is not "heard"). A warning
  (the mask cannot tell what it hides) is a hard `.blocking` export blocker (the web asks for a tick box: iOS is stricter).
  The bleep spans handed to the audio chain are padded by 0.04 s and merged (`Subs.paddedBleepSpans`).
- A new recognition carries the old bleeps over by time; a bleeped word the new words do not cover is kept as a word of its
  own (the web only warns that it was lost). "Cover" means the union of the new bleeped words' spans, each widened by the bleep pad (`SubsBleepConst.padS`), leaves no
  piece of the old span longer than 0.01 s (`SubsOps.coveredByPadded`); else the old word is bled again whole.
- The SRT files (masked and unmasked, spoken and translated) are in the CUT video's time (`SubsCuts.cutCues`, web `cutCues`); the burn-in draws at source time.
- **Translation privacy** (docs/parity.md): the translator is handed the MASKED text of each line, always (also when the project shows
  bleeped words), never a line the mask cannot vouch for (`SubsDerived.warned`); the masked text is kept with the translation
  (`SubsCue.trm`) and the translation shows only while it is exactly what the line shows now (`SubsTranslate.trVisible`, the web's
  rule): old, typed by hand (clears `trm`), or over text edited / bleeped since is hidden in the preview, the burn-in and the
  SRT files, and kept. A line with a cut word loses its translation in the export (dropCutWords). Nothing is applied by a
  cancelled or failed run; a finished one is ONE undo step.
- Speakers only colour the burned text (the line's colour = the speaker's, `SubsSpeakStyle.forSpeaker`); they change neither the
  sound nor the SRT (as the web and Android). The original sound is decoded to a temporary file for the voices only.
- Preview == export: the burn-in is `SubsStage`, last in `FrameEffectChain.standard()`, drawing the cue at `context.sourceTime`.
- One undo step per action (`session.apply` / `tryApply`, a lane drag is one gesture).
- The bridges (`bleepSpans`, `bleepTone`, `spokenWords`) are installed by `SubsBridge.install()`, called from every
  `SubsEdit` init and from `SubsFeature.init`, so the audio chain sees them before the panel ever opens.

## Editing, the model, the run

- A tap on the subtitle over the video (or "edit" on its timeline bar) opens its dialog (`SubsCueDialog`, Android `CueEditorDialog`):
  text, translation, speaker, tap a word to split, merge with the previous / next line.
- "Continue" is offered only while its journal can go on (the model file is there, the same chunk numbers); any other
  journal is deleted. It decodes with the journal's model and language, whatever the panel says.
- "Add a translation" is read when the run ENDS (turned off meanwhile: no translation). A template's run keeps its wish in
  the journal, so a continued one still translates.
- A template or a batch picks its model and language by Android's rule (`SubsTemplateSpeech`), without touching the panel's choices.

## Differences from the other apps

- Bleeps are word indices (as the web and the shared vectors), not time ranges (Android).
- Cue hold times are the web's `holdEnd` (no envelope-based CueHold of Android).
- Model tiers follow Android `TierDefault` (`SubsSpeechRules.swift`): the Accurate Hebrew file (874 MB) is the default on phones with
  5 GiB of RAM or more and i8mm, Standard everywhere else; with only another tier installed it runs and the faster one is
  offered. That it is faster was measured on Android's CPU path, not on an iPhone.
- On iOS 26 the run goes on after the app is left, while the system holds the background task (ARCHITECTURE.md "17.
  Background work"): no GPU there, so whisper.cpp and Core ML run on the CPU, and a chunk the move caught on the GPU is
  made again. On iOS 17-25, or when the system does not grant or stops the task, the run stops when the app goes to the
  background (Metal cannot run there). Either way the chunks already done are saved (`SubsJournal`) and "Continue
  creating subtitles" goes on from them. A failure while the app is in the background is treated as such a stop, not
  shown as an error. It survives closing the editor. A translation does not run in the background: it waits, and one
  that was running is made again from its start when the app is back.
- Allo's roundness variants (`allo_hebrew_rN.ttf`) are made at web build time and are not in the Android assets: `round` is stored, not drawn.

## Not done

- The list's "split here" splits at the playhead (Android: at the text cursor; SwiftUI gives it from iOS 18).
- The developer speed test (out of scope).
- Translation needs iOS 18 (Apple's framework; deployment target 17): below it the card says so, and "Add a translation by hand"
  still works. The translation session belongs to a view, so invisible host views sit at the app's root and on the batch
  screens: a translation goes on when the panel is left, and closing the editor stops it with a message. Persian (and maybe Hebrew)
  may be missing on a given iOS: `LanguageAvailability` is asked per pair, a missing pair goes through English when both
  halves exist, else its chip is dimmed and the card says the device does not translate between them.
- Variable-font axes other than weight and roundness.
- Moving a whole line by dragging it on the timeline (the two edges drag).
- Everything here is unverified by a compiler or a device.

## The speakers model

`ios/scripts/convert_models.py` (block "Subtitles: SpeakerEmbed") makes `ONIT/Models/SpeakerEmbed.mlpackage` at BUILD time from the
`speaker-model` data branch of this repository, pinned by commit and sha256 in `app/src/main/assets/model-registry.json` (pack
`speakers`): `git fetch --depth 1 origin <commit>` + `git show`, sha256 verified, float16 widened to float32, ONNX -> PyTorch ->
Core ML (float32, input `feats` 1 x 300 x 80, output `embs` 1 x 256), checked against ONNX Runtime (`--verify` also runs the Core
ML model). Without network / origin the block says "skipped" and removes a stale package; `ONIT_SPEAKER_ONNX=/path/file.onnx` uses
a local copy. In `project.yml` the package is `optional: true`: without it the build works and the card says the model is missing.

## Build

`bash ios/scripts/fetch-whisper.sh` must run BEFORE `xcodegen generate` (it builds `ios/vendor/whisper.xcframework`, git-ignored);
`project.yml` links it. Without the framework the project does not generate a working build; the code itself guards
`#if canImport(whisper)`.

Fixtures: `node --experimental-strip-types --no-warnings ios/scripts/make_fixtures_subs.mjs` and
`.../make_fixtures_subs_speak_translate.mjs` (speakers and translation: `subs_speak.json`, `subs_translate.json`) from the repo root. The align,
split, cut, repair and dtw vectors are read straight from `shared/vectors`.
Smoke test with a real model: `ONIT_WHISPER_MODEL=/path/ggml-small-q5_1.bin`.
