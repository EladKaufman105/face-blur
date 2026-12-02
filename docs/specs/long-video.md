# Long videos: subtitles, sound tools, background run, resume

Status: plan (nothing built yet). Branch `feature/long-video-subtitles`. App only; the web has its own audio path (see "Web").

## Why

#83 stopped the out-of-memory crash on long videos by refusing them up front (`AudioDecoder.fits`, the "too long" message). The cause is still there: the whole 16 kHz track is one array (3.8 MB a minute, 230 MB an hour), Whisper gets it as one call (its own native copy plus the mel spectrogram: about 2.5x the array again), and the silence cut, loudness, bleep levels, speakers and export read the same whole-track array.

Goal: a long video **works**, whatever the phone's memory. Memory stays flat with the length. A video too long to be worth it is refused with a clear reason. A long but possible job warns first, runs in the background and survives the app being killed.

## Principles

1. **Memory is flat.** The decoded sound lives in a file, never in the heap. Everything reads small windows from it.
2. **Whisper already works in independent windows** (`no_context = true`, 30 s windows, one segment per word). A chunk boundary is the same kind of boundary it has now, so chunking changes the memory peak and nothing else.
3. **Short videos behave as today.** Up to 6 minutes of sound: one pass, same result as now. No regression risk on the common case.
4. **Never lose finished work.** Each chunk's words are saved when the chunk ends. A kill costs at most one chunk.

## 1. The sound as a file (`PcmFile`)

New `subs/PcmFile.kt` (pure Kotlin, JVM-testable).

- `AudioDecoder.decodeToFile(context, uri, isActive, onProgress)`: the streaming decode of #83 (mono, `StreamResampler`) writes 16-bit little-endian samples at 16 kHz to `cacheDir/sound/<key>.pcm` through a small buffer. The decoder's own output is 16-bit, so nothing is lost. 115 MB an hour on disk, about 0 in the heap.
- A header (magic, rate, frame count, `complete` flag) and a sidecar `<key>.env`: the **20 ms RMS envelope** (dB, as floats: 50 a second, 0.7 MB an hour) computed while writing.
- Reads: `read(startSample, count): FloatArray` (memory-mapped, so the heap holds only the window), and `blocks(size) { ... }`.
- `key` = hash of (uri, size, modified time, track duration). A file without `complete`, or with a wrong frame count, is deleted and decoded again. The system may clear the cache at any time: every user decodes again if the file is gone.
- The old `AudioDecoder.decode(): FloatArray` stays only for short sounds (sound effects import, assets). `fits` is removed from the subtitle path.
- Disk check before decoding: free space (`StatFs`) must cover 1.5 x the file. If not: the "not enough storage" block (section 5).

## 2. Chunked transcription

New `subs/ChunkPlan.kt` and `subs/WordMerge.kt` (pure) and the loop in `SubtitleEngine.run`.

**Plan** (from the envelope, before any Whisper call):

| Constant | Value | Why |
|---|---|---|
| `SINGLE_PASS_SEC` | 360 | up to this: one call, as today |
| `CHUNK_SEC` | 300 (120 on a low-RAM device, or heap under 256 MB) | peak is the model plus about 50 MB; no gain beyond 5 min |
| `OVERLAP_SEC` | 8 (4 each side of a cut) | at least 4 s of real context around every cut |
| `SNAP_SEC` | 3 | each cut moves to the quietest 200 ms within +-3 s of its nominal place, so it rarely lands in a word; nominal if nothing is quiet |
| `MIN_TAIL_SEC` | 20 | a shorter tail joins the previous chunk (Whisper makes up text on very short audio) |

Chunk k reads audio `[own.start - 4 s, own.end + 4 s]` and **owns** the words that start in `[own.start, own.end)`. The cuts are fixed by the plan, so ownership is known when the chunk runs.

