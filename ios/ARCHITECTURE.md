# ONIT iOS: architecture and how to add a feature

The iOS app follows the Android/web "unified interface": a video opens straight in the editor, the editor has five
groups of tools (Faces, Edit, Picture, Subtitles, Sound), and every feature plugs into the same few extension
points. Every group is built: Faces, Edit (cut, stabilize), Picture, Subtitles and Sound, plus templates and batch.
`docs/parity.md` (section "iOS app") lists what differs from the other apps; each `Features/<F>/README.md` lists what
it ports and what it does not do. A feature that is added later follows the recipe at the end.

## The pieces

```
Edit/            EditModel (the one Codable value), TimeMap, EditorAlert
Render/          the render chain: FrameEffect + FrameEffectChain, VideoCompositionFactory, RenderPipeline,
                 AudioPlan, CompositionBuilder, ExportPlan, Exporter, FaceBlurRenderer (+ FaceBlurStage)
Features/        one folder per feature (Faces, Cut, Picture, Subs, Sound, Templates, Batch), FeatureRegistry, Shared/
UI/Editor/       EditorView, EditorModel, EditorGroup, EditorPanels (the panel registry), TimelineView, strips, stage
App/             ONITApp, TaskCenter, L10n (+ Strings.swift: the string tables), settings, theme
```

Data flow: the user changes something -> `EditorModel.mutate` -> `edit` (a value) -> `RenderState` (the render
threads read a locked snapshot) + the player + `project.json` (saved ~0.5 s later) + the views.

## 1. The edit model (`Edit/EditModel.swift`)

```swift
struct EditModel: Codable, Equatable {
    var faces = FacesEdit()      // Features/Faces/FacesEdit.swift, never nil
    var subs: SubsEdit?          // Features/Subs/SubsEdit.swift
    var sound: SoundEdit?        // Features/Sound/SoundEdit.swift
    var picture: PictureEdit?    // Features/Picture/PictureEdit.swift
    var cut: CutEdit?            // Features/Cut/CutEdit.swift
}
```

Each feature owns ONE sub-struct in ONE file (`Features/<F>/<F>Edit.swift`), so a feature changes nothing in
`EditModel`, `ProjectStore` or another feature. Rules for a sub-struct:

- every stored property has a default, and a custom `init(from:)` reads each key with `decodeIfPresent`, so a
  project written by an older or newer version still loads (unknown keys are ignored by `Codable`, missing keys
  take their defaults);
- keep it small and a value type: undo and redo are snapshots of the whole `EditModel`;
- only things the user chose belong in it. Running state (progress, thumbnails) lives in the feature's session.

`Project` (project.json) has `edit: EditModel` and `export: ExportPrefs`. Old files (top-level `analysis` and
`look`) are migrated on reading into `edit.faces` with blur on, so an old project whose analysis never finished is
pending, not exported un-blurred.

**Faces' pending mark.** `FacesEdit.faceBlurPending` = `blurOn && analysis == nil` (derived, so it cannot be lost).
`blurActive` = `blurOn && analysis != nil` (blur is drawn). The user turns blur on with "Find faces": the project is
marked and saved BEFORE the detection starts; Cancel, a failure, leaving the editor or a killed app leave the mark.
Only a finished analysis or the explicit "No face blur" removes it. While it is there the export is blocked.

## 2. The editor model (`UI/Editor/EditorModel.swift`)

`EditorModel` is the one `ObservableObject` every panel, lane and overlay gets.

