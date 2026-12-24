# Cut (the Edit group: Cut and Stabilize)

Ported from `web/src/ui/CutTab.tsx`, `CutBar.tsx`, `lib/cutmap.ts`, `lib/silence.ts`, `lib/camera.ts` (`steady`),
`workers/picture.worker.ts` (the camera motion) and, where they differ, `A/ui/CutPanel.kt`, `A/edit/CutMap.kt`,
`SilenceFinder.kt`, `Stabilizer.kt`.

- `CutEdit.swift`: the edit slot: `ranges` (source seconds) and `steady` (0..3). Only the user's choices.
- `CutMath.swift`: cutmap.ts (add / uncut / covers / merge, `CutMap`), tested against the web's output.
  `TimeMap.make` builds the kept ranges from them; `CompositionBuilder` assembles video AND audio of each kept range
  (and moves the audio mix onto the cut composition).
- `CutOps.swift`: adding / bringing back cuts, snapped to frame times (the analysis' times, else the video's frame grid:
  the web's export drops every frame whose time is in a cut), and the `FeatureBridge.addCut / restoreCut / isCut` bridge.
- `CutSilence.swift`: silence.ts (thresholds, 20 ms envelope, 140 ms kept, 0.12 s minimum, words protected with 60 ms) and the
  filler lists (Hebrew, English, Arabic). The sound is read as a streamed 16 kHz mono envelope.
- `CutSession.swift`, `CutPanel.swift`: the Cut tab (silences, filler words, a stretch by hand, by text -> opens the
  subtitles tabs, "Bring back here / all") and the selected cut's bar, and the Stabilize tab.
The panel draws no progress of its own: while pauses are searched or the camera motion is measured it points at the
task strip (`task-pointer`), which has the percent and Cancel.
- `CutFeature.swift`: hooks and the cuts lane (a mark at each seam; a tap selects the cut, opens Edit > Cut with its bar).
- `Steady*.swift`: `SteadyMath` is camera.ts `steady` (Float32 like the web); `SteadyMotion` is the picture worker's camera pass
  (median Lucas-Kanade flow of a 10 x 14 grid on a 320 px frame, forward-backward checked, hard-cut detector between shots);
  `SteadyEngine` runs it in the background (status strip), caches the motion per project (`steady-motion.json`, keyed by
  the video file's size and date; the level's path is computed from it in a moment, so changing strength costs nothing);
  `SteadyStage` is the render stage.

## Stabilizer and face blur

`SteadyStage` is AFTER `FaceBlurStage` in `FrameEffectChain.standard()`: the blur is drawn on the unmoved frame with the
source frame's boxes, then the blurred picture is moved and zoomed, so each blur moves with its face and covers it exactly
as before (the web blurs first too, then steadies). The outline view skips the stabilizer so the outlines drawn over the
picture sit on the faces. Until the motion is measured the preview shows the unstabilized picture and the export is blocked
with an alert (`steady-pending`: export without stabilizing, or wait).

## Not done / differences

- No separate "split" tool: the web's Cut tab has none (a split is a cut of a stretch).
- The timeline shades each cut on source time, as Android; a tap on it opens the bar under the timeline. The preview
  has no frames inside a cut: scrubbing over one shows the next kept frame, and the playhead leaves it when the finger does.
- Frame-exact cuts depend on AVFoundation honouring the range start; ranges are snapped to frame times when made.
- A cut reaching the end of the video is kept as a cut (the preview's last frame is the last kept one).
