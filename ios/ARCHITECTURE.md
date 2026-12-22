# ONIT iOS: architecture and how to add a feature

The iOS app follows the Android/web "unified interface": a video opens straight in the editor, the editor has five
groups of tools (Faces, Edit, Picture, Subtitles, Sound), and every feature plugs into the same few extension
points. Faces is complete. The other four groups are real, wired panels that say "Coming soon on iPhone" until
their feature is built.

## The pieces

```
Edit/            EditModel (the one Codable value), TimeMap, EditorAlert
Render/          the render chain: FrameEffect + FrameEffectChain, VideoCompositionFactory, RenderPipeline,
                 AudioPlan, CompositionBuilder, ExportPlan, Exporter, FaceBlurRenderer (+ FaceBlurStage)
Features/        one folder per feature (Faces, Subs, Sound, Picture, Cut), FeatureRegistry, Shared/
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

Each feature owns ONE sub-struct in ONE file. The placeholders are empty (`struct SubsEdit: Codable, Equatable { }`):
the engineer who builds the feature fills that file and touches nothing else (no change to `EditModel`,
`ProjectStore` or another feature). Rules for a sub-struct:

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

A feature returns its lanes from `FeatureHooks.lanes(model:)` (below). A bar whose time is cut has no place on the
timeline and is skipped. Drag: call `model.beginGesture` on `.began` and `model.endGesture` on `.ended`.

## 5. Feature hooks (`Features/FeatureRegistry.swift`)

```swift
protocol FeatureHooks {
    func alerts(model: EditorModel) -> [EditorAlert]       // the alert strip; .blocking first
    func exportBlockers(_ edit: EditModel) -> [EditorAlert]  // pure in the edit; refuses the export
    func lanes(model: EditorModel) -> [TimelineLane]
}
```

A fourth, defaulted method `exportBlockers(_ edit:, projectID:)` knows the project: blockers that depend on work running
for it (a re-run, a hand-placed blur's following, a template, a people pass) read `ProjectBusy` (Features/Faces/ProjectBusy.swift,
keyed by project, each session adds and removes only its own token). `ExportPlan.projectID`, `EditorModel.exportBlockers` and the
exporter's re-check all use it. A render's masks and stabilizer path are in `RenderResources` (`FrameContext.resources`): an export
pins them when it starts (never re-reads the disk or another project's state) and a stage reports a failure there (a people
background without a matte: the export is deleted, never saved with the original picture). `RenderPipeline.sourceToOutput`
(Render/RenderGeometry.swift) is the one source -> output mapping the faces overlay uses, composed from the stabilizer and the
frame format's crop exactly as the stages apply them.

All three have empty defaults. Add the feature to `Features.all` (one line). An `EditorAlert` has `id`, `severity`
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

Order today: `FaceBlurStage()`. Planned lines are in the file as comments:
background -> face blur -> frame format -> watermark -> subtitles.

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

`TimeMap` maps SOURCE time to OUTPUT time through the kept ranges (identity today: one range, the whole video).
`TimeMap.make(edit:sourceDuration:)` is the ONE place the Cut feature changes (read `edit.cut`). Already routed
through it: `CompositionBuilder` (assembles the kept ranges into an `AVMutableComposition`; the source itself when
identity), the render context's `sourceTime`, the timeline (lane items are source time, the axis is output time),
the player (output time), `EditorModel.seek(source:)` / `sourceTime`. `EditorModel.mutate` rebuilds the player's
media when the map changes. The Cut engineer only fills `TimeMap.make` (and, if needed, async track loading in
`CompositionBuilder`, which uses the synchronous track lookups to stay synchronous).

## 8. Audio: `AudioPlan` (`Render/AudioPlan.swift`)

`AudioPlan.make(edit:timeMap:)` -> plan; `plan.prepare(source:)` -> `(asset, AVAudioMix?)` in source time, before
the cuts. Identity today. Voice change, bleeps, sound effects and cleanup plug in there (all driven by
`edit.sound`): `prepare` returns an asset whose audio track is the processed audio, plus an optional mix (ducking,
volume). Both the preview (`AVPlayerItem.audioMix`) and the export (`AVAssetExportSession.audioMix`) use it.

**Privacy: voice change and bleeps hide who speaks or what is said. When one is on (`replacesOriginal`), the
original audio must NEVER reach the output.** `prepare` must return an asset whose only audio is the processed one,
or throw. The export fails closed on a throw (no file); the preview stops and shows a notice. Never fall back to
the original audio when the processed audio could not be made. (The feature's `exportBlockers` should also say so
while the audio is not ready.)

## 9. Export (`Render/ExportPlan.swift`, `Exporter.swift`)

`ExportPlan.make(kind:sourceURL:name:edit:prefs:uprightSize:sourceDuration:)` derives everything from the edit: the
time map, the audio plan, the render size (format + resolution), `blockers` (`Features.exportBlockers`), the face
count. `ExportKind` has `.video` and a `.soundOnly` slot (MP3/M4A: the exporter refuses it until the Sound feature
builds it). `ExportModel.start(plan:)` refuses a plan with blockers, makes the session
(`makeSession(plan:)`), exports, then checks the file for location/device metadata and fails closed if any is
there (metadata is stripped with an empty `metadata` and `AVMetadataItemFilter.forSharing()`), then saves to
Photos. The done screen shows the name, size and, when face blur was on, the number of faces (0 shows the blur did
nothing).

## 10. Background tasks: `TaskCenter` (`App/TaskCenter.swift`)

```swift
struct ActiveTask { id: String; projectID: UUID?; kind: TaskKind; title: String; progress: Double?; cancel: (() -> Void)? }
final class TaskCenter: ObservableObject { func set(_:); func update(_ id:title:progress:); func remove(_ id:); func tasks(for project: UUID) }
```

The editor shows the project's tasks in ONE status strip (the first one, tap for the next; progress, Cancel). A
task belongs to the app, not the editor view: leaving the editor does not remove it. Each feature decides: face
detection cancels when the editor is left (`EditorModel.close` -> `FacesSession.cancelDetection`); a later feature
can let a task go on and pick it up when the editor opens again. `TaskKind` picks the icon and color (the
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

## How to add a feature (recipe)

1. **Edit slot.** Fill `Features/<F>/<F>Edit.swift` (defaults + `decodeIfPresent`).
2. **Panel.** Write the panel view(s) in `Features/<F>/`, built on `EditorModel` (`mutate`, `GestureSlider`,
   `PanelCard`). Replace the `ComingSoonPanel` line of its group in `EditorPanels.view`.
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

- Phone portrait: top bar (Back, undo/redo, ⋯ menu with the blur view, Export), the video, the transport, the
  timeline, the status and alert strips, the open group's panel (tabs row + body), the group bar at the foot. iPad:
  the groups in a rail at the start, the panel beside the video.
- Groups: faces / edit / picture / subs / sound, in the web's order, with the web's fixed colors
  (`EditorGroup.color`) and SF Symbols `face.smiling`, `scissors`, `photo`, `captions.bubble`, `speaker.wave.2`.
- Hebrew is right to left: the group bar, tabs and panels follow the reading direction; the timeline, the
  transport and the sliders stay left to right.
- Accessibility identifiers are listed at the top of `ONITUITests/ScreenshotTests.swift` (keep them stable).
