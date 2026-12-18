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
  project.yml            XcodeGen spec (targets ONIT and ONITTests, scheme ONIT)
  ONIT/
    App/                 @main app, settings (language, theme, last look), the string table (L10n), palette and font
    Core/                Model.swift (the data contract shared with the engine) and the track edits
    Engine/              the detection engine: models, tracker, Analyzer
    Gen/                 generated tables
    Projects/            ProjectStore: projects on disk (project.json, the video, thumb.jpg)
    Render/              FaceBlurRenderer (CoreImage), VideoCompositionFactory, Exporter
    UI/                  Home, analysis progress, editor (player, timeline, face chips, look), export sheet, settings
    Resources/           Assets.xcassets (AppIcon, AccentColor), localized InfoPlist.strings
  ONITTests/             unit tests, Fixtures/ and Media/ (Media/*.mp4 is filled by CI)
```

The face models are the web app's (`../models/retinaface_mv2.onnx`, `../models/face_detection_yunet_2023mar.onnx`),
converted to Core ML float32 by `scripts/convert_models.py` (each step checked against ONNX Runtime; on a Mac,
`--verify` also runs the Core ML models and compares them with ONNX Runtime on several input sizes; CI does).
The Allo Hebrew font is bundled from `../app/src/main/assets/fonts`.

## How it works

1. A video is imported from Photos or Files and copied into
   `Application Support/Projects/<uuid>/`, with a thumbnail and `project.json`.
2. The engine (`Analyzer`) reads every frame time, detects faces about 15 times per second
   and tracks them: a list of `Track`s, one box per frame. It runs once per project.
3. The editor shows the video through an `AVVideoComposition` whose Core Image handler draws the
   blurs (`FaceBlurRenderer`). The export uses the same composition, so the preview is what is
   saved. If the analysis fails there is no editor and no export: a video is never exported
   un-blurred without the user having seen the warning.
4. Edits (turn a blur off, start/end/split, size, move, add by hand, look) are saved to
   `project.json` about half a second after each change, and can be undone and redone.

## Scope compared with the Android app

Face blur only for now. Not yet on iOS: subtitles, voice change, speakers, sound effects,
background replacement, templates, batch.
