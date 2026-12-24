# Face re-identification (the same person in many blurs)

The tracker starts a new track whenever it loses a face, so one person can be many blurs. Re-identification labels the tracks that are one person (`Track.person` on the web, `EditTrack.person` in the app). It is only a label: tracks and boxes are never changed, so a person's blur covers exactly what its tracks covered, and the export (which blurs tracks) is untouched. Nothing is un-blurred by a grouping.

Runs on the device only. No frame, crop or embedding leaves it; the embeddings are not saved (only the grouping is).

## Model

SFace, `face_recognition_sface_2021dec.onnx` from the OpenCV Zoo (https://github.com/opencv/opencv_zoo/tree/main/models/face_recognition_sface, paper https://arxiv.org/abs/2205.12010). Apache-2.0, fp32, 38,696,353 bytes, sha256 `0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79`. Input 1x3x112x112 RGB 0..255 (no mean), output `fc1`, 128 numbers. The file is unchanged from upstream and is hosted on the data branch `face-model` (never delete, rebase or force-push it), pinned by commit in `model-registry.json` (pack `identity`, opt-in). The web build fetches it into `public/models/sface.onnx` (hash-checked against the registry) and the page loads it only when grouping runs. The int8 file was rejected: 2.7x slower in onnxruntime and it drifts from fp32.

The five landmarks come from YuNet (the faces pack) run on a padded 160 px crop of each face.

## Steps (`web/src/lib/reid*.ts`, `app/.../analysis/FaceReid.kt` and `FaceEmbedder.kt`)

1. Per track (the longest 48), up to 6 detected frames spread over it (score at least 0.6, face at least 24 px wide, nose offset at most 0.45 eye distances), decoded once in time order.
2. Landmarks, similarity alignment onto SFace's template (equal to OpenCV `alignCrop`), embedding.
3. A track's embedding is the normalised mean of its crops'; fewer than 2 crops: never grouped.
4. Average-linkage clustering: join the closest groups while the mean cosine is at least 0.60, every cross pair at least 0.50, and no two tracks share a frame.
5. The short pieces the extra coverage adds (`Track.piece`: a stretch a soft cut had cut too short to be a track) come after, so they never change steps 1 to 4: they have their own 48, and each joins the group or lone track it is most like, by the same two thresholds against its tracks that are not pieces, sharing a frame with none. The rest are clustered among themselves.

The constants are in `shared/detect/reid.json` (generated into both platforms by `ci/shared_gen.py`). `shared/vectors/reid/` has the vectors both platforms' tests read; the arithmetic is double precision in the same order on both.

## Measurements

Repo test-media clips, detections and tracks from the web app, crops embedded with the same pipeline (offline reference, `shared/vectors/reid/gen-reid.py` logic). Truth labelled by hand from contact sheets.

| Clip | Tracks | People after | Wrong merges | Same-person pairs that could merge (no overlap) | Missed |
|---|---|---|---|---|---|
| stress_cuts | 12 | 8 | 0 | 11 | 6 |
| classroom, classroom60 | 4, 4 | 4, 4 | 0 | 0 | 0 |
| walk, headpose, portrait_rot90 | 2, 2, 1 | same | 0 | 0 | 0 |
| All | 25 | 21 | 0 | 11 | 6 |

Every threshold from 0.36 to 0.70 gives the same groups and 0 wrong merges: other people reached a mean cosine of 0.43 at most, the same person in another shot 0.73 or more, and 0.60 sits in that gap. SFace's own same-person line is 0.363; the repo stays far above it on purpose.

Cost, in the browser test (headless Chromium, WebAssembly, one thread; stress_cuts, 11 tracks, 64 crops): about 8 s in all, of which SFace about 3.5 s (55 ms a crop) and YuNet on the crops about 0.36 s. Phone estimate: OpenCV's DNN on a recent phone core runs SFace in about 15 to 30 ms a crop, so a clip with 10 tracks takes about 2 to 4 s plus the frame decoding; a long clip is bounded by the 48-track, 6-crops limit (at most 288 crops, under 10 s).

## Web and app give the same groups only when the embeddings match

The grouping arithmetic is the same on both platforms (shared constants, shared vectors, double precision in the same order), but a decision is only as equal as its inputs: the crops come from decoded frames and the embeddings from SFace run by onnxruntime-web on the web and by OpenCV's DNN in the app. Two runtimes, two decoders and two resamplers give embeddings that agree to about 1e-3 in cosine, not bit for bit, so a pair very close to 0.60 (or 0.50) can join on one platform and not on the other. The shared vectors pin the clustering, not the model; the model's agreement (cosine 0.9999999 between OpenCV and onnxruntime on the same crop) was measured on one machine.

## Consent and what is downloaded

- App: grouping runs by itself as the last step of every detection (turn on, run again, template, batch), after the faces are blurred. The `identity` pack comes with the face pack download (queued after it; on metered data only when the rule lets both sizes through without asking, else it waits for Wi-Fi) or by a tap (its card, or the Settings > Models switch, on unless turned off); it is never fetched by a detection alone. By itself it never runs during an export or a template, never again on blurs it already compared (so an Undo stays), waits while redo steps exist, and never puts a turned-off blur with a blurred one; Cancel keeps the faces blurred and ungrouped. Pressing "Group faces of the same person" keeps what exists: people made before and by hand stay, pairs separated by hand are never joined again, and the run's groups are added on top. One undo step.
- Web: grouping is part of face detection, on by default (a stored `onit.identity` of `off` keeps it off; unset counts as on; Settings > Models has the switch). Every detection (the strip's "Turn on", the Faces tab, a re-run, a template with blur, a batch) fetches the 38.7 MB model (`models/sface.onnx`) once and groups as its last step, inside the same progress: the strip says one "detecting" and the export waits for it. Under the mobile-data rule (`lib/netrule`): on mobile data with "Wi-Fi only" (or over the size limit) the detection runs without grouping, as before, the Faces panel says "Grouping into people runs on Wi-Fi" with the manual button, and the faces are grouped by themselves when Wi-Fi comes. The rule is asked again when the model is about to be fetched (the page answers go or skip to the analysis worker) and watched while the step runs: mobile data under "Wi-Fi only", or offline, skips it and aborts the fetch, and the editor tries again when the rule allows. The editor's own later grouping runs by itself only for real changes (Wi-Fi arriving, a re-run's new faces), once for each set of ungrouped blurs, never while an export or a template runs, never again after an Undo of that grouping or back past it (an Undo of an unrelated edit does not stop it), waits while redo steps exist (a grouping step would clear them; an edit or a Redo ends the wait), never labels a blur that is turned off (an off face is never one person with a blurred one by this grouping, also not in a re-run: its off blurs are taken out of a new person that also has blurred ones), and never joins a blur into a person with a stretch turned off. The step never delays blur safety: it is stopped after 120 s, and Cancel while it compares keeps the faces found (blurred, ungrouped); a failure leaves the tracks blurred and ungrouped with a quiet line and the button in the Faces panel. It is in the detection's one undo step. A pinned test detection (`?detect=`) does not group unless it says `reid:1`.
- Safety net on both: a person never holds two blurs that share a frame (a trim, a load, a re-run or a hand edit that would do it takes the person apart), and a new detection's people are keyed above every old key, so a new face never joins an old person.

## Limits

- Tracks that overlap in time are never merged, so a duplicate track of the same face on the same frames stays two blurs (it must: two faces on screen together are two people).
- Hard poses and tiny faces give no usable crops; those tracks stay on their own.
- The app is not yet measured on a device (the OpenCV build and SFace through its DNN module are tested in CI only).

## Editing

The faces tab and the web's faces lane show one tile and one row per person; the counts are people. A person can be turned off as a whole, merged by hand with another person (refused when they are on screen together), and separated again; each is one undo step.