```swift
final class EditorModel: ObservableObject {
    let projectID: UUID; let videoURL: URL; let asset: AVURLAsset
    let sourceDuration: Double; let uprightSize: CGSize
    let tasks: TaskCenter; let player: PlayerController; let renderState: RenderState
    let faces: FacesSession                           // Faces' live state
    @Published private(set) var edit: EditModel       // THE edit (read it; change it only through mutate)
    @Published private(set) var timeMap: TimeMap
    @Published var group: EditorGroup                 // the open group
    @Published var selection: EditorSelection?        // { lane: String, id: String }
    @Published var showOutlines: Bool                 // the "blur view" switch of the ⋯ menu
    @Published var notice: String?                    // a short message under the video

    func mutate(_ label: String, _ change: (inout EditModel) -> Void)   // ONE undo step
    func beginGesture(_ label: String)                // a drag / slider: ONE undo step in total
    func mutateLive(_ change: (inout EditModel) -> Void)
    func endGesture()
    func mutateEverywhere(_ change: (inout EditModel) -> Void)          // result of a background job: current edit AND every undo/redo snapshot, no step
    func undo(); func redo(); var canUndo: Bool; var canRedo: Bool

    var sourceTime: Double; var currentFrame: Int     // the playhead in SOURCE time / SOURCE frame
    func seek(output t: Double); func seek(source t: Double); func seek(frame f: Int); func step(_ delta: Int)
    func open(_ g: EditorGroup); func tab(for g: EditorGroup) -> EditorTab
    var alerts: [EditorAlert]; var exportBlockers: [EditorAlert]
    func exportPlan(prefs: ExportPrefs) -> ExportPlan
}
```

Never change `edit` any other way. `mutate` pushes the undo step, updates the render state, reloads the player's
media if the time map or audio plan changed, and schedules the save. A slider uses `GestureSlider`
(`Features/Shared/GestureSlider.swift`), which does begin/live/end for you.

## 3. Panels (`UI/Editor/EditorPanels.swift`)

```swift
enum EditorPanels {
    @ViewBuilder static func view(for group: EditorGroup, tab: EditorTab, model: EditorModel) -> some View
}
```

One line per feature in the `switch group`. The editor draws the group's tab row (`EditorGroup.tabs`: faces none,
edit cut/steady, picture background/frame/mark, subs make/list/style, sound clean/voice/sfx) and passes the open
tab; the panel draws the body and chooses by `tab`. Draw cards with `PanelCard`. A panel that needs live state
(a running job) holds its own `ObservableObject` (a `@StateObject` in the panel, or a session owned by the
feature like `FacesSession`).

## 4. Timeline lanes (`Features/Shared/TimelineLane.swift`)

```swift
protocol TimelineLane {
    var id: String { get }; var group: EditorGroup { get }    // the group's color is the bar color
    var rows: Int { get }
    func items() -> [LaneItem]                                // SOURCE seconds; the timeline maps them through the TimeMap
    func tap(item: LaneItem?, time: Double, model: EditorModel)
    var supportsDrag: Bool { get }                            // default false
    func drag(item: LaneItem, edge: LaneDragEdge, time: Double, phase: LaneDragPhase, model: EditorModel)
}
struct LaneItem { id: String; row: Int; start: Double; end: Double; style: .normal/.dashed/.dimmed; selected: Bool }
```

A feature returns its lanes from `FeatureHooks.lanes(model:)` (below). What the timeline DRAWS comes from
`TimelineContent.make(edit:)` (`UI/Editor/TimelineLayout.swift`: a new kind of lane is added there and in
`TimelineView`); the lanes say what a tap and a drag on a piece do (found by `id`). The timeline runs on SOURCE time:
a cut stretch keeps its place, shaded. The densities, lane heights and the sheet's numbers are Android's
(`A/ui/EditorScreen.kt`, `A/ui/EditorSheet.kt`), in the same file. The filmstrip is `TimelineThumbnails` (original
frames, at most 240 squares, off the main thread, cancelled with the editor); the bar for the selection is
`ContextBar.swift`. Drag: call `model.beginGesture` on `.began` and `model.endGesture` on `.ended`.

## 5. Feature hooks (`Features/FeatureRegistry.swift`)

```swift
protocol FeatureHooks {
    func alerts(model: EditorModel) -> [EditorAlert]       // the alert strip; .blocking first
    func exportBlockers(_ edit: EditModel) -> [EditorAlert]  // pure in the edit; refuses the export
    func lanes(model: EditorModel) -> [TimelineLane]
}
```

A fourth, defaulted method `exportBlockers(_ edit:, projectID:)` knows the project (see "Per-project export blocks" below).

