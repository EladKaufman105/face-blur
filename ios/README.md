# ONIT for iPhone and iPad

A native iOS/iPadOS version of ONIT: a privacy video editor that finds and blurs faces
entirely on the device. The UI is Hebrew (right to left, the default) and English, dark by
default. Nothing is uploaded; the video never leaves the device.

The Android app is in `../app`, the browser version in `../web` (the best reference for
behaviour, wording and look).

## Build

You need a Mac with Xcode 16 (iOS 17.0 deployment target).

```sh
brew install xcodegen
python3 -m pip install -r ios/scripts/requirements-models.txt
python3 ios/scripts/convert_models.py      # writes ios/ONIT/Models/*.mlpackage (from ../models)
cd ios
xcodegen
open ONIT.xcodeproj
```

`xcodegen` reads `project.yml` and writes `ONIT.xcodeproj` and `ONIT/Info.plist`; both are
generated and git-ignored, as are the Core ML models in `ONIT/Models/`. The app has no third-party packages.
Set a development team in the target's Signing settings to run on a device.

## Layout

```
ios/
  project.yml            XcodeGen spec (targets ONIT, ONITTests, ONITUITests, scheme ONIT)
  ARCHITECTURE.md        the extension points and "how to add a feature"
  ONIT/
    App/                 @main app and navigation, settings, TaskCenter, the string tables (L10n, Strings, ShellStrings), palette and font
    Core/                Model.swift (the data contract shared with the engine), the tracker, the track edits
    Engine/              the detection engine: models, tracker, Analyzer
    Gen/                 generated tables
    Edit/                EditModel (the one Codable edit value), TimeMap, EditorAlert
    Features/            one folder per feature: Faces (done), Subs, Sound, Picture, Cut (edit slots only); FeatureRegistry; Shared
    Projects/            ProjectStore: projects on disk (project.json, the video, thumb.jpg)
    Render/              the render chain (FrameEffect, VideoCompositionFactory, RenderPipeline), AudioPlan, ExportPlan, Exporter, FaceBlurRenderer
    UI/                  Home, Settings, and Editor/ (EditorView, EditorModel, groups, panels registry, timeline, strips, stage, export sheet)
    Resources/           Assets.xcassets (AppIcon, AccentColor), localized InfoPlist.strings
  ONITTests/             unit tests, Fixtures/ and Media/ (Media/*.mp4 is filled by CI)
  ONITUITests/           the screenshot walk-through
```

The face models are the web app's (`../models/retinaface_mv2.onnx`, `../models/face_detection_yunet_2023mar.onnx`),
converted to Core ML float32 by `scripts/convert_models.py` (each step checked against ONNX Runtime; on a Mac,
`--verify` also runs the Core ML models and compares them with ONNX Runtime on several input sizes; CI does).
The Allo Hebrew font is bundled from `../app/src/main/assets/fonts`.

## How it works

1. Home ("thumb": a header row, the projects above a dock with "Choose a video"). A video picked from Photos or
   Files is copied into `Application Support/Projects/<uuid>/`, with a thumbnail and `project.json`, and
   **opens straight in the editor**.
2. The editor has five groups (Faces, Edit, Picture, Subtitles, Sound), a timeline, an alert strip and one status
   strip for background tasks. Face blur is a tool: in the Faces group "Find faces" turns blur on and the
   detection (`Analyzer`: every frame time, detections about 15 times per second, then the offline tracker) runs in
   the BACKGROUND while the editor stays usable. Until it finishes, the project is marked pending and the export is
   blocked (unless the user taps "No face blur"); a finished analysis is never overwritten by a stale run;
   leaving the editor cancels a running detection.
3. The picture is one `AVVideoComposition` whose Core Image handler runs the render chain (face blur today);
   the preview and the export use the same one, so what you see is what you save. The export drops location and
   device metadata and fails closed if any is left.
4. Edits are one `EditModel` saved to `project.json` about half a second after each change; undo and redo are
   snapshots of it. Old projects (before the edit model) are migrated on reading.

## Scope compared with the Android app

Done: home, the editor shell, the Faces group (face blur: find, edit, look), export. The other four groups are
wired panels that say "Coming soon on iPhone": subtitles, sound (voice change, bleeps, sound effects), picture
(background, frame format, watermark), edit (cut, stabilize). Not yet: templates, batch ("Several videos").
See `ARCHITECTURE.md` for how each plugs in.
