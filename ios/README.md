# ONIT for iPhone and iPad

A native iOS/iPadOS version of ONIT: a privacy video editor that finds and blurs faces, makes subtitles, changes the
voice, bleeps words and cuts the video, all on the device. The UI is Hebrew (right to left, the default) and English,
dark by default. Nothing is uploaded; the video never leaves the device (the speech models are downloaded on demand;
Apple's translation runs on the device too).

It has every feature group of the Android app and the web app: faces, edit (cut, stabilize), picture (background,
frame format, watermark, safe zones), subtitles, sound, templates, batch. `../docs/parity.md` (section "iOS app")
lists the differences and the gaps. The Android app is in `../app`, the browser version in `../web` (the best
reference for behaviour, wording and look).

## Build

You need a Mac with Xcode 16 (iOS 17.0 deployment target), cmake and Python 3.

```sh
brew install xcodegen
bash ios/scripts/fetch-whisper.sh          # builds ios/vendor/whisper.xcframework (whisper.cpp v1.9.5), 10-20 minutes the first time
python3 -m pip install -r ios/scripts/requirements-models.txt
python3 ios/scripts/convert_models.py      # writes ios/ONIT/Models/*.mlpackage (from ../models, SFace and the speaker model)
cd ios
xcodegen
open ONIT.xcodeproj
```

Run `fetch-whisper.sh` and `convert_models.py` BEFORE `xcodegen`: `project.yml` links the framework and the models.
`xcodegen` reads `project.yml` and writes `ONIT.xcodeproj` and `ONIT/Info.plist`; both are generated and git-ignored,
as are `ios/vendor/` and the Core ML models in `ONIT/Models/`. The app has no third-party packages. Set a development
team in the target's Signing settings to run on a device.

The models: the face models (RetinaFace, YuNet, YuNet full size, BlazeFace) and the people model (PP-HumanSeg) are the
web's ONNX files in `../models`, converted to Core ML float32 (each step checked against ONNX Runtime; `--verify` on a
Mac also runs the Core ML models). SFace (grouping the faces of one person) is fetched from the `face-model` data branch by
the commit and sha256 pinned in `../app/src/main/assets/model-registry.json`, and the build fails without it
(`ONIT_SFACE_ONNX=/path/file.onnx` uses a local copy). The speaker model (WeSpeaker) is fetched from the `speaker-model` data branch by the
commit and sha256 pinned in `../app/src/main/assets/model-registry.json`; without network the block says "skipped" and
the app builds without it (`ONIT_SPEAKER_ONNX=/path/file.onnx` uses a local copy). The speech models are not in the app:
they are downloaded on demand (Settings > Models, or the Subtitles tab). The sound effects (`ONIT/Resources/sfx`, AAC,
made by `scripts/make_sfx_m4a.sh`) and the fonts (from `../app/src/main/assets/fonts`) are bundled.

## Layout

```
ios/
  project.yml            XcodeGen spec (targets ONIT, ONITTests, ONITUITests, scheme ONIT)
  ARCHITECTURE.md        the extension points and "how to add a feature"
  ENGINE.md              the detection engine and what is not ported
  scripts/               convert_models.py, fetch-whisper.sh, gen_shared.py, make_sfx_m4a.sh, make_fixtures*.mjs
  ONIT/
    App/                 @main app and navigation, settings, TaskCenter, the string tables (L10n, Strings, ShellStrings), palette and font
    Core/                Model.swift (the data contract shared with the engine), the tracker, fusion, sensitivity, track edits
    Engine/              the detection engine: models, Analyzer, BlurFollower
    Gen/                 generated tables (from shared/detect/detect.json)
    Edit/                EditModel (the one Codable edit value), TimeMap, EditorAlert
    Features/            one folder per feature, each with its README: Faces, Cut (cut, stabilize), Picture, Subs, Sound,
                         Templates, Batch; FeatureRegistry; Shared (FeatureBridge, lanes, GestureSlider)
    Projects/            ProjectStore: projects on disk (project.json, the video, thumb.jpg)
    Render/              the render chain (FrameEffect, VideoCompositionFactory, RenderPipeline, RenderGeometry, RenderResources),
                         AudioPlan, CompositionBuilder, ExportPlan, Exporter, VideoExportSession, FaceBlurRenderer
    UI/                  Home, Settings, and Editor/ (EditorView with the tool sheet, EditorModel, groups, panels registry, timeline, strips, stage, export sheet)
    Resources/           Assets.xcassets, localized InfoPlist.strings, sfx/ (the sound effects and their credits)
  ONITTests/             unit tests, Fixtures/ and Media/ (Media/*.mp4 is filled by CI)
  ONITUITests/           the screenshot walk-through
```

The Allo Hebrew font and the watermark's fonts are bundled from `../app/src/main/assets/fonts`.

## How it works

