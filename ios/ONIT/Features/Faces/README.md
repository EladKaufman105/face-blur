# Faces (iOS)

Ported from the web (`web/src/...`) and Android (`A/...`); the pure parts are tested against the web's output
(`ios/scripts/make_fixtures_faces.mjs` -> `ONITTests/Fixtures/faces_logic.json`, `ONITTests/FacesLogicTests.swift`).

| File | From |
|---|---|
| `FacesRerun.swift` | `lib/rerun.ts` `mergeRerun`, `mergeFlags`, `resample`, `sameFrames` (A: `RerunMerge.kt`). `Track.off` replaces the web's `off` set. Add keeps the stricter mode (selfie > fast > extended > normal), as Android keeps one mode per project. |
| `FacesReid.swift` | `lib/reid.ts` (people: `peopleOf`, `normalizePeople`, `mergePeople`, `splitOut`, `unmerge`, `assignPeople`, `addPeopleTo`, `separateOff`; grouping: `groupTracks`, `trackEmbedding`, `pickSamples`, `alignTransform`, `yawOf`, `usable`, `planOf`, `keepPick`, `settleAlone`, `unchangedGroups`). `Track.person` (Core/Model.swift) is the label. |
| `FacesReidRunner.swift`, `Engine/FaceEmbedder.swift` | `lib/reid-run.ts` `groupFromPlan`, `lib/reid-embed.ts` (YuNet landmarks on a padded crop, the aligned 112 px face, SFace's 128 numbers). |
| `FacesFollow.swift`, `FacesSession.follow` | `lib/tracks.ts` `applyFollow`, `Editor.tsx` `follow` / `addAt`; the engine is `Engine/BlurFollower.swift`. |
| `FacesPreviewNotice.swift` | `Editor.tsx` `notYet` / `.orig-badge`: the preview's two labels, never both. A first search draws nothing while it looks: the video is shown as it is, labelled. The found faces are adopted before the people are compared, and the label stays until a blurred frame at the playhead or later is composed (`RenderState.whenFacesComposed`, `labelDelay`). |
| `FacesDetectViews.swift` | `DetectControls.tsx`, `RerunSheet.tsx` (sheet + "add or replace" question), the export footer caveat. |
| `FacesFeature.swift` | alert strip: the fast / selfie reminder (one line, closed with its X; the export sheet and the done screen keep the long text), a face left unblurred, the no-faces actions; one lane row per person. |
| `Core/Holes.swift`, `FacesNotice.swift` | `lib/holes.ts` (A: `analysis/Holes.kt`): suspected holes; the status line's "check: a face may be unblurred in N places", "check" one place at a time, the closed notices (`edit.faces.notices`: saved, never an undo step, reset by a new detection). |

`FacesStats.swift`, `FacesStatsPanel.swift` (`A/analysis/AnalysisStats.kt`, `A/ui/AnalysisStatsPanel.kt`): a tap on the
detection's percentage (`faces-percent`) opens the statistics (`faces-stats`, `stats-copy`). One detector runs and Core ML
does not report GPU time, so the app's wait, GPU-call and queue numbers are left out.

The selected blur's tools are in the Properties panel (`UI/Editor/PropertiesPanel.swift`), as in the app. Blurs are
numbered from 1 (`BlurNumber.swift`), on the timeline and in the panel alike. A search that found nothing offers the
extended one (`faces-try-extended`). While grouping runs the panel points at the task strip (`faces-group-pointer`).
The panel's buttons are the menus' one system (`UI/PanelButtons.swift`, A `FacesList.kt`): All / None side by side, then
one card of rows (group, merge by hand, run again). Merging by hand is a mode: merge and separate side by side and the
quiet "done merging" (`faces-merge-done`); it ends by itself when one blur is left.

`FacesRemembered.swift` is "Remember my choice" for add or replace (`A/prefs/RememberedChoices.kt`), shown and cleared in Settings.
A face the person left unblurred is said in the alert strip and the export sheet ("check: N of M faces blurred").
The status line (`UI/Editor/StatusLine.swift`, A: `BlurStatus.kt`, `StatusStrip.kt`): only "protected" and the closable
notices can be swiped away or closed; a warning that a face is not blurred never can.

Grouping into people:

- The analysis keeps the crops to compare (`Analysis.reidPlan`). Comparing is the last step of every search (first search, run
  again, template, batch), in the task strip; "Cancel" there ends only that step, and it gives up after 120 s. A failure leaves
  the faces found, each its own blur.
- Blurs left without a person get the "group faces of the same person" button (`FacesSession.groupNow`).
- SFace (`FaceSFace`, pack `identity` of `model-registry.json`, data branch `face-model`) is converted at build time and bundled.
- Differences from the web: the model is in the app, so there is no download, no Wi-Fi rule and no Settings switch (grouping is
  always on); comparing never starts again by itself after a search (the button does it); the faces of a first search are shown
  after comparing, not during it.

Not done:
- Hand-placed blurs on a video whose faces were never searched.
- The web's Play lock on a low-memory device (there is no low-memory profile).
- The re-run's toast has no Undo button (the editor's undo does the same, one step).