All of them have empty defaults. Add the feature to `Features.all` (one line). An `EditorAlert` has `id`, `severity`
(`.notice` / `.blocking`), `message` (already localized) and `actions: [AlertAction]` (`AlertAction(id:title:run:)`,
`run` gets the `EditorModel`). **Privacy rule:** a state in which a privacy feature is on but not ready (blur
pending; later: voice change or bleeps not made) is an export blocker. The exporter asks `Features.exportBlockers`
again from the plan's edit and refuses (fails closed). Nothing is exported un-blurred or un-anonymized.

## 6. The render chain: preview == export (`Render/`)

Preview and export both run ONE `AVVideoComposition`, built by `RenderPipeline.prepare` from the edit:

```swift
struct FrameContext { time, sourceTime: Double; frameIndex: Int; uprightSize, renderSize: CGSize; edit: EditModel; outlinesOnly: Bool }
protocol FrameEffect { func apply(_ image: CIImage, context: FrameContext) -> CIImage }   // stateless: render threads
enum FrameEffectChain { static func standard() -> [FrameEffect] }                         // THE list: one line per stage
```

Order today (`Render/FrameEffect.swift`): `PictureBackgroundStage` -> `FaceBlurStage` -> `SteadyStage` ->
`PictureFrameFormatStage` -> `PictureWatermarkStage` -> `SubsStage`. The background comes first so the faces are
blurred over the new background; the stabilizer moves the already blurred picture, so every blur moves with its
face; the burn-in is last.