**Merge**: the owned words of every chunk (times moved by the window's start) joined in order, then the existing `sentences()` groups them, so a sentence spans a cut by itself. A defensive step drops a word equal to the one before it whose start is within 300 ms (a double at a cut). No text matching is needed otherwise.

**Language**: with "automatic", detect on the first chunk that gives at least 3 words, then force that language on the rest (as today the detection is the first window only). A forced language is passed as it is.

**Loop**: read the window from `PcmFile`, `transcribe`, collect owned words, save them (section 4), next. Cancellation is checked between chunks and works inside one (the abort callback). Progress is (done samples + the chunk's share) over the total. `onSpeed` learns from the whole run.

**Memory failure**: `-3` from the JNI copy, or an `OutOfMemoryError`, halves the chunk length (down to 60 s) and retries that chunk; at 60 s it fails with the "not enough memory" message. The model load failing stays as today.

**JNI**: unchanged apart from the per-chunk size; the copy is at most 19 MB.

## 3. The other readers of the sound

Each stops holding the track and reads from `PcmFile`:

- **Cut silences** (`SilenceFinder`): `find` takes the 20 ms dB envelope instead of the samples. The code after the envelope is unchanged (percentiles, threshold, smoothing, runs, subtract). The result must equal today's on the same sound (test).
- **Loudness** (`Loudness.measure`): a streaming `LoudnessMeter` (K-weighting biquads with carried state, 400 ms blocks every 100 ms, powers list: 36 000 doubles an hour). Equal to `measure` within 0.001 LU (test). No full-size filtered copies.
- **Bleep levels** (`BleepLevel.levels`): `speechRms` reads each bleep's window (the bleep and 0.2 s either side) from the file. Equal to today's (the shared `level.json` vectors still pass).
- **Speakers** (`SpeakerDetector`): reads each span's window from the file. No second decode. A span is a sentence (at most 64 characters), so windows are small.
- **Editor** (`EditorController`): `pcm16k: FloatArray` becomes a `PcmFile` handle (`soundFile`), created once (by subtitles, or by the first tool that needs it) and shared. `decodedSound` becomes `soundFile`; the export (`FaceBlurProcessor.bleepLevels`, `MainViewModel`) reads windows from it, and builds it (cancellable, inside its progress share) if the editor had none.
- The "too long" messages for silences, loudness and speakers (#83) are removed with this. A video too long for the whole feature is refused earlier, once, with the same rule (section 5).

## 4. Background run and resume after a kill

**Service**: `subs/SubtitleService.kt`, like `BatchService` and `ModelDownloadService`:

- Started from the tap (allowed). Becomes foreground as `mediaProcessing` (Android 15+), then `dataSync`, each tried in turn on the platform directly (the lesson in `BatchService.startAsForeground`). Partial wake lock, with a limit. A low-importance channel, a notification with progress, the time left, "Stop", private on the lock screen (no video name). A "Subtitles ready" notification at the end that opens the project.
- The **job is owned by the service**, not by the editor's scope: a singleton `SubtitleJobs` holds the state the editor observes (progress, stage, chunk n of m, the result when ready). The editor can be closed, rotated or left; the job goes on. The editor picks the result up when it is open or when it opens again.
- `onTimeout` (the system's 6 hour limit): stop between chunks, keep the journal, notify "Paused: tap to continue".
- If the system refuses every foreground type, the service stays an ordinary one and the job runs while the app is open (as the batch does), with the journal as the safety net.

**Journal** (`subs/SubtitleJournal.kt`, pure file logic): `filesDir/subs-jobs/<key>/`:

- `job.json`: the video key and uri, the model file name and size, the language, the plan (constants and chunk list), the locked language, a `planVersion`.
- `chunk-<n>.json`: the owned words of chunk n. Written to a temp file and renamed, so a kill never leaves half a chunk.
- Valid to resume when: the uri still opens, the key matches, the model file is the same (name and size), `planVersion` and the constants are equal. Anything else: start over (the journal is deleted).
- Resume: at the editor's open, and in the Subtitles sheet, if a valid journal exists: "Interrupted at 40%. Continue / Start over". Continue decodes again if the cache file is gone (decoding runs at well over real time), then runs the chunks that are missing. The words already saved are not transcribed again.
- Cleanup: deleted when the subtitles are set, on "Start over", when older than 7 days, and when the video's project is deleted. A cap on the total size (the journal is small: words only).
- "Stop" in the notification or the sheet keeps the journal (resumable); "Start over" deletes it.

## 5. The warning and the block

New `subs/LongVideoPolicy.kt` (pure):

- **Estimate**: `audioSec x speed x 1.03 + decode time`, where `speed` is the one the app already learns per model (`ModelManager.speed`; defaults 0.6 on arm, 1.5 elsewhere). Shown as "about 25 min", rounded.
- **Warn** when the estimate is at least `WARN_MIN` (10 min, about a 15 minute video on a typical phone). A card before "Create subtitles" in the Subtitles sheet (and a dialog if started from elsewhere): the video's length, the estimate, "It goes on in the background, with a notification. Keep the phone charging. You can close the app: it continues, and picks up where it stopped if the phone stops it." Buttons: Continue / Not now.
- **Block** (a message with the reason, no start) when:
  - the sound is over `MAX_AUDIO_H` (4 h), or
  - the estimate is over `MAX_ESTIMATE_H` (5 h, under the system's 6 hour service limit), or
  - free storage is under the file's need (section 1), or
  - the speech model can't be loaded (the existing message).
  The message names the limit and the video's own number ("This video is 5 h 10 min; the most this phone can do is about 4 h").
- All the numbers are constants in one object, easy to move after a real phone run.

## 6. Strings and parity

- Every new user-visible string: Hebrew in code, English in `English.kt` (`ci/i18n_check.py`). New: the warning card, the blocks (length, storage, memory), "Interrupted at %d%%", Continue / Start over, notification texts, "chunk n of m".
- `docs/parity.md`: update the "resampling" and subtitles-create rows; add rows for the long-video warning, the background run and the resume. The web column says what the web does (see below).
- `docs/followups.md`: remove the six lines #83 added that this resolves (windows to Whisper, the native copy, `Loudness.measure`, `pcm16k`, the speakers' second decode); keep the 250 ms tail line.

## Web

Not changed here. The web decodes the sound with the browser and runs Whisper in a worker, with its own limits (tab memory). First step after this plan is built: measure the web with a long clip (a 30 and a 90 minute file in the Chromium test) and write down what happens. A web chunking change is a separate task if it fails. `docs/parity.md` says "differs" until then.

## Tests

1. **JVM unit** (`app/src/test`): `ChunkPlanTest` (every sample covered once by ownership, overlap sizes, snap to a quiet spot and the nominal fallback, tail folding, the single pass limit); `WordMergeTest` (no word lost or doubled at any cut, offsets right, a word straddling a cut owned once, the 300 ms double dropped, sentences span a cut); `PcmFileTest` (round trip, envelope equals a direct computation, a half-written file is rejected, a wrong key is rejected); `SilenceFinderTest` (envelope version equals the old one on tones, noise and speech-like bursts); `LoudnessMeterTest` (within 0.001 LU of `measure`); `BleepLevelTest` (windows equal, `level.json` vectors); `SubtitleJournalTest` (atomic write, validation rules, resume picks the missing chunks, cleanup, a torn temp file ignored); `LongVideoPolicyTest` (warn and block thresholds, the messages' numbers).
2. **Flat memory** (JVM harness in a scratchpad, `-Xmx64m`): stream 3 hours of synthetic sound through `PcmFile` + envelope + `LoudnessMeter` + the chunk reads. It must finish with the heap flat.
3. **Real Whisper, desktop** (the whisper.cpp build already used for the bleep work): one real speech clip whole and chunked with small chunks (40 s over a 4 minute clip made of the samples). Compare the words: no word lost at a cut, 99% equal text, times within 100 ms. This is the proof the chunking is safe. It is run by hand and the result goes in the PR.
4. **Emulator** (`SelfTest` / instrumented, the existing small model): chunked run with 4 s chunks equals the single run; a run stopped after chunk 2 and resumed from its journal equals the uninterrupted run; the service starts, shows progress and ends.
5. **Review**: the Opus reviewer loop of CLAUDE.md, in slices (sound file; chunking; readers; service and journal; policy and UI), then on the whole diff.

## Order of work

One branch, one PR (the user wants all of it in the next beta), commits in this order, each with its tests green:

1. `PcmFile` + `decodeToFile` + the envelope (tests 1, 2).
2. `ChunkPlan`, `WordMerge`, the engine loop, the memory retry (tests 1, 3, 4). The first point where a long video works.
3. The readers: silences, loudness, bleep levels, speakers, editor and export handle (tests 1, 2).
4. `SubtitleJournal` + `SubtitleJobs` + `SubtitleService` + resume UI (tests 1, 4).
5. `LongVideoPolicy`, the warning card and the blocks, strings, docs (tests 1).
6. Whole-diff review, `ci/i18n_check.py`, the web measurement, the PR.

## Risks and what is not covered

- **Real phones**: the Android code is compiled by CI only (no SDK here). The speed and warn/block numbers are estimates until a beta runs on a phone. The numbers are constants for that reason.
- **Whole run time**: an hour of speech is about 35 min of work on the learned speed, longer when the phone gets hot. The warning says so; nothing makes it faster here.
- **Process kill during a chunk** loses that chunk (at most 5 min of sound, about 3 min of work).
- **Cache cleared** while a job is stopped: decoded again (about a minute an hour), no result lost.
- **Android's 6 hour limit** on the foreground types: handled by pausing and the journal.
- **A video whose uri stops opening** after a kill (permission lost): the resume card says so and offers to pick the video again.
- **Quality at a cut**: owned by the plan (4 s of context each side, cut in a quiet spot); proven on desktop (test 3), not on a phone.
