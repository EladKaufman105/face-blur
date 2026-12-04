# ONIT iOS: the detection engine

Port of the web app's NORMAL detection mode at sensitivity 0, CPU path. When in doubt the code follows the web exactly (privacy: at least as many faces as the web finds).

## Where each part comes from

| iOS file | Ported from |
|---|---|
| `scripts/gen_shared.py` -> `ONIT/Gen/Detect.swift` (`DetectConst`) | `shared/detect/detect.json` (CI runs `--check`) |
| `ONIT/Core/Fusion.swift` | `web/src/lib/fusion.ts` (`iou`, `nmsIou`, `decodeYunet`, `fuse`) |
| `ONIT/Core/Tracker.swift` | `web/src/lib/tracker.ts` `track` (+ default thresholds of `sensitivity.ts`) |
| `ONIT/Core/Cuts.swift` | `web/src/lib/cuts.ts` (the caller supplies the 64x36 BGRA thumbnail) |
| `ONIT/Core/LowConfidence.swift` | `web/src/lib/lowconf.ts` |
| `ONIT/Core/TrackEdits.swift` | `web/src/lib/tracks.ts` (new, start, end, split, shift; value types) |
| `ONIT/Engine/FaceEngine.swift` | `web/src/lib/detector.ts` (fine pass at CPU_SIDE 960, coarse pass at 480, YuNet at 640, fusion, crop re-check at 192) and `yunet.ts` |
| `ONIT/Engine/DetectPace.swift` | `web/src/lib/pace.ts` (`DetectGate`, `fullRate`, `appRate`) |
| `ONIT/Engine/Analyzer.swift` | `web/src/workers/analyze.worker.ts` (normal mode) |
| `ONIT/Engine/Pixels.swift` | the canvas work of the web (vImage scaling, rotation to upright) |

Details that matter:
- JavaScript's `Map`/`Set` order and stable sort are reproduced with arrays and explicit tie-breaks (tracker, NMS).
- The math is done in Double like JavaScript; shared Float constants are converted with `decimalDouble` so 0.6 stays 0.6.
- Frames are made upright with the track's `preferredTransform` (quarter turns, plus a mirror if the transform has one) before anything else; `Analysis.width/height` are the upright size.
- Every frame's time goes into `Analysis.times` and every frame gets the cut detector; the face detector runs on the frames `DetectGate` picks (15 a second, or the app's cadence above that; every frame of a slower clip).
- Core ML (float32, CPU and GPU, no Neural Engine): `FaceRetina.mlmodelc` and `FaceYuNet.mlmodelc` in `Bundle.main`, made from `models/` by `scripts/convert_models.py`. Microsoft's ONNX Runtime Swift package was removed from GitHub in November 2026, so the app has no ONNX Runtime; RetinaFace's two FPN upsamplings are made a constant x2 there (the same operation for sides that are multiples of 32, which every input is).

## Not ported yet

- Fast, extended (sensitive), selfie and hybrid modes; the sensitivity setting and its candidate pool (`widen`, `combineTracks`, extras).
- Camera-motion compensation, re-identification (people grouping), following, `retime`.
- WebGPU/GPU paths, the "reduced" mode and device pacing (the device is assumed to keep up: always 960 px and the full rate).
- Mirrored `preferredTransform` is handled as rotation then horizontal mirror (rare; untested).

## Fixtures and tests

`ios/ONITTests/Fixtures/` is generated from the web's TypeScript (the reference), from the repo root:

    node --experimental-strip-types --no-warnings ios/scripts/make_fixtures.mjs

(Node 22.18+ needs no flag.) It writes `tracker_input.json` (a copy of `shared/vectors/tracker/bench.json`), `tracker_expected.json`, `fusion_cases.json` and `yunet_case.json`. Rerun it after changing `tracker.ts`, `fusion.ts` or `sensitivity.ts`, and port the change. Regenerate the constants with `python3 ios/scripts/gen_shared.py`.

`DetectorE2ETests` runs the analyzer on `classroom.mp4`, `walk.mp4`, `headpose.mp4` and `portrait_rot90.mp4` (CI puts them in `ios/ONITTests/Media/`; missing clips are skipped), the first 15 s of each, and cross-checks with Apple Vision every 0.5 s: a Vision face (confidence 0.9+, width 3%+) must be inside some blur ellipse (padding 1.6); more than 10% misses fail.