**Why blur is before the format stage** (the web's order is background, format, blur): the background and the face
blur work on the whole SOURCE frame, in source coordinates, with the SOURCE frame index (`context.frameIndex`,
from `context.sourceTime`), so they stay right when the frame format (9:16, 1:1, 4:5) crops the picture afterwards,
and a face the crop cuts through is still blurred. The visible result is the same. Stages after the format work
on the final picture (`context.renderSize`).

A stage that changes the picture's size must return an image with its origin at (0, 0) and the new size, and
`RenderPipeline.outputSize(edit:upright:)` must say the same size (the stage, the player layout and the export
size all read it). Never look up measurements (detections, subtitle timings) by `context.time`: use
`sourceTime` / `frameIndex`.

`RenderState` holds the edit snapshot the render threads read; `mutate` keeps it current, so a change shows at
once with no new player item.

## 7. Time: `TimeMap` (`Edit/TimeMap.swift`)

`TimeMap` maps SOURCE time to OUTPUT time through the kept ranges (identity when nothing is cut: one range, the
whole video). `TimeMap.make(edit:sourceDuration:)` builds them from `edit.cut`. Routed through it: `CompositionBuilder` (assembles the kept ranges into an `AVMutableComposition`; the source itself when
identity), the render context's `sourceTime`, the timeline (lane items are source time, the axis is output time),
the player (output time), `EditorModel.seek(source:)` / `sourceTime`. `EditorModel.mutate` rebuilds the player's
media when the map changes.

## 8. Audio: `AudioPlan` (`Render/AudioPlan.swift`)

`AudioPlan.make(edit:timeMap:)` -> plan; `plan.prepare(source:)` -> `(asset, AVAudioMix?)` in source time, before
the cuts. Voice change, bleeps, sound effects and cleanup plug in there (all driven by `edit.sound` and
`FeatureBridge.bleepSpans`; the render itself is `Features/Sound/SoundRender.swift`): `prepare` returns an asset whose audio track is the processed audio, plus an optional mix (ducking,
volume). Both the preview (`AVPlayerItem.audioMix`) and the export (`AVAssetReaderAudioMixOutput.audioMix`) use it.

**Privacy: voice change and bleeps hide who speaks or what is said. When one is on (`replacesOriginal`), the
original audio must NEVER reach the output.** `prepare` must return an asset whose only audio is the processed one,
or throw. The export fails closed on a throw (no file); the preview stops and shows a notice. Never fall back to
the original audio when the processed audio could not be made. (The feature's `exportBlockers` should also say so
while the audio is not ready.)

## 9. Export (`Render/ExportPlan.swift`, `Exporter.swift`, `VideoExportSession.swift`)

`ExportPlan.make(kind:sourceURL:name:edit:prefs:uprightSize:sourceDuration:)` derives everything from the edit: the
time map, the audio plan, the render size (format + resolution), `blockers` (`Features.exportBlockers`), the face
count. `ExportKind` has `.video` and `.soundOnly` (M4A, `Features/Sound/SoundOnlyExport.swift`; it runs `AudioPlan.prepare` and the metadata check too). `ExportModel.start(plan:)` refuses a plan with blockers, makes the session
(`makeSession(plan:)`), exports, then checks the file for location/device metadata and fails closed if any is
there (the video writer is given no `metadata` and copies none of the source's; the sound-only export session also has
`AVMetadataItemFilter.forSharing()`; `ExportScrub` then removes user data from either file), then saves to
Photos. The done screen shows the name, size and, when face blur was on, the number of faces (0 shows the blur did
nothing).

The video is written by `VideoExportSession` (AVAssetReader + AVAssetWriter, always MP4), since an export preset cannot
be told a bitrate, the source's codec or a frame rate. It reads the picture only through the prepared video
composition and the sound only from the prepared asset with its mix, so nothing the frame chain or the audio chain
does can be skipped. The choices are Android's `ExportOptions` (`Render/ExportOptions.swift`: size, frame rate, codec
same / H.264 / HEVC, quality original / high / saver, the bitrate and the size estimate; `ExportOptionsTests` has
Android's numbers). An HDR source is written as 10 bit HEVC when the codec allows it, else converted to standard
colours; a failed HDR attempt, or a failed copy of untouched AAC sound, is made again without them. An encoder that
does not take the size gets 1080p or 720p, and the done screen says so.

The progress screen (`UI/Editor/ExportWorking.swift`) shows only the composed frame being written (never the source's
thumbnail), the time left and the stats (`Render/ExportStats.swift`). The automatic .srt files (`ExportPrefs.saveSrt`:
a batch's or a template's choice) and "Save subtitles (SRT)" on the done screen go to `Documents/Download/ONIT`
(`Render/ExportSrt.swift`); the automatic ones never hold a bleeped word.


## 10. Background tasks: `TaskCenter` (`App/TaskCenter.swift`)

```swift
struct ActiveTask { id: String; projectID: UUID?; kind: TaskKind; title: String; progress: Double?; cancel: (() -> Void)? }
final class TaskCenter: ObservableObject { func set(_:); func update(_ id:title:progress:); func remove(_ id:); func tasks(for project: UUID) }
```

The editor shows the project's tasks in ONE status strip (the first one, tap for the next; progress, Cancel). A
task belongs to the app, not the editor view: leaving the editor does not remove it. Each feature decides: face
detection cancels when the editor is left (`EditorModel.close` -> `FacesSession.cancelDetection`); a later feature
can let a task go on and pick it up when the editor opens again (the subtitle run and the batch do). `TaskKind` picks the icon and color (the
group's).

## 11. Strings (`App/Strings.swift`)

The Hebrew is the key, the English the value, as in `web/src/i18n.ts`. Write `L.s("עברית")` (or
`L.s("%d פנים", n)`). Each feature has its OWN table, a static dictionary in its own file
(`enum FacesStrings { static let en: [String: String] }`); register it in the list `L.tables` (one line). Reuse the
web's exact Hebrew and English where the string exists (grep `web/src/i18n.ts`, `app/.../i18n/English.kt`); never
invent Hebrew the web has. The old `K` enum keeps working, and `L.s` finds its pairs too. `StringsTests` checks
every table (no empty English, the same `%` placeholders, no key with two English texts) and scans the Swift
sources for `L.s("...")` keys that no table has, so a missing English fails CI. A key without English falls back
to the Hebrew at runtime.

## 12. The tool sheet (`UI/Editor/EditorView.swift`)

On a phone the editor is the video (pinned), the status line, the transport, the timeline (full at peek, compact at
half, mini at full), the alerts, the selected piece's bar and a tool sheet that snaps to peek (the handle row and the
group bar), half and full (`EditorSheetSpec`, the numbers of docs/parity.md "Editor: phone tool
sheet"; `W/lib/sheet.ts`, `A/ui/EditorSheet.kt`). A tap on the open group folds the sheet to its peek. On iPad the
groups are a rail and the panel sits beside the video. The UI test opens it with `ONIT_SHEET=full|half`.

## 13. Per-project export blocks: `ProjectBusy` and `exportBlockers`

Work that runs for a PROJECT and that the export must wait for (a re-run of the detection, a hand-placed blur's
follow, a template, a people-mask pass) registers in `ProjectBusy` (`Features/Faces/ProjectBusy.swift`):
`begin(project, reason)` returns a token, `end(token)` removes only that entry, so a batch's headless session or an
old editor's shutdown can never clear another project's block. A feature's defaulted
`exportBlockers(_ edit:, projectID:)` reads it. `ExportPlan.projectID`, `EditorModel.exportBlockers` and the
exporter's re-check all use it, so the export is refused again when it starts, whoever started it.

A hand-placed blur starts one frame long and the follow makes it as long as the face. `FacesShortBlur.ids` (derived from the
edit alone, so it survives closing the editor) lists the enabled hand blurs that still cover one frame of a multi-frame video;
`FacesFeature.exportBlockers` refuses the export while any exists (alert "follow" / "delete"). The blur being followed
(`FacesSession.isFollowingTrack`) is not edited meanwhile. The preview's `RenderResources.preview(project:)` is the one object
the stage and the faces overlay's map (`sourceToOutput(..., resources:)`) read the stabilizer from.

## 14. `RenderResources` (what an export pins)

`FrameContext.resources` carries what a render reads that other work can change meanwhile: the people masks of a
background (files a new "find people" run replaces) and the stabilizer's path. The PREVIEW's resources read the
live stores, keyed by project. An EXPORT's resources are pinned when `RenderPipeline.prepare` runs (read once, kept
in memory; the stages never read the disk or another project's state), so a re-run or a deleted file cannot change
what the export draws halfway. A stage reports a failure there (`RenderFailure`, for example a people background
with no matte): the export is then deleted, never saved with the original picture (fail closed).

## 15. `RenderGeometry` (source <-> output)

`RenderPipeline.sourceToOutput` (`Render/RenderGeometry.swift`) is the one mapping from a point of the SOURCE frame
to the OUTPUT picture. It is composed from the stabilizer's move and zoom and the frame format's crop window exactly as
`SteadyStage` and `PictureFrameFormatStage` apply them (the outline view skips the stabilizer, as the stage does). The
faces' overlay (outlines, taps, drags, a new hand blur) uses it and its inverse, so a blur is drawn, hit and placed
where the picture really shows that face. Any new overlay that sits on the video uses it too.

## 16. `FeatureBridge` (`Features/Shared/FeatureBridge.swift`)

The few places where one feature needs another's data: each is a closure with a harmless default, set by the
feature that owns the data in its `FeatureHooks` init, so the features compile and work without each other.
Subtitles owns `bleepSpans`, `bleepTone` and `spokenWords` (read by the audio chain, the export sheet and Cut's filler
words); Cut owns `addCut`, `addCutBounded`, `restoreCut` and `isCut` (called by the subtitle list). Subtitles installs
its bridges from every `SubsEdit` init and from `SubsFeature.init`, so the audio chain sees them before the panel
opens. Add a bridge here instead of importing another feature.

## 17. Background work (`App/BackgroundWork.swift`, iOS 26+)

While a task is at work in `TaskCenter` (face detection, subtitles, sound, picture, stabilizer, downloads, the batch)
the app asks for one `BGContinuedProcessingTask` (identifier `com.elad.onit.work`, `ios/project.yml`), in front only:
at once for work marked `ActiveTask.long` (faces, recognition, model download, batch, export), else once the work has
lasted 3 s. The system shows it as a Live Activity; progress (the mean of the tasks', never falling:
`BackgroundProgress`) and the title are mirrored into it. A paused task (`ActiveTask.paused`) does not count. The
decisions are the pure `BackgroundRules`. A screen says the app can be left only while `BackgroundWork.isAsked`. A single
video's export from the editor's sheet shows as a task too (`ExportModel.start(plan:showingIn:project:)`).

- `BackgroundWork.isHeld`: entering the background pauses the batch and stops a recognition only when it is
  false. `BackgroundWork.stopped` (the system or the person ended the task) does then what entering the background does.
- **No GPU in the background.** `AppFront` is the thread-safe flag. Core ML models are `DualModel` (a `.cpuOnly` copy);
  whisper.cpp goes through `SubsRecognizerSwitch`; the render's Core Image frames use the software renderer
  (`Render/RenderContexts.swift`). Anything that ran on the GPU while the app was in the background is made again, even
  when it reported success. A new GPU user must do the same.
- **Translation waits.** Apple's Translation is not relied on in the background (`SubsTranslateCoordinator`): no request
  starts there, a running one is made again from its start on return, and one that failed after a visit is tried again.
- **The safety net (privacy).** A step or an export of the batch that fails or is cancelled while the app was in the
  background is an interruption (the video is made again from its start), never a success, a skip or a failure. For a
  single project's subtitles it is the same as the stop on leaving the app.
- On iOS 17-25 nothing is asked and the work pauses when the app leaves the front. The code that names iOS 26 symbols
  is inside `#if compiler(>=6.2)`: a build with an older Xcode has no background processing (CI selects Xcode 26).

## How to add a feature (recipe)

1. **Edit slot.** Fill `Features/<F>/<F>Edit.swift` (defaults + `decodeIfPresent`).
2. **Panel.** Write the panel view(s) in `Features/<F>/`, built on `EditorModel` (`mutate`, `GestureSlider`,
   `PanelCard`). Add its line to its group in `EditorPanels.view` (`ComingSoonPanel` is what a group with no panel shows).
3. **Render.** If it changes the picture: a `FrameEffect` struct, one line in `FrameEffectChain.standard()` (mind the
   order and the source/final coordinates). If it changes the size: `RenderPipeline.outputSize`.
4. **Time / audio.** Cuts: `TimeMap.make`. Sound: `AudioPlan.make` / `prepare` (fail closed).
5. **Hooks.** A `struct <F>Feature: FeatureHooks` with the alerts, the export blockers (privacy first) and the lanes;
   one line in `Features.all`.
6. **Lanes.** A `TimelineLane` struct per lane (source seconds), returned from `lanes(model:)`.
7. **Tasks.** Long work: `tasks.set(ActiveTask(...))` from the feature's session, `remove` when done; decide
   what happens when the editor is left.
8. **Strings.** `Features/<F>/<F>Strings.swift` and one line in `L.tables`.
9. **Project list.** A pill in `projectPills` (UI/HomeView.swift) if the project should show it.
10. **Tests.** An edit round trip (and old-JSON) test; the export-blocker test if a privacy state exists; update
    `docs/parity.md` and the screenshot test if the panel's look matters.

## UI notes

- Phone portrait: top bar (Back, undo/redo, ⋯ menu with the blur view, Export), the video, the
  status strip (under the video), the transport, the timeline, the alerts, the selected piece's bar, the open group's panel (tabs row + body), the group bar at the foot. iPad:
  the groups in a rail at the start, the panel beside the video.
- Groups: faces / edit / picture / subs / sound, in the web's order, with the web's fixed colors
  (`EditorGroup.color`) and SF Symbols `face.smiling`, `scissors`, `photo`, `captions.bubble`, `speaker.wave.2`.
- Hebrew is right to left: the group bar, tabs and panels follow the reading direction; the timeline, the
  transport and the sliders stay left to right.
- Accessibility identifiers are listed at the top of `ONITUITests/ScreenshotTests.swift` (keep them stable).
