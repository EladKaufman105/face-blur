# Batch ("Several videos") (iOS)

Up to 10 videos and ONE template, made one after the other: import -> apply the template -> wait for every step -> export to Photos.

| File | What |
|---|---|
| `BatchModel.swift` | `BatchItem`, `BatchRecord` (saved after every change in Application Support/Batches), `BatchGate` (the pure export gate), the 10-video limit. |
| `BatchEngine.swift` | The state machine over a `BatchWorker` (fake in the tests). Export only when the worker confirms every protective step AND there is no failure AND the run was not stopped. |
| `BatchWorker.swift` | The real worker: a project per video, a headless `EditorModel`, `TemplateRunner`, then `ExportPlan` / `ExportModel` (the single-project export; there is no second exporter). |
| `BatchRunner.swift` | The app-wide owner (`BatchRunner.shared`): one batch at a time, the status-strip task, the app-background handling. |
| `BatchHost.swift` | Home screen parts: entry button, banner, folders in Projects, the screens. |
| `BatchSetupView.swift`, `BatchQueueView.swift` | Pick videos and template; progress, cancel, skip and the end review. |
| `BatchProjects.swift` | `ProjectStore` additions: `standalone`, `projects(inBatch:)`, `renameBatch`, `deleteBatch`. |
| `BatchMath.swift` | The estimate, the time left and their texts, and the speeds learned on this phone (Android `BatchMath`, `AppPrefs.analysisRatio` / `renderRatio`; the subtitles' speed is the Subtitles feature's learned one). |
| `BatchTime.swift` | The speech model a batch needs. |

Privacy:
- A video whose protective step did not finish is never exported: it is "failed" with the reason, and the review flags it.
- The batch default has face blur ON unless the template says `none` (red warning on the setup screen then).
- A running batch's folder and projects cannot be renamed, deleted or opened.

The background, iOS 26: the system may let the batch go on after the app is left (a Live Activity; `App/BackgroundWork.swift`,
ARCHITECTURE.md "17. Background work"), on the CPU. A step or an export that fails or is cancelled while the app is in the
background is not a failure: the video is marked interrupted, the batch pauses, and the video is made again from its
start (at once if the app is already back). A video is never saved without a step for that reason.

On iOS 17-25, or when the system does not grant or stops the task: iOS suspends the app soon after it leaves the front.
The step that runs is stopped, the video is marked "interrupted" (nothing of it exported) and the batch pauses; when the
app comes back it goes on and the interrupted video starts again from its start.

If the system ended the app, the folder shows "processing did not finish" with a Continue button. The batch screen says
what applies to the device.

A template's translation runs here too (`TemplateTranslate`), with the language pack already on the phone; without it the
video is saved in the spoken language with a note.

The analysis speed is learned from batch videos only (Android also learns it from a single video in the editor); the
export speed likewise. A batch does not download the speech model by itself (the setup screen offers it).
