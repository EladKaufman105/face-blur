# ONIT iOS: the detection engine

Port of the web app's detection (CPU path) at the state of `develop` (checked against `36368c9`, the port's first base, and every web change since): the four modes (normal, extended, fast, selfie), the sensitivity setting, and the follow of a hand-placed blur. When in doubt the code follows the web exactly (privacy: at least as many faces as the web finds).

## Where each part comes from

| iOS file | Ported from |
|---|---|
| `scripts/gen_shared.py` -> `ONIT/Gen/Detect.swift` (`DetectConst`) | `shared/detect/detect.json` (CI runs `--check`) |
| `ONIT/Core/Fusion.swift` | `web/src/lib/fusion.ts` (`iou`, `nmsIou`, `decodeYunet`, `fuse`) |
| `ONIT/Core/Tracker.swift` | `web/src/lib/tracker.ts` `track` (thresholds and `sensitive`) |
| `ONIT/Core/Sensitivity.swift` | `web/src/lib/sensitivity.ts`: `quantize`, `levels`, `thresholds`, `selfieThreshold`, `extras`, `sameFace`, `combineTracks`, `widen` (the setting is 0...100 in steps of 5 here, 0...1 on the web) |
| `ONIT/Core/FinalTracks.swift` | `web/src/lib/partial.ts` `finalTracks` and `trackFps` (the one pipeline that makes the result's tracks in every mode) |
| `ONIT/Core/Tiles.swift` | `web/src/lib/tiles.ts` (`tilePlan`, `isFlat`, `tileDets`, `tileExtras`) |
| `ONIT/Core/Hybrid.swift` | `web/src/lib/hybrid.ts` (strides, `fusedRate`, `streamFrame`), `fusion.ts` (`hybridScore`, `streamDets`, `mergeStreams`), `pace.ts` (`FrameRate`, `follow`) |
| `ONIT/Core/BlazeFace.swift` | `web/src/lib/blazeface.ts` (anchors, decode, weighted NMS, letterbox, `faces`) |
| `ONIT/Core/Flow.swift` | `web/src/lib/flow.ts` (gray, pyramid, Lucas-Kanade, `lkChecked`, `median`) |
| `ONIT/Core/Cuts.swift` | `web/src/lib/cuts.ts` (the caller supplies the 64x36 BGRA thumbnail) |
| `ONIT/Core/LowConfidence.swift` | `web/src/lib/lowconf.ts` `lowConfidenceTracks`; `Analysis.needsFaceCheck` (Model.swift) is `isLowConfidence` |
| `ONIT/Core/TrackEdits.swift` | `web/src/lib/tracks.ts` (new, start, end, split, shift; value types) |
| `ONIT/Engine/FaceEngine.swift` | `web/src/lib/detector.ts` (fine pass, coarse pass at 480, YuNet at 640, fusion, crop re-check at 192, the sensitivity's candidate pool and extras, the tiled pass), `yunet.ts` `Yunet` and `YunetFull` |
| `ONIT/Engine/BlazeFaceEngine.swift` | `web/src/lib/blazeface-detector.ts` |
| `ONIT/Engine/DetectPace.swift` | `web/src/lib/pace.ts` (`DetectGate`, `fullRate`, `appRate`) |
| `ONIT/Engine/Analyzer.swift` | `web/src/workers/analyze.worker.ts` (all four modes) |
| `ONIT/Engine/BlurFollower.swift` | `web/src/workers/follow.worker.ts` `follow` (auto-follow of a hand-placed blur) |
| `ONIT/Engine/Pixels.swift` | the canvas work of the web (vImage scaling, rotation to upright) |

## The modes (`DetectOptions { mode, sensitivity }`, `Analyzer.analyze(url:options:...)`)

- **normal**: frames decoded at 960 px (each side a multiple of 32), the gate picks about 15 a second (`DetectGate` with the old gate at 15, or the app's cadence above that); RetinaFace fine + coarse, YuNet at 640, fusion, crop re-check of 0.4...0.8.
- **extended** (`sensitive` on the web): every frame (the gate's `all`, the rate follows the measured frame rate: `FrameRateMeter.follow`), the tracker's `sensitive` acceptance, and, for a frame bigger than the fine pass, a second decode at the frame's own size (1920 px at most) cut into 640 px tiles (15 % overlap, flat tiles skipped, boxes on a seam dropped), RetinaFace and YuNet fused per tile; the tiles' faces are only ever extra detections (`Tiles.extras`), re-checked (the likeliest 36), and join the default tracks through `FinalTracks` (`combineTracks` at sensitivity 0, `widen` above).
- **fast** (the hybrid): frames decoded at 1280 px; YuNet (`FaceYuNetFull`, any input size) at the frame's full size on every n-th frame (n = max(1, round(fps / 15)), threshold 0.3 mapped onto the tracker's scale, no crop re-check) and on every frame the fused pass runs on; the fused pass (RetinaFace + YuNet, the fine pass at 640 px as the web's CPU path starts) 2.5 a second on the gate with no old gate. A frame both ran on gets `mergeStreams`.
- **selfie**: frames at 640 px, BlazeFace full range (`FaceBlaze`, 192 px letterbox) on every frame, threshold 0.5, weighted NMS; the same tracker (its score is also the re-check's). Sensitivity lowers its threshold to 0.3.
- **sensitivity** above 0 (any mode but selfie): the thresholds move linearly (`Sensitivity.thresholds`), YuNet and RetinaFace candidates come from the fixed lower pool and the pool's faces that are not a default face are the extras (re-checked); `FinalTracks.widen` adds the tracks of each 5 % step to the default ones, never changing a box. Selfie: its extras are the faces from BlazeFace's threshold 0.3 pool.
- `Analysis.mode` is the `DetectMode` raw value, `Analysis.sensitivity` (0...100, optional so older files decode) the setting, `Analysis.reduced` is always false (see below). `Analysis.needsFaceCheck` is the web's `isLowConfidence`: low-confidence tracks, a reduced run, or a fast or selfie run.
- A missing model fails before the video is read: `AnalyzeError.modelMissing("selfie")` for selfie, `modelMissing("FaceYuNetFull")` for fast.

## Following a hand-placed blur

`BlurFollower().follow(url:times:fps:from:box:direction:guides:progress:isCancelled:)` returns a `FollowResult(first, boxes)`: the median flow of an 8 x 8 grid of points in the box on 320 px gray frames, pulled halfway onto a found face it overlaps (the tracks given as `guides`), stopping when fewer than 8 points hold, the box leaves the frame, at a cut, or 20 s from the start; the boxes are smoothed (0.025 s position, 0.2 s size). It decodes only the frames it needs (`AVAssetReader` with a time range) on its own queue.

Details that matter:
- JavaScript's `Map`/`Set` order and stable sort are reproduced with arrays and explicit tie-breaks (tracker, NMS, "the likeliest first").
- The math is done in Double like JavaScript; shared Float constants are converted with `decimalDouble` so 0.6 stays 0.6. The tracker compares Float scores, so a threshold that is not a Float (a sensitivity's) is stored as the smallest Float at or above it (`Sensitivity.ceilFloat`): `score >= t` then answers as the web's Double comparison does. A score that is computed in Double (BlazeFace's, the YuNet stream's mapped one) is stored rounded up for the same reason: never below the web's.
- Frames are made upright with the track's `preferredTransform` (quarter turns, plus a mirror if the transform has one) before anything else; `Analysis.width/height` are the upright size.
- Every frame's time goes into `Analysis.times` and every frame gets the cut detector.
- Core ML (float32, CPU and GPU, no Neural Engine): `FaceRetina.mlmodelc`, `FaceYuNet.mlmodelc`, `FaceYuNetFull.mlmodelc` (fast) and `FaceBlaze.mlmodelc` (selfie) in `Bundle.main`, made from `models/` by `scripts/convert_models.py`. Microsoft's ONNX Runtime Swift package was removed from GitHub in November 2026, so the app has no ONNX Runtime; RetinaFace's two FPN upsamplings are made a constant x2 there (the same operation for sides that are multiples of 32, which every input is). `FaceYuNetFull` is YuNet with the input's height and width opened (as the web's `yunet_full.onnx`, `web/scripts/yunet_dynamic.py`).

## Web changes since `36368c9` that do not change normal mode at sensitivity 0 (audited)

`detector.ts`: the tiles (extended only), the low-memory profile and buffer reuse, the ORT loader, `releaseAll`; `tracker.ts`: only the exports `openTailFrames` / `trackerReach` (the preview's cover); `yunet.ts`: the ORT loader; `analyze.worker.ts`: the preview's partial tracks, container fps (`containerFps` is the median of the packets' times, the same number as the decoded frames' median that iOS uses), the second decode, the low-memory profile, the reid step, the thumbnails; `shared/detect/detect.json`: the tile constants; `fusion.ts`, `cuts.ts`, `pace.ts`, `sensitivity.ts`, `lowconf.ts`, `tracks.ts`: unchanged.

## Not ported

- The analysis only keeps the crops for grouping (`Analysis.reidPlan`, web `planOf`); the grouping itself is in Features/Faces.
- `retime`, the preview's partial tracks and cover (`partial.ts` `partialTracks`: iOS shows the result), thumbnails.
- Pacing (`pace.ts` `pace`, `Pacer`, the GPU check, the pool of workers), the stream's `StreamPace` / `StreamTimer`, coverage (`coverage.ts`) and the "reduced" mode: the device is assumed to keep up, so the stride, the rates, the sizes and the tiles never drop (the analysis takes longer instead), and `Analysis.reduced` is never set. The web's low-memory profile is not ported either.
- "Run detection again" merging (`rerun.ts` `mergeRerun`, `mergeFlags`): only `Sensitivity.sameFace` it uses is here.
- `camera.ts` (reframing and steadying for export, not detection) and the camera-motion measure (`flow.ts` is used by the follower only; the tracker has no camera-motion compensation on the web either).
- Mirrored `preferredTransform` is handled as rotation then horizontal mirror (rare; untested).

## Fixtures and tests

`ios/ONITTests/Fixtures/` is generated from the web's TypeScript (the reference), from the repo root:

    node --experimental-strip-types --no-warnings ios/scripts/make_fixtures.mjs

(Node 22.18+ needs no flag.) It writes `tracker_input.json` / `tracker_expected.json` (the tracker on `shared/vectors/tracker/bench.json`), `fusion_cases.json`, `yunet_case.json`, `sensitivity_cases.json`, `final_tracks.json` (`finalTracks` in extended, sensitivity and selfie), `fps_cases.json`, `tiles_cases.json`, `hybrid_cases.json`, `blaze_case.json` and `flow_case.json` (the follower's `flowStep` and `smoothBoxes` are cut out of `follow.worker.ts` at generation time and run there). Rerun it after changing any web file named above, and port the change.

`DetectorE2ETests` runs the analyzer on `classroom.mp4`, `walk.mp4`, `headpose.mp4` and `portrait_rot90.mp4` (CI puts them in `ios/ONITTests/Media/`; missing clips are skipped): normal (the first 15 s of each), fast (6 s of each), extended (2 s of walk and portrait_rot90), a sensitivity-100 run of walk (it keeps every box of the default run), and selfie on headpose (skipped when `FaceBlaze` is not in the app). Each cross-checks with Apple Vision every 0.25 s: a Vision face (confidence 0.5+, width 2%+) must be inside some blur ellipse (padding 1.6); more than 10% misses fail; the `ONIT E2E` line names the mode.