1. Home ("thumb": a header row, the projects (grid or list, "show more", batch folders) above a dock with "Choose a
   video" and "Several videos"; an unfinished detection has a banner). Project pictures
   are drawn with their blurs (`Projects/ThumbPrivacy.swift`), never bare. A video picked from Photos or Files, or shared
   into the app (`App/OpenedVideo.swift`), is copied into `Application Support/Projects/<uuid>/`, with a thumbnail and `project.json`, and
   **opens straight in the editor**.
2. The editor has five groups (Faces, Edit, Picture, Subtitles, Sound) in a tool sheet (peek, half, full; a rail on
   iPad), a timeline, an alert strip and one status strip for background tasks. The timeline is the Android app's: source
   time under a playhead fixed in the middle, a ruler, a filmstrip of the original frames, the subtitles (with their
   text and the bleep marks), the sound effects, rows of blurs and the cut stretches shaded; drag to scrub, pinch or -/+
   to zoom, tap to select (a bar under the timeline acts on it), drag a selected piece's edge to trim it. It shows all
   of this at peek, the open tool's lane with the sheet at half and the filmstrip with thin marks at full. Face blur is a tool: "Find faces" turns
   blur on and the detection runs in the BACKGROUND while the editor stays usable. Until it finishes, the project is
   marked pending and the export is blocked (unless the user taps "No face blur"). Every privacy feature works the same
   way: while it is on but not ready (blur pending, bleeps or voice not made, people masks missing, a warning from the
   subtitle mask), the export is refused.
3. The picture is one `AVVideoComposition` whose Core Image handler runs the render chain (`FrameEffectChain`);
   the preview and the export use the same one, so what you see is what you save. The sound is made by `AudioPlan`
   the same way. The export drops location and device metadata and fails closed if any is left.
4. Edits are one `EditModel` saved to `project.json` about half a second after each change; undo and redo are
   snapshots of it. Old projects are migrated on reading.
5. Settings > Models lists the models that are part of the app with their size in it, the speech models (download,
   size, delete; "download all" asks once, about the total) and Apple's Hebrew and English translation. Seven taps on
   the version line open the speed test (`UI/SpeedTest.swift`): a minute of a video's sound through the speech models;
   the report holds numbers and the phone's description only. whisper's encode and decode times are not measured on
   iOS ("n/a").

## Fixtures

The pure logic is tested against the web's output. `ios/ONITTests/Fixtures/` is generated from the web's TypeScript
(the reference). Run each script from the repo root, after changing the web file it names, and port the change:

| Script | Node flag | Writes |
|---|---|---|
| `make_fixtures.mjs` | `--experimental-strip-types --no-warnings` | the tracker, fusion, sensitivity, final tracks, tiles, hybrid, BlazeFace and flow fixtures |
| `make_fixtures_reid.mjs` | none (needs `npm ci` in web/, ffmpeg, Chrome) | `reid_headpose.json` (the web's own face embeddings) |
| `make_fixtures_faces.mjs` | `--experimental-strip-types --no-warnings` | `faces_logic.json` (rerun, reid, follow) |
| `make_fixtures_cut.mjs` | `--experimental-strip-types --no-warnings` | `cut_cutmap.json`, `cut_silence.json`, `cut_steady.json` |
| `make_fixtures_picture.mjs` | `--experimental-strip-types --no-warnings` | `picture_cases.json` |
| `make_fixtures_sound.mjs` | `--experimental-transform-types --no-warnings` (`cleanup.ts` uses parameter properties) | `sound_cases.json` |
| `make_fixtures_subs.mjs` | `--experimental-strip-types --no-warnings` | `subs_logic.json`, `subs_resample.json` |
| `make_fixtures_subs_privacy.mjs` | `--experimental-strip-types --no-warnings` | `subs_privacy.json` |
| `make_fixtures_subs_speak_translate.mjs` | `--experimental-strip-types --no-warnings` | `subs_speak.json`, `subs_translate.json` |
| `make_fixtures_template.mjs` | `--experimental-strip-types --no-warnings` | `template_cases.json` |

Example: `node --experimental-strip-types --no-warnings ios/scripts/make_fixtures_cut.mjs`. Node 22.18+ needs no
strip-types flag; the transform-types flag is always needed for the sound script. The generated constants in
`ONIT/Gen` come from `python3 ios/scripts/gen_shared.py` (CI runs it with `--check`).

## Tests

`.github/workflows/ios.yml` (macOS runner, simulator) runs the unit tests (`ONITTests`: the fixtures above, the edit
model, the export privacy gates, strings, the feature tests), the end-to-end detection tests on the clips of the
`test-media` branch cross-checked with Apple Vision (`DetectorE2ETests`), the sound end-to-end test, and the screenshot
UI test; it also makes an unsigned `.ipa` artifact. Nothing is published.

`ONITUITests/ScreenshotTests.swift` walks through the screens in Hebrew dark, English dark and Hebrew light, and prints
every screenshot into the job log as base64 (`ONITSHOT` lines). UI flow problems never fail it; only a crash does.
Launch switches (`ONIT_SHEET=full|half`, see `App/DemoLaunch.swift`) let it open the tool sheet without a drag.

Accessibility identifiers are stable names the UI test depends on: `<area>-<thing>` in lowercase with dashes
(`editor-export`, `group-faces`, `tab-subs-make`, `faces-find`, `export-go`, `settings-licences`), a per-item suffix
for lists (`face-chip-<trackId>`, `picture-bg-key-0`), and `alert-<id>` / `alert-action-<id>` for alerts. The full list
is at the top of `ScreenshotTests.swift` and in each feature's README. Do not rename one without changing the test.

## Scope compared with the Android app

Every feature group is there. What differs, and what is not done, is listed row by row in `../docs/parity.md`
(section "iOS app") and in each `ONIT/Features/*/README.md` ("Not done"). The main gaps:
translation (iOS 18, Apple's language pairs), sound-only export as M4A, no MP3.
Deferred review items are in `../docs/followups.md`. See `ARCHITECTURE.md` for how a feature plugs in.
