# Faces (iOS)

Ported from the web (`web/src/...`) and Android (`A/...`); the pure parts are tested against the web's output
(`ios/scripts/make_fixtures_faces.mjs` -> `ONITTests/Fixtures/faces_logic.json`, `ONITTests/FacesLogicTests.swift`).

| File | From |
|---|---|
| `FacesRerun.swift` | `lib/rerun.ts` `mergeRerun`, `mergeFlags`, `resample`, `sameFrames` (A: `RerunMerge.kt`). `Track.off` replaces the web's `off` set. Add keeps the stricter mode (selfie > fast > extended > normal), as Android keeps one mode per project. |
| `FacesReid.swift` | `lib/reid.ts` (people: `peopleOf`, `normalizePeople`, `mergePeople`, `splitOut`, `unmerge`, `assignPeople`, `addPeopleTo`, `separateOff`; grouping: `groupTracks`, `trackEmbedding`, `pickSamples`). `Track.person` (Core/Model.swift) is the label. |
| `FacesFollow.swift`, `FacesSession.follow` | `lib/tracks.ts` `applyFollow`, `Editor.tsx` `follow` / `addAt`; the engine is `Engine/BlurFollower.swift`. |
| `FacesPreviewNotice.swift` | `Editor.tsx` `notYet` / `.orig-badge`: the preview's two labels, never both. A first search draws nothing of what it found (nor do the web and the app): the video is shown as it is, labelled, until a frame with the blurs is composed (`RenderState.whenFacesComposed`). Nothing partial is ever stored. |
| `FacesDetectViews.swift` | `DetectControls.tsx`, `RerunSheet.tsx` (sheet + "add or replace" question), the export footer caveat. |
| `FacesFeature.swift` | alert strip: fast / selfie notices (cannot be closed), "check the faces", the no-faces actions; one lane row per person. |

Not done:
- **Automatic grouping into people.** SFace (`face_recognition_sface_2021dec.onnx`, 38,696,353 bytes, sha256
  `0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79`, pack `identity` in `app/src/main/assets/model-registry.json`,
  hosted on data branch `face-model`) is not in `models/` and iOS runs Core ML, not ONNX. The grouping, the people tiles, lane rows,
  merge by hand, separate and undo are all there and work without it; the embedder is the `ReidEmbedding` protocol with no
  implementation, and the panel says the automatic grouping is not available. To finish: add the ONNX to `models/`, convert it
  in `ios/scripts/convert_models.py`, implement `ReidEmbedding` (YuNet landmarks on a padded crop, `alignTransform` onto the
  template, 112x112, 128 numbers), keep the detections the tracks were made of (`Analysis` has none: the plan of crops must come
  from the analyzer), and call `groupTracks` + `addPeopleTo`.
- "Remember my choice" for add/replace (the question is asked each time).
- Hand-placed blurs on a video whose faces were never searched.
- The web's Play lock on a low-memory device (there is no low-memory profile).
- The re-run's toast has no Undo button (the editor's undo does the same, one step).
