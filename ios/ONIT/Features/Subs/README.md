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
| `SubsModels.swift`, `SubsModelsSettings.swift` | `model-registry.json` (bundled), tiers (Android `SpeechTiers`), resumable download with size + sha256 |
| `SubsRender.swift`, `SubsFonts.swift` | web subrender.ts `drawCue` on CoreGraphics / CoreText |
| `SubsFeature.swift` | hooks: bridges, export blocker, alert, timeline lane |
| `SubsSession.swift`, `SubsOps.swift` | the run (TaskCenter), the list's edits as pure functions |
| `Subs*View.swift`, `SubsPanel.swift` | Create / Text / Style tabs |

## Rules kept

- **Fail closed.** A bleeped word is never in the burned text, the SRT or the sound: the mask and the warning come from ONE
  place (`SubsDerived`, cached by a fingerprint of everything they depend on, not by a version number). A warning
  (the mask cannot tell what it hides) is a hard `.blocking` export blocker (the web asks for a tick box: iOS is stricter).
  The bleep spans handed to the audio chain are padded by 0.04 s and merged (`Subs.paddedBleepSpans`).
- A new recognition carries the old bleeps over by time; a bleeped word the new words do not cover is kept as a word of its
  own (the web only warns that it was lost).
- With bleeps hidden a translation is never shown (it was made from the unmasked text).
- Preview == export: the burn-in is `SubsStage`, last in `FrameEffectChain.standard()`, drawing the cue at `context.sourceTime`.
- One undo step per action (`session.apply` / `tryApply`, a lane drag is one gesture).
- The bridges (`bleepSpans`, `bleepTone`, `spokenWords`) are installed by `SubsBridge.install()`, called from every
  `SubsEdit` init and from `SubsFeature.init`, so the audio chain sees them before the panel ever opens.

## Differences from the other apps

- Bleeps are word indices (as the web and the shared vectors), not time ranges (Android).
- Cue hold times are the web's `holdEnd` (no envelope-based CueHold of Android).
- The default model tier is Standard: Accurate (q8_0) is offered on phones with >= 5 GiB RAM, never chosen for the user.
- The run stops when the app goes to the background (Metal cannot run there); the chunks already done are saved
  (`SubsJournal`) and "Continue creating subtitles" goes on from them. It survives closing the editor.
- Allo's roundness variants (`allo_hebrew_rN.ttf`) are made at web build time and are not in the Android assets: `round` is stored, not drawn.

## Not done

- Translation, speakers (diarization, per-speaker colours) and the developer speed test (out of scope).
- Imported custom fonts.
- Variable-font axes other than weight.
- Moving a whole line by dragging it on the timeline (the two edges drag).
- Everything here is unverified by a compiler or a device.

## Build

`bash ios/scripts/fetch-whisper.sh` must run BEFORE `xcodegen generate` (it builds `ios/vendor/whisper.xcframework`, git-ignored);
`project.yml` links it. Without the framework the project does not generate a working build; the code itself guards
`#if canImport(whisper)`.

Fixtures: `node --experimental-strip-types --no-warnings ios/scripts/make_fixtures_subs.mjs` (from the repo root). The align,
split, cut, repair and dtw vectors are read straight from `shared/vectors`.
Smoke test with a real model: `ONIT_WHISPER_MODEL=/path/ggml-small-q5_1.bin`.
