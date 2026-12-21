# Face detection in the web app

The web app finds faces as the Android app does: the same RetinaFace fused with the same YuNet
(`face_detection_yunet_2023mar.onnx`, the app's own file, copied to the site at build time), with
ONNX Runtime Web (RetinaFace on WebGPU when the browser has it, checked against the CPU on the
first frames with faces, else WebAssembly; YuNet on WebAssembly), at 1280 px on the GPU or 960 px
on the CPU, on at least as many frames as the app (below).

With one detector (on the GPU, or a single one on the CPU), YuNet runs in a worker of its own, at
the same time as RetinaFace (one ONNX Runtime can't run two models at once); if that worker fails
or doesn't answer within 10 s, YuNet runs in the detector's thread from then on (made only then).
In the CPU's detector workers (the cores busy already), after RetinaFace.

## Which frames

The full rate is 15 detections per second of video or the app's own cadence, whichever is more
(`fullRate` in `web/src/lib/pace.ts`). The app's `FaceAnalyzer` detects on every n-th frame,
n = fps / 15 rounded (at least 1): every frame of a 20 fps clip (20 a second), every second frame
of a 31 to 35 fps one (15.5 to 17.5), every third of a 50 fps one (16.7), every second of a 23.976
or 30 fps one (12 and 15: there the web's 15 is more). It is never under 15 a second, whatever
the nominal frame rate (read from the first packets, it can be low: a dark start, a screen
recording with a long first frame, where the frames then come faster); a clip that really has
fewer frames is detected on every frame. Wide detection: every frame, at the frame rate measured
as the frames come (`FrameRate`: the median of the last 31 intervals; the nominal one when within
3% of it): a screen recording that reads 8 fps and runs at 60 has a full rate of 60, which the
pace can lower (to 8 a second at least) on a device that can't keep it up; every frame only while
the rate covers the frames (`follow()`).

The frames are picked on a fixed schedule (`DetectGate`): each detection is due a period (1 /
rate) after the last one was due, not after the frame that met it. The old gate (the next frame at
least a period after the last detected one) rounded every gap up to whole frames: 15 a second gave
12 on a 24 or 25 fps clip, 10 on a 20 fps one, 12.5 on a 50 fps one, 10.3 on a 31 fps one, and on
WebM (times rounded to the millisecond) it could drop a frame more. The schedule detects on
min(rate, fps) frames a second on steady timestamps (exact, WebM's milliseconds, MP4's 1/90000).
It never runs ahead of the frames, nor more than a period behind them: after a hole in the frames
(a dropped stretch, a pause of a variable-rate clip) it takes the next frame, at most one more to
catch up, and goes on. A cut's frame is always detected and starts the schedule again; wide
detection at its full rate takes every frame.

The old gate runs beside the schedule, as it was (its own last frame, the same rate, at most 15 a
second, or the nominal frame rate in wide detection), and every frame it takes is detected too. On
variable frame rates, jitter or holes the schedule alone could leave out a frame the old gate took
and so leave a longer gap; with both, the frames detected are a superset of the old gate's at that
rate: no stretch of 2 s has fewer and no gap is longer, on any timestamps. A frame the old gate
takes moves the schedule to it. The cost, on a device that keeps up: on the review's mix of clips
about 3% more detections than the schedule alone; on steady clips none at 20, 29.97, 30, 59.94
and 60 fps, about 7% at 23.976 to 24 fps (16 a second), 11% at 25 (16.7), and a third to a half
where the full rate is over 15 and out of step with the old gate's (31 fps: 20.7 a second; 48 and
50 fps: 24 and 25).

## A slow device

A device too slow for that detects lighter, stepwise (`web/src/lib/pace.ts`). The rate follows the
whole detection's time; the frame's size follows RetinaFace's own passes (fine + coarse), as YuNet
runs on a fixed 640 x 640 input whatever the size. On the CPU a smaller frame first (960, then 640
px), then fewer detections a second (down to 8, the app's floor; it was 4); on the GPU a smaller
frame only when RetinaFace is what is slow (1280 -> 960 px over 80 ms, the app's threshold; 960 ->
640 px over 200 ms, the web's old rule), else fewer detections. The frame steps back up when
timings recover. The timings are taken in windows of 4 detections after the first few; the GPU's
check against the CPU (which runs until 3 frames with faces were seen, so on a video with none all
along) is taken out of a detection's time. The rate is judged by the frames it covers (min(rate,
fps)) against the full rate's: under 80% is reduced. A clip with fewer frames a second than 15
needs no more than that, and the frame isn't shrunk to reach 15. The frames covered are judged
against the frame rate measured (a nominal rate that reads high doesn't make a full detection
look reduced); the frame's size against min(15, the nominal rate), as the detection before did.

It is never weaker than the web's detection before YuNet (RetinaFace alone at 960 px on the GPU,
640 px on the CPU, 600 ms of detection per second of video): the frame never goes below that
detection's size on the device, and the rate never below the rate it would have had (estimated
from RetinaFace's fine pass, scaled to 640 px, which overestimates that rate) nor below 8 a
second; at a rate, every frame its gate took is detected. YuNet's cost can
make the analysis take longer, never lighter. `web/tests/fusion.cjs` checks both on simulated
devices (fast and slow GPUs, CPUs with one to four detectors, a cheap or costly YuNet).

## Which detector runs, and on how many cores

Two owner devices both ended at 640 px and 4 detections a second. One was a ChromeOS laptop (GPU fp16,
374 ms a detection, "waves 1/2"), the other a browser whose WebGPU was a software adapter ("the CPU is faster
here (273 vs 785 ms)", then one detector on 16 cores: "waves 1/16"). What was found and changed
(`web/src/lib/devicediag.ts`, `detector.ts`, `workers/analyze.worker.ts`; the numbers are in the PR that made it):

- A software WebGPU adapter (`adapter.info.isFallbackAdapter`, or one that names itself SwiftShader, llvmpipe, WARP / "Microsoft
  Basic Render Driver") is never used: it is WebGPU on the CPU, several times slower than the CPU's own
  WebAssembly with the workers. When the workers will take over, the detector builds no CPU session or YuNet worker of its own.
  A GPU whose session can't be created reads "GPU failed: ..." (not "no WebGPU adapter").
- When detection leaves the GPU (software adapter, the check finding the CPU faster, a GPU that fails) on a device with 4 or
  more cores, the CPU workers start then, as they do with no GPU. It used to carry on with one detector on one core. On two
  or three cores it still does: one detector with YuNet in a worker of its own overlaps the two, which two workers (each
  runs YuNet after RetinaFace) didn't beat in the runs made.
- The workers: one per core but two (`poolSize`), no more than the memory allows (8 GB reported: up to 6, about 2 GB of heaps; 4 GB: 3; else 2) and
  four on a phone or tablet (a touch-primary device counts as one even when its browser asks for the desktop site). Never fewer than before. Each runs one WebAssembly thread: the frames are the parallel work, which
  needs no synchronising between threads.
- The GPU-vs-CPU check compares the GPU with the CPU workers that would run side by side (each counted at 75%: 2 workers on 2
  cores measured 7.28/s against 4.74), YuNet's time included (it runs after RetinaFace in each worker), not with one core, and
  only counts runs after the GPU has run that shape once. The check's timings (GPU, CPU and YuNet at the same frame size, YuNet
  timed with its worker idle and averaged over its own samples) never extrapolate a time from another size.
- A GPU that works is left for speed only when the pace itself would have lowered detection on it (`leaveGpuForSpeed` in
  `lib/pace.ts` runs `pace` on the GPU's own warm detections, after the check, for the rate this clip needs: fast 5 a second,
  normal min(15, fps), sensitive every frame) and the CPU is faster at that size. A GPU that keeps up (an iGPU doing 1280 px in
  60 ms, fast mode at 100 ms, a 10 fps clip at 90 ms) stays. Until a warm window exists the decision waits. When a working GPU is
  left, the pace keeps the GPU's size (1280) as its baseline, so the lower CPU size is flagged `reduced` (its notice, the
  batch's flag). Fast mode on the CPU stays at 640 (no step up to 960 that gets taken back). The workers start before the GPU is
  left; if they can't, the comparison is against one detector (YuNet overlapping) or the GPU stays.
- A detection that ran a shape on the GPU for the first time (shaders compile: seconds on a weak GPU) is left out of the pace
  (`Timing.cold`). Each size step of the pace is a new shape; its compile read as a slow device and shrank the frame again.
  Nothing becomes lighter because of this: a device that is slow in steady state is still paced down as before.
- The label said "fp16" after a half-precision GPU run had moved to the CPU's float32 model; it now says what runs.
- The stats panel's "Copy details" report lists what we can't see from here: the GPU adapter and shader-f16, how many
  nodes ONNX Runtime put on the GPU and on the CPU, the first run's time (shader compiling), the WebAssembly threads and
  SIMD, cross-origin isolation (the page's, through its service worker) and the detector pool (running, wanted, cores, memory).
  The node placement is measured only when the stats panel is opened (a verbose session in a worker of its own, so the runtime's
  log stays out of the console), never in a normal analysis. Asked while the GPU-vs-CPU check runs, it starts when the check ends, so its work doesn't disturb the check's timings.

## What was really detected

The analysis also measures what detection really covered, from the frames that got a detection
(`web/src/lib/coverage.ts`), per shot: D, the detections a second, over sliding windows of 2 s
(windows under 1 s, the end of a short shot, aren't judged); G, the longest gap between two
detections in a shot (frames and seconds); whether each cut's frame was detected; and S, the
smallest fine pass that ran and whether YuNet ran. A window is short when it has fewer detections
than its need, less one frame interval's (under one detection: the schedule may take its last
frame up to a frame after it was due). The need, per frame interval, is N at the frame rate the
frames really come at (1 / the interval, not the nominal rate): N = min(80% of the full rate, at
most of the frames, 97% of the app's cadence) (23.976 fps: 11.6, so the app's every second frame
isn't reduced; 30 fps: 12; 20 fps: 16; 10 fps: 8; wide: 80% of the frames). On a steady clip that
is N; a stretch of a variable-rate clip with fewer frames needs fewer, a hole in the frames almost
nothing. A gap of over 2 s within a shot (no window holds two detections; also to a shot's end,
or a shot with none) is short when it needed a detection or more. Between two detections around
an interval longer than a period at the rate aimed at (a hole in the frames), the need is at most
one: a schedule at that rate can take no more there. The stats panel ("Detected",
"Longest gap", "Strength" under more details), its copied report and the result's log line show
D, G and S.

A video is `reduced` when the pace says so (a smaller frame than the start, or a rate covering
under 80% of the full rate's frames), when a window measures short, when YuNet is missing or
failed, or with a test's weaker tune (`?detect=` on localhost). `web/tests/fusion.cjs` checks on
simulated clips (8 to 60 fps; exact, millisecond and 1/90000 times; variable frame rates, holes,
cuts, short clips) that a device that keeps up is never noticed, that one under the need is, that
any rate from 8 up keeps gaps within the tracker's limits (round(0.25 x fps) + 1 frames, 0.7 s),
and that on simulated devices the detections are never fewer, nor the gaps longer, than develop's
and PR #37's rules. `web/tests/gate.cjs` measures it in the browser on a clip at 20, 24, 25 (WebM),
30 and 31 fps.

A reduced detection is never silent: the video is marked `reduced`, the editor (and the "no faces"
screen) keep a notice, a batch flags the video, "blur and save straight" stops at a screen that
offers the editor (as it does for faces with no clear detection behind them), and the score
thresholds drop (RetinaFace 0.25, YuNet 0.3), so that two weak detections that agree can add up, in
the fusion, to a face the tracker keeps (it keeps faces from 0.4; the re-check of uncertain faces
looks at those from 0.4 up to the clear 0.8).

## Fast detection

A third mode beside normal and extended, for long videos (`fast` in the analysis request and in
templates; the app's `DetectMode.FAST`). It is a hybrid of two streams into the one tracker (the
owner's decision, from the "ONIT Fast mode benchmark" report, option A):

- **The YuNet stream:** YuNet on every n-th frame at the frame's full size (the frames are decoded
  at 1280 px, the app's `maxSide`), 15 a second or every frame of a slower video (n =
  `max(1, round(fps / 15))`), score threshold 0.3. Its scores are mapped onto the tracker's scale
  (0.3 becomes the tracker's cut 0.4, 1 stays 1: `hybridScore`), with no crop re-check.
- **The fused pass:** RetinaFace + YuNet (at 640 px, as before) at 2.5 a second, with the
  re-check of uncertain faces. Its frames also get a stream run, and on such a frame the two lists
  merge by the fusion's NMS at 0.4 (`mergeStreams`: the higher score wins, the fused pass's
  re-check is kept).
- The same tracker as normal detection, fed exactly as normal detection feeds it.

The values are in `shared/detect/detect.json` (`HYBRID_YUNET_RATE` 15, `HYBRID_FUSED_RATE` 2.5,
`HYBRID_YUNET_THRESHOLD` 0.3), shared with the app; `FAST_RATE` (5) is what the fused pass goes
back to if the stream is lost. The pure parts are `web/src/lib/hybrid.ts` and `fusion.ts`.

Why full size: YuNet at 640 px gave 44.5% recall in the benchmark and lost most small faces; at
full size it gave 80% alone and 88.1% in the hybrid.

### YuNet at full size in the browser

The web YuNet file declares a fixed 640 x 640 input, but the graph is shape-agnostic (its
Reshape nodes take -1 and its Resize nodes scale by 2; OpenCV's `FaceDetectorYN` relies on that
with `setInputSize`). `web/scripts/yunet_dynamic.py` makes `yunet_full.onnx` from the app's own
file at build time (`copy-assets.mjs`): the same weights and nodes, with the input's height and
width (and the outputs' anchor counts) left open. The OpenCV Zoo has no dynamic YuNet of its
own: its `face_detection_yunet_2023mar.onnx` is byte-identical to the app's (SHA-256
`8f2383e4...2fa4`, reachable on github.com's media URLs), so there is nothing to pin or
download. `YunetFull` (`web/src/lib/yunet.ts`) draws the frame as it is in the top left corner
of an input padded to a multiple of 32 with black, as `FaceDetectorYN` pads, and decodes with the
padded grid (`decodeYunet`).

The two options were measured against OpenCV's `FaceDetectorYN` at the frame's size (threshold
0.3, NMS 0.3) on frames from classroom, classroom60, stress_cuts, walk, headpose and
portrait_rot90 (24 frames each, at most 1280 px on the long side; a match is IoU above 0.5):

| Method | OpenCV's faces found | Faces it returned that OpenCV has |
|---|---|---|
| Dynamic-input model (chosen) | 327 / 327 | 327 / 327 |
| Overlapping 640 x 640 tiles (step 448), merged by NMS | 326 / 327 | 326 / 347 |
| 640 px (what Fast ran before) | 323 / 327 | 323 / 337 |

The dynamic model gives the same faces as OpenCV; tiles add boxes cut by the tile borders and
cost about four runs of the model for one 1280 x 720 frame.

### The pace, and never silent

- A stream rate is a whole number of frames: the stride for at most `rate` a second is
  `ceil(fps / rate)`, the target's is `max(1, round(fps / 15))`. The stream is `reduced` when its
  stride is larger than the target's (`streamReduced`). Its size never drops below the frame's:
  no silent fall to 640 px. A device that can't hold it only gets fewer frames, and says so.
- `StreamPace` steps from the stream's warm measured run times (the median of a window of 6 runs
  after 3 warm-up runs): capacity = 1000 ms / time (one YuNet worker); under the target's rate for
  two windows in a row, the stride is `ceil(fps / capacity)` (a busy core for a moment delays the
  runs but drops no frame: only the stride does); back to the target only with 15% to spare. The
  measured frame rate moves the target stride along.
- A YuNet failure (the model can't load, or a run fails: the worker, then the analysis thread's
  fallback) calls `reduce()` at once. With no YuNet runtime left, the fused pass goes back to
  5 a second and the video stays reduced.
- The fused pass is paced as before at 2.5 a second (the rate never goes under it; the frame's
  size is judged against it). The GPU is judged only from warm measured runs
  (`leaveGpuForSpeed`), with the same target rate.
- A test's pin (`?detect=ynrate:5`, on localhost only) that is weaker than the target sets
  `reduced`; `?detect=stream:0` runs the old Fast (no stream) as the baseline of the browser test.
- On a CPU-only browser a full-size YuNet run is a few hundred ms of WebAssembly (about 130 ms
  for 1280 x 720 on one core here), so the stream usually runs under its target there and the
  video is marked reduced, with the notice. A phone with a GPU doesn't change that: YuNet is on
  WebAssembly. Test on a real device.

### Numbers behind the decision (the benchmark, simulated speeds)

10 hard crowd clips, 310 faces:

| Mode | Recall | Faces with a gap of 0.5 s or more | of those, 48 px or larger | Stray boxes (box-s/min) | CPU | GPU |
|---|---|---|---|---|---|---|
| Normal | 83.9% | 98 | 7 | 48 | 1.0x | 1.0x |
| Fast before | 75.1% | 148 | 18 | 29 | 2.5x | 2.2x |
| Hybrid 0.3 | 88.1% | 87 | 8 | 116 | 2.7x | 1.9x |

On ordinary footage (8 clips) both Fast modes reach about 99.5%, and the hybrid adds no stray
boxes. The extra stray boxes in crowds are a deliberate trade-off: a missed face is a privacy
failure, a stray blur is cosmetic and the user can fix it in the editor. The speeds are
simulated; test on a real phone (CPU-only and GPU) before a release.

### The rest

- Which frames: the stream on `streamFrame` (every n-th frame, and every frame the fused pass
  runs on); the fused pass on DetectGate's schedule at 2.5 a second, without the old gate; every
  cut's frame gets both.
- What was really detected (the stats panel's D): the fused pass's, judged against 2.5 a second
  (`needRate(fps, false, 2.5, true)`). The stream's own runs, faces and stride are in a log line just
  before the result's (`stream runs N, faces M, stride S of F fps, size WxH`).
- Never silent: its warning under the choice ("Fast detection misses fewer faces than before, but
  it may also blur a few things that aren't faces. In a crowd, check the result in the editor
  before you share it."; a shorter pill over the video on a phone), on the check and "no faces"
  screens and in the editor for as long as the video is open; the video is flagged like low
  confidence (`isLowConfidence`), so a batch flags it and "blur and save straight" stops at the
  check screen. The stats panel shows the mode.

`web/tests/hybrid.cjs` (pure) checks the strides, reduced-when-the-target-is-missed, the stream's
pace, its scoring, the merge and the tracks (a face only the stream sees is kept; the old Fast
loses it). `web/tests/fusion.cjs` still checks the old Fast's pace (what the fused pass goes back
to). `web/tests/fasthybrid.cjs` runs the classroom clip in the browser: YuNet's stream runs (its
counter is above 0) and the hybrid finds at least as many face tracks as the old Fast;
`web/tests/fast.cjs` measures the mode's run, notice and flag.

## Selfie detection

A fourth mode for a talking head (`selfie` in the analysis request and in templates; the app's
`DetectMode.SELFIE`). MediaPipe's BlazeFace full range (Apache-2.0, `blaze_face_full_range`, the
float16 TFLite model from `storage.googleapis.com/mediapipe-models/.../float16/1/`) on every frame,
and nothing else: no RetinaFace, no YuNet, no crop re-check, no pace to keep. The same tracker and
blur follow. On clips of one close face it found every face on every frame; it misses about 60% of
faces under 48 px, so small or distant faces in the background may stay unblurred, and the app says so.

- The model: the frame is letterboxed into 192 x 192 (scaled to fit, black bars), pixels as
  (v - 127.5) / 127.5; 2304 anchors (one per cell of a 48 x 48 grid, stride 4), 16 numbers each
  (the box and six landmarks) and a score as a logit. Decoding, the score threshold 0.5 and the
  weighted NMS (IoU 0.3, boxes averaged by score) are MediaPipe's own calculators', in
  `web/src/lib/blazeface.ts` and the app's `BlazeFace.kt`. `scripts/blazeface_ref.py` is a Python
  reference that reproduces MediaPipe's FaceDetector task (scores within 1e-6, boxes within 2 px,
  the same faces, on three clips); `web/tests/blazeface-fixture.json` and the app's
  `BlazeFaceFixture.kt` are its results, and both decoders are tested against them.
- The web runs it as `models/blazeface_full_range.onnx` (2 MB), converted from the TFLite file by
  `scripts/blazeface_to_onnx.py` (no TensorFlow; the ONNX gives the TFLite's outputs to within
  2e-4 on real frames), on ONNX Runtime Web's WebAssembly, in the analysis worker (one detector,
  frames decoded at 640 px). The app runs the TFLite file on the LiteRT interpreter on the CPU
  (a 192 px model takes milliseconds; a GPU delegate would need the agreement check the face
  models' GPU pass has).
- The tracker takes BlazeFace's score as the crop re-check's too (`verify = score`): it runs alone,
  so a face needs 4 detections, or 2 over 0.9 for a very short one, as with a re-check.
- Sensitivity: BlazeFace's threshold goes from 0.5 (0: the default exactly) to 0.3 at 1, lower at
  every 5% step. Like the other modes, the default detections are kept whole and the faces from a
  fixed lower pool (0.3) that are not a default face are added step by step (`selfieThreshold`).
- Never silent: its warning under the choice (he: "מצב סלפי מהיר מאוד, אבל מיועד לאדם אחד קרוב
  למצלמה. פנים קטנות או רחוקות ברקע עלולות לא להיטשטש. צפו בתוצאה לפני שמשתפים."; en: "Selfie mode
  is very fast, but it's made for one person close to the camera. Small or distant faces in the
  background may not be blurred. Watch the result before you share it."), kept in view with the
  settings folded, on the check and "no faces" screens and in the editor (a pill on a phone); the
  video is flagged like low confidence, so a batch flags it and "blur and save straight" stops at
  the check screen. In a template: `selfie: true`, with `sensitive` and `fast` false, so an older
  version reads normal detection (never weaker).

`web/tests/blazeface.cjs` (pure) and `web/tests/selfie.cjs` (browser) check it.

## Sensitivity

One number from 0 to 1, in steps of 5% (the slider under the mode; `sensitivity` in templates).
It only ever blurs more: 0 is the default detection exactly (no extra work), and no threshold goes
above its default (a privacy floor). Above 0 each of the tracker's thresholds goes down linearly
(`thresholds()` in `web/src/lib/sensitivity.ts`, the app's `DetectTuning.kt`):

| threshold                                  | 0 (default) | 1 (most) |
|--------------------------------------------|-------------|----------|
| detection cut (fused score, DET_THRESHOLD) | 0.40        | 0.25     |
| tracklet birth                             | 0.45        | 0.30     |
| strong evidence                            | 0.60        | 0.45     |
| crop re-check evidence                     | 0.50        | 0.30     |
| crop re-check, very short tracklet         | 0.90        | 0.70     |

What counts as a clear face (0.8: no re-check needed, no "check the faces" flag) doesn't move.

The detectors' own thresholds don't move with the slider. Above 0, beside the default candidates,
each detection also takes a fixed lower pool from the same runs of the models: RetinaFace's from
0.20 (decoded a second time from the same outputs), YuNet's from 0.25 (YuNet runs once, from that
threshold; its default faces are those from 0.4 up, the same as before, as its NMS keeps the higher
scores first), and a face YuNet alone finds from 0.45. The pool is fused as the default faces are;
its faces from the cut up that are not a face the default detection has (IoU over 0.3) are the
extra detections, re-checked on a crop too (up to 12 a frame, the likeliest first). The default
detections are made, and re-checked, exactly as without the setting.

The tracks: the default tracker on the default detections, as before, and kept whole. Then for each
5% step up to the setting, the tracker with that step's thresholds on the default and extra
detections (from that step's cut up); its tracks are added (`widen`, `combineTracks`): one that is
mostly a face already there (IoU over 0.3 on at least half the frames they share) only adds its
frames before and after that track, any other is another face. A step never changes or takes away a
box, so a higher sensitivity has every box a lower one has, and the extra detections at a higher one
include those at a lower one. A track the extra faces add has no clear detection behind it, so a
batch flags the video for a look.

A sensitivity never makes the default detection lighter on a slow device, and its extra work is
never dropped: the time of that work (the pool's decoding and fusion, the wait for YuNet, the
re-checks of the default faces from the cut up to 0.4 and of the extra ones) is kept out of the
timings the pace follows, as the GPU's check is (`extraMs`), so the rate and the frame's size are
those of sensitivity 0 (YuNet's whole wait counts, more than its extra candidates cost: the pace
can only hold on longer). The app does the same with the frames' wait for a detector: the
detectors' time on the extra work (the pool's decoding, YuNet's whole run, the fusion, the extra
crops) comes out of the wait before its pace steps (`DetectTuning.blockedWithoutExtras`), and the
extra crops neither vouch for nor strike the GPU or fp16. Its YuNet runs once (from the pool's
threshold, the default faces those over 0.4, the same faces by OpenCV's NMS), as here. (One thing on
Android depends on timing whatever the sensitivity: which clear faces skip their re-check (followed
for several detections) and when a GPU detection leaves out its coarse pass (no big face in the
one before), as its workers finish out of order.) A higher
sensitivity re-checks every extra face a lower one does. A template's sensitivity between steps
rounds up to the next 5%.

`web/tests/fusion.cjs` checks that 0 is the default exactly (thresholds, the tracker, no tracker run),
that the thresholds only go down, that YuNet's faces from a threshold up don't depend on the lower
ones, that the extra detections are nested, and on 150 simulated scenes (weak faces, clutter) that a
higher sensitivity never covers fewer face-frames than a lower one and never changes a default track
(and that it does find more), and on simulated devices (CPUs and GPUs that just keep up, and slow
ones) that a sensitivity's extra time changes no step of the pace. The app's `DetectModesTest` does
the same on the JVM, with its adapt steps on simulated devices (each 5% step never lighter than
the one below, the extra work never tipping a device that keeps up), the extra re-checks nested,
and YuNet's faces from the pool's threshold against OpenCV's NMS.

## Small, distant faces in Extended: the tiled fine pass

The fine pass runs at 960 px on the CPU (1280 on the GPU), and the analysis decodes its frames at the same size. A
1080 x 1920 portrait clip is therefore seen at half its size on the CPU (a 24 px face is 12 px, under RetinaFace's smallest
anchors of 16 and 32 px) and YuNet, at 640 px at most, sees it at a third. The crowd clip that showed it had 15 to 30 px faces at
the far end of the street and near the top of the frame, sharp in the export in Extended at the most sensitive: the mode
and the sensitivity only lower thresholds, they never raise the resolution. Measured on a fixture of 12 such faces
(`web/tests/smallfaces.json`), frames of 544 x 960, fine pass 960 px: 1 of the 12 blurred.

Extended detection (any sensitivity) now also runs a frame bigger than the fine pass in tiles (`web/src/lib/tiles.ts`). The
default detection's frames are exactly as they always were (decoded at the fine pass's starting side, 960 px on the CPU; the fine pass,
YuNet, the coarse pass, the GPU check, the crop re-check and the cut check read them); the tiles read a second decode of the same
video at the frame's own size (1920 px at most; a 4K clip's tiles are at half its size), beside it, and nothing else reads that. A frame
whose long side is at most 5% over the fine pass's side (1008 px at 960, 1344 at 1280) is run whole at its own size already: no tiles,
and no second decode when the frame fits the starting side. This costs a second decoder (and its frames' memory) in Extended.
The tiles are at most 640 px (YuNet's input, so both detectors see every face at the frame's own scale), 15% overlapping, so a
face on a seam is whole in one of them (1080 x 1920: 2 x 4 tiles; 1920 x 1080: 4 x 2). A tile that is flat (letterbox bars,
padding, a plain wall: the brightest and darkest luma over all its pixels, on a scale of 0 to 255, less than 8 apart) is skipped. RetinaFace and YuNet run on each tile and are fused as
a whole frame's are (YuNet's worker runs beside RetinaFace). A box that touches a seam is dropped (half a face, or whole in the
next tile).

The tiles can never take the clip down. The second decode is pulled beside the main one and matched to it by time (a frame behind is skipped, one
ahead is held for the next main frame); if it throws, ends early or gives no frame in 5 s, or a tile's model, YuNet's worker or the GPU fails
on a tile, the tiles stop for the clip, said once in the log (the video is not marked reduced for that), and the default detection goes on as it
was (a tile never changes the default detector's YuNet, GPU or size). The pace is exactly develop's, with or without a second decode (the tiles' time is
kept out of it); as soon as it lowers the size or the rate, or marks the video reduced, the tiles stop for the rest of the clip (said once in the log). A clip
that fits the fine pass has no second decode (it starts only when the plan cuts tiles from it, `tilePlan` at the fine pass's side); the tiles stay on, and the plan decides frame by frame from the detector's side, so a 1280 px clip whose GPU is left for the CPU's 960 px gets its tiles cut from the main frame. A second decode or a frame's copy of it that can't be made (memory) is a frame without tiles. A hung decoder cannot be ended from the worker: it stays until the worker is terminated. `?detect=nativefail:N` and `?detect=nativehang:N` (localhost only) make the second decode throw, or never answer, after N
frames: `web/tests/smallfaces.cjs` checks that the analysis finishes (the hang after the 5 s wait) and that the default boxes are the same as without tiles. When the pace lowers anything in a window with tiles, that window only ends the tiles (the cores they shared made it slower; the reduced mode applies at once only where the size and the rate are at their floor); the next window, without them, judges the default detection.

The tiles only ever add. Their faces are extra detections, never merged into the default ones: the default detection's boxes
are made exactly as before and kept whole, and a tile face that overlaps a default face (IoU over 0.3), or another extra, is not
extra unless the tile is surer of the face than that one (a weak 12 px detection from the shrunk frame doesn't hide the same face found at its
own size: it is added beside it; the default box is not touched). Each extra is re-checked on a crop of the frame at its own size (the likeliest 36 first, in batches of 12), then goes
through the same tracker thresholds as the sensitivity's extras (the cut of its sensitivity: 0.40 at 0%, down to 0.25 at 100%).
At 0% the extras are the tiles' faces alone; they are added to the default tracks at the default thresholds (`combineTracks`). The
tiles' time is extra work (`extraMs`): it is kept out of the pace, so a slow tile pass never lowers the fine pass's size or rate;
the analysis simply takes longer. It is counted in the stats (the "Tiles" cell of the stats panel, `tiles N (x ms a detection)` in the
console line, `tiles:` in the copied report).

Not in the default (Normal), Fast or Selfie modes, which run exactly as before (`web/tests/smallfaces.cjs` checks the default boxes against
a recording made before the tiles). A pinned `?detect=side:` (a test) runs no tiles; `tiles:0` turns them off (it is not marked reduced: it is the old Extended, a test's baseline). Extended's default boxes are exactly develop's (`web/tests/smallfaces.cjs` compares them with and without the tiles, on the fixture and on
classroom.mp4, at 0% and 100%).

Tests: `web/tests/tiles.cjs` (pure: the plan, flat tiles, the mapping, "the tiles only add"), `web/tests/smallfaces.cjs` (the fixture:
Extended at 100% blurs at least 10 of 12 where it blurred 1; at 0% at least 8; no box of the run without tiles lost or moved; the stats
line; the default detection's boxes unchanged).

## Playing while the faces are searched for

The video plays (and seeks) while a first search runs, on a phone too. It used to be locked on a touch device (the decoder, a phone decodes once at a time) and showed the unsearched,
raw picture meanwhile. Now the preview never shows a frame whose faces are not final (`W/ui/Editor.tsx` `shield`, `W/lib/partial.ts`, `W/lib/renderer.ts` `obscure`):

- **What is shown.** The analysis worker posts the faces found so far every second or more (`partial` messages: the frames' times, tracks and cover; less often the more it costs), on a first
  search only. The tracks are made by `finalTracks` (`W/lib/partial.ts`), the one function the worker also calls for the result, in every mode (normal, fast, extended, a sensitivity above 0, selfie),
  over the detections so far, at the frame rate the result tracks with: the median gap of the container's own frame times (`containerFps`, read beside the detection; the result uses it too,
  so a variable frame rate cannot move it while frames arrive). A safety cover (`coverBoxes`) is drawn too: every raw detection of any level (weak extras below the thresholds included) where it is, held
  a little, and for EVERY pair of detections one before and one after the frame within the link gap (in frames) with no cut between: the box between them, whatever their distance, speed or size
  (the tracker's gates are not read, so a pan that speeds up or a face found much later cannot take a link out of it), all grown by 80%; a frame with over 400 pairs is one ellipse around them (a crowd).
  Detections of one place are thinned first. A later link, a face accepted only later, a weak extra that takes a link, are therefore inside it: the result's boxes are interpolations of such pairs (then
  smoothed). Over-blurring the preview is by design, under-blurring never (`web/tests/partialtracks.cjs`: the final ellipse is inside the union of the preview's, in every mode, at a constant and a
  variable frame rate, with strays and weak detections in dropouts, accelerating pans up to 2.5 face widths a frame, and the review's scenes; mutations of the cover, the tail and the join rule fail it).
  A frame's cover boxes are merged before posting (`mergeShapes`): overlapping ones become one ellipse around them all (the rectangle grown by the square root of 2, so it holds each), and the nearest
  are joined until at most 12 are left, so a crowd costs a few blur passes, not one per pair. The cover alone holds every blur of the result (asserted in `partialtracks.cjs`); the page draws the tight
  tracks with it only while the two together are 16 ellipses or fewer, and the worker stops making the tracks once they are over 12 or a post is slow. A post spends at most 80 ms on the cover; the frames
  it did not reach stay covered until the next one (`until` stops where the cover does).
  The cover is posted in chunks (only the frames made since the last post; `Cover.from`); the worker keeps none of it, the page keeps the chunks (found by a binary search). The container's frame rate is read beside the detection, not in front of it:
  until it is known (and for good if the packet list fails or takes over 8 s) nothing is posted and every frame stays covered (`tests/playdet.cjs` run C: `?detect=nofps:1`).
  On a low-memory device (an iPhone, `lib/lowmem.ts`) the player is locked while the faces are searched for, as before this change, and no preview is made.
- **What is covered.** A frame is shown only if its time is at or before `until`: the newest frame all of whose earlier detections are in (a pool answers in any order: the oldest detection still on
  its way holds it back), less the open tail (`openTailFrames`, `lib/tracker.ts`: the link gap, 2 sigma of the size smoothing, in frames at the result's frame rate with a 15% margin; about 2 s).
  Every other frame is drawn by `BlurRenderer.obscure`: the coarsest mip levels, about 5 blocks across, darkened, with the label "Still finding faces here". The frame's time is the later of the
  player's time and the last frame callback's, so a frame that lags or runs ahead is never taken as the older one. The covered picture also stays while a frame is gone (a seek, buffering); after the
  run the picture is the result's. No raw frame reaches the canvas: before the first answer everything is covered, from the moment the run starts.
- **Where it applies.** A first search only (the video was never searched). A run on a searched video (Run detection again, even one that found no face) keeps the blurs it has and the raw picture, as before; nothing is made for the preview there. The eye's original view,
  the export (blocked until the detection ends) and the result are unchanged. The player has no picture-in-picture (`disablePictureInPicture`).
- **Cost.** While faces are searched for the preview is drawn at most every 66 ms (`DETECT_DRAW_MS`); the video, its sound and its time run at full speed. The numbers are in the PR.
- **Limits.** A phone whose decoder cannot decode twice stalls the player: the existing "playback stopped while faces were searched for" notice with Try again says so. The thumbnails on the timeline
  and in the faces list are pictures of frames, as they always were.

Tests: `web/tests/playdet.cjs` (a phone: Play on, time moves, covered ahead of the detection and right after a seek ahead with no raw frame in dozens of samples, the draw log, the found frames equal the
finished detection's, the same blur as a run with no playback), `web/tests/partialtracks.cjs` (pure).

## Offline

Detection needs no network: the face, selfie, people and speaker models are files of the site, and the runtime (WebAssembly, workers) too. With "Keep the app for offline" on (Settings > Models; also set by "Download all for offline"), the service worker (`web/public/sw.js`) keeps the app's files, so a page loaded once opens with the network off and finds faces as usual. `web/tests/offline.cjs` checks it against its own server, which it stops: the page reloads from the cache and detects on `walk.mp4`.

- **Only when asked.** Nothing is cached until the switch is on (the worker keeps the choice in Cache Storage; the page keeps it in localStorage, per channel). Then the same rule as the model downloads applies (Wi-Fi only, or ask over 0 / 25 / 50 / 100 / 250 MB; on mobile data a question with the total size; Save-Data on always asks), and the sheet shows the size. Without the choice the worker does what it did before this: isolation headers and the share target, every other request to the network.
- **What is kept.** The build lists its files (`web/scripts/shell-list.mjs`, run at the end of a build and written into `dist/sw.js`): path, bytes, a content hash and a group. `core` is what the editor needs to blur faces on any device (about 54 MB: the app, the workers, WebAssembly, RetinaFace float32, YuNet, fonts, icons, sounds, the licences, the manifest). The other groups are asked for: RetinaFace's half-precision file only on a device whose graphics processor uses it (automatic), and, ticked one by one, background removal (`people`, 6 MB), speaker colours (`speakers`, 26 MB) and selfie mode (`selfie`, 2 MB). Not the landing page `home/` with its videos. A feature whose model was not kept needs the network.
- **A cache per build.** `onit-shell-<version>` (`onit-beta-shell-<version>` in the beta: the release and the beta share the origin; each has its own, and the release's worker leaves everything under `beta/` alone). Only the fill for that build writes into it; a marker `shell-complete` is written last, after every wanted file is checked to be in it (a fetch cut short stores nothing), and a cache without the marker is never read. On a new build the files whose hash did not change are copied from the last complete cache instead of fetched.
- **Network first.** While online, the page and every shell file come from the network (a few seconds' wait for the first bytes), so a returning visitor always gets the current build. The cache answers when the network fails or is gone, and for a file the network no longer has (a 404): an open page of an older build asking for its own chunks. It answers from the newest complete cache, as a whole: while the current build's cache is not complete (a fill under way, failed, cut) the older complete cache serves its own index.html with its own chunks. The older caches are deleted once the current build's is complete and no page that was open before the new worker took over is open any more.
- **Slow links are not "offline".** If the network's first bytes take longer than the wait and no complete cache has the file (a model that was not kept, a page that is not kept, anything during the first fill), the worker keeps waiting for the network's answer; the cache only answers first when it has the file.
- **Pages of different builds.** index.html carries its build's id (`<meta name="onit-shell">`, written at build time); the page tells the worker on load, and the worker keeps the page-to-build map in Cache Storage (it survives a worker restart; workers' entries too). The build id also covers index.html itself, so a deploy that only changes it is a new build. A page that was given an older build's index.html (the cache answering a slow or failed network) gets that build's own unhashed files (models, fonts, sounds, licences) from its cache first, never the new build's. Before an older build's cache is deleted the worker checks the open pages against that map.
- **A fill that goes on, always by the rule.** It skips what is stored and stops by itself after four minutes (a worker's work after one message is limited); a file that does not finish in the time left is not restarted for ever: if nothing else was stored in that slice the fill stops with "A large file did not finish in time: it needs a faster connection" (no resume of a partial file is built; it would start again). A paused fill (stopped, or its time up) is started again by the page only when the network rule says start; otherwise the sheet says "Waiting for Wi-Fi" with "Download now". When the connection changes (to mobile data under "Wi-Fi only", or no network) a running fill is paused, not stopped: its files stay (Cancel and "off" delete them), and it goes on when the rule allows. A fill that failed (no space, network, too slow) keeps its error in Cache Storage, so a worker restart does not turn it into "paused": it is tried again by a tap on "Try again", or after a day, and always through the rule. A fill asked for while another ends (off then on, a group added) starts when that one is over.
- **A pause needs a page.** The page decides when the rule stops a fill (it watches the connection), so with no page open nothing pauses it: a fill that is running goes on until it ends or its 4-minute slice is up. A pause cuts the files on their way (they are fetched again on resume, nothing is kept of them).
- **No question over the editor.** What a build still has to fetch (not stored, not an unchanged file of the last complete cache) is what the size and the rule use. When a page loads with the choice on and the rule says "ask" (mobile data), the Models sheet shows a note with Download now / Wait for Wi-Fi / Later; "Later", or dismissing the question, is remembered for the session and 24 hours.
- **Ready offline** (the Models sheet): this build's cache is complete and the packs for subtitles are on the device. While only an older build's cache is complete the sheet says "The offline copy is from an older version, updating…".
- **Isolation is kept.** A cached page, worker script or worker module gets the same COOP / COEP / CORP headers a network one gets. Offline use is offered only where the page is isolated (Chromium: Chrome, Edge): in Firefox, WebKit and every iOS browser the worker keeps no shell, intercepts no worker script (WebKit cannot start module workers in parallel when a worker answers for them), and the sheet says "Offline use needs Chrome or Edge on this device".
- **What is never cached.** Anything cross-origin (the Hugging Face models are Transformers.js's own cache `transformers-cache`), anything not in the build's list, a request with a Range header, the share target's POST (its video goes to `onit-share`), the person's projects, logo and files.
- **The speech models, offline.** Settings > Models downloads a pack by loading the same pipeline a subtitles job opens (`preload` in `web/src/workers/subs.worker.ts`), so Transformers.js puts exactly the files a job reads into `transformers-cache` under its own keys; a later run finds them there. With `navigator.onLine === false` a request to the Hub is answered "not found" on the spot (`offlineFetch`): a cached file is read from the cache (Transformers.js looks there first, also for its Range "metadata" requests), a file the repo does not have is simply missing, and a model that was never downloaded ends the job at once with "This needs a model that isn't downloaded. Connect to the internet or download it in Settings -> Models first." (also shown in the subtitles panel before the tap). `env.allowRemoteModels = false` would do the same but Transformers.js 4.3.2 refuses to load anything when local models are off too, hence the fetch.
- **Keeping it.** "Download all for offline" asks the browser for persistent storage (`navigator.storage.persist()`) and shows the answer ("Storage kept", or that the browser may clear it when space is low). A paused or cancelled model download keeps the files already whole; the file in progress starts again.
- **Not covered.** The landing page `home/`, a first visit with no connection, and the translation (the browser's own Translator, whose language packs the browser keeps).
