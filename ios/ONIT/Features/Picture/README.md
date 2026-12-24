# Picture (iOS)

The editor's **Picture** group: tabs background ("רקע"), format ("פורמט") and watermark ("סימן מים"), and the safe-zone
guides. Ported from the web (`web/src/ui/PictureTab.tsx`, `EditorTabs.tsx` `WatermarkTab`, `lib/seg.ts`, `lib/camera.ts`,
`lib/watermark.ts`, `lib/logostore.ts`, `lib/safezone.ts`, `lib/safezonemock.ts`, `lib/renderer.ts` `BG_FS`,
`workers/picture.worker.ts`) and Android (`A/ui/BackgroundPanel.kt`, `edit/MaskPolicy.kt`, `edit/Reframer.kt`).
Tests compare the pure parts with the web's output: `ios/scripts/make_fixtures_picture.mjs` -> `ONITTests/Fixtures/picture_cases.json`.

## Files

| File | What |
|---|---|
| `PictureEdit.swift` | the edit slot (`edit.picture`): background, aspect, watermark, `maskKey`, safe-zone view setting. Old JSON loads. |
| `PictureGeometry.swift` | `cropFraction`, `reframePath` (the virtual camera operator), `viewRect`, `outputSize` (camera.ts, exportopts.ts); `PictureMaskPolicy` (MaskPolicy.kt); safe zones (safezone.ts) |
| `PicturePeople.swift` | PeopleSeg on Core ML (`PicturePeopleFinder`), the 3-tile cover and feathered blend (`PicturePeopleMath`, seg.ts), `PictureMaskSmoother` (seg.ts `MaskSmoother`) |
| `PictureSession.swift` | the "find the people" pass (`PicturePeopleRun`): a background task in the TaskCenter strip (which has its progress and Cancel), ~15 masks a second (max 1500), 256 px masks, saved on disk; `PictureSession` is created per editor (`PictureSession.of(model)`, kept as an associated object of the `EditorModel`) |
| `PictureStore.swift` | the masks file (`PictureMaskStore`, one binary file per run, key in `edit.picture.maskKey`) and the picked pictures (`PictureStore`: background picture <= 1920 px JPEG, logo <= 512 px PNG, the last logo remembered) |
| `PictureStages.swift` | the three render stages (below) |
| `PictureWatermarkLayout.swift`, `PictureWatermarkRender.swift`, `PictureFonts.swift` | the watermark: layout (watermark.ts), CoreText/CoreGraphics drawing, the web's SUB_FONTS from the bundled font files |
| `PicturePanel.swift` | the three tabs |
| `PictureSafeZone.swift` | the guides: ⋯ menu entries + a stage overlay (a SwiftUI view, never in the render chain) |
| `PictureFeature.swift` | hooks: the people-background export gate and its alert |
| `PictureStrings.swift` | English (the web's wording) |

## Render order (FrameEffectChain.standard)

`PictureBackgroundStage` (source frame) -> `FaceBlurStage` -> `SteadyStage` (Cut) -> `PictureFrameFormatStage` -> `PictureWatermarkStage` -> (subtitles).
The background comes first so the faces are blurred over the frame with its new background, never the original (docs/parity.md "Picture: background").
The format stage crops to exactly `RenderPipeline.outputSize` (shared file: the minimal edit that calls `PictureGeometry.outputSize`);
`EditorModel` rebuilds the player's media when that size changes.

## Privacy

`PictureFeature.exportBlockers`: while the background is on with the **people** key and there is no mask file (`PictureMaskStore.ready`:
the file named by `maskKey` exists and is whole), the export is blocked (`PictureMaskPolicy.exportBlocked`, MaskPolicy.kt exactly). A cancelled or
failed pass leaves it blocked; a missing or damaged file counts as no masks. Without masks the editor shows the picture as shot (as the web does).
Green / blue screen need no masks.

## Not ported, or different (and why)

- **Joint bilateral edge refinement of the people mask** (renderer.ts `personAlpha`: a 5x5 colour-guided average): the mask is stretched
  bilinearly to the frame and run through a linear ramp (0.38...0.62, the web's smoothstep without the curve). Plain Core Image has no such
  filter without a custom kernel; the edge is softer than the web's. Everything else (tiling, smoothing, rates) is the web's.
- The web blurs the grey frame 2 px before the motion test; here the grey frame is the high-quality downscale.
- Cut detection of the mask pass: the analysis' cuts (when the faces were found) or a big change of the mean grey level (the web's `CutDetector` is not ported).
- Allo's roundness (`round`, the font's `ROND` axis) is a second slider beside the weight (`picture-mark-weight`, `picture-mark-round`). Templates do not carry it yet.
- The web's per-user "last watermark" memory (localStorage) is kept only for the logo picture.
- A custom colour from the colour picker is one undo step per change of the picker (it reports no end of drag).
- Safe zone: the platform's mock is simplified (shade, button column, caption bars, the tab strip's text, the dashed clear middle, the mirror); there is no floating
  platform pill over the video: platform and mirror are in the ⋯ menu. The guides' switch is in the ⋯ menu only when the frame is 9:16 (or a 9:16 portrait source).
- The people masks are not re-found by themselves when the faces are re-detected (masks are per time, not per frame number, so they stay valid).
- Following the faces uses all the project's tracks, also those turned off, as the web does.

## Accessibility identifiers

`picture-panel`, `picture-background`, `picture-bg-key-0..2`, `picture-bg-fill-0..3`, `picture-bg-tolerance`, `picture-bg-colors`, `picture-bg-image`,
`picture-find-people`, `picture-find-people-again`, `picture-frame`, `picture-aspect-0..3`, `picture-watermark`,
`picture-mark-text-mode`, `picture-mark-logo-mode`, `picture-mark-text`, `picture-mark-image`, `picture-mark-font-<id>`, `picture-mark-positions`,
`picture-mark-size`, `picture-mark-opacity`, `picture-safe-overlay`; alert `picture-people-block` (actions `picture-find-people`, `picture-bg-off`).
