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
- Reads: `read(startSample, count): FloatArray` (positional reads from the file, not memory-mapped, so the heap holds only the window), and `blocks(size) { ... }`.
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

## 7. Speed (measured first, nothing lowers quality)

A 23 minute Hebrew video on a OnePlus 15 (Snapdragon 8 Elite Gen 5): the estimate was about 25 minutes and matched the progress. So about 1.1x real time on a flagship; low-end phones will be slower, and section 5's warning and block already follow the estimate. The cause: the run is CPU only, the model is on the slow kernels, flash attention is off for the word timing, and the search is a beam of 3.

Rules: **nothing that lowers the quality**; nothing that crashes an older phone (every faster path is chosen by a runtime feature check and falls back to today's); every option is measured on a phone before it becomes a default.

**Decided**
- **Voice-detection skipping: dropped** (it can miss quiet speech and songs).
- **Word timing (DTW) stays on by default, as today.** Not on demand: re-aligning a word needs a new encoder pass over its 30 s window (about as slow as the main run, per window), so keeping the model loaded would not make bleeping quick. The speed test measures one cheap variant of it (a 10 s window with a reduced audio context: speed and agreement with the full DTW times). It becomes a feature only if that is fast and equal. Until then an optional "Faster, without precise bleep timing" switch (the plain word times; a bleep still works) is the only change, off by default.
- **The user picks the model by speed and accuracy**, like the face detection's modes (section 8).

**Phase 0: the speed test** (a hidden developer screen, Settings > About; not a feature for users). On a 60 s excerpt of a video the user picks (or the bundled clip) it runs variants and writes a short report to read, copy or share:

- Variants: threads (4, 6, 8, the CPU's count), flash attention on/off (with and without word timing), beam 1 and 3, the single-window alignment above, and every speech model file that is present.
- Per variant: whisper.cpp's timings (load, mel, encode, decode), total, speed (seconds of work per second of sound), peak memory, word count, and the agreement with the reference run (share of equal words; median and 95th percentile of the time difference), computed on the phone so no text leaves it.
- Header: phone model, SoC, Android version, RAM, CPU feature flags (dotprod, i8mm, fp16), core layout, app version, model file names and sizes, thermal state before and after.
- **Privacy**: no video name, no transcript, no personal data; shown in full before anything is shared; "Copy" and "Share" are separate taps; the app sends nothing.
- The same timings go to logcat (`FaceBlurWhisper`) on a normal run: `adb logcat -s FaceBlurWhisper:I ONIT:I`.
- A report from a low-end phone is needed before any default is set; the screen is built so a tester can run it in a minute.

**Also measured, shipped only with the numbers**
- **CPU kernels chosen at run time** (i8mm on the newer chips) through ggml's dynamic CPU variants; older phones keep today's library.
- **Thread count** by core layout.
- Greedy search, GPU and NPU: not now (quality, or too large a change).

## 8. Choosing the speech model

### Where models come from today (`app/src/main/assets/model-registry.json`)

- Face, people, speaker and identity packs: files in this repository at a pinned commit (`raw.githubusercontent.com/EladKaufman105/face-blur/<sha>/...`), exact size and sha256, checked on download. The selfie pack: Google's MediaPipe bucket.
- `speech-he` (ivrit.ai turbo q5_0, 574 041 195 bytes): this repository's release `models-1`, exact size and sha256.
- `speech-any` (stock multilingual turbo q5_0): **not pinned**. It downloads from Hugging Face `main` and is checked by a minimum size only (`unpinned`, `todo` in the registry). **Step 0** of this section: pin it where it is (see the source rule below), not mirror it.
- No model is in the APK. Downloads happen only after a tap, with the licence card and the sha256 check (`ModelStore`).

### Where a file is downloaded from (the rule)

- **A file that exists at its source is downloaded from the source**, not from us: the registry URL is pinned to a commit (`https://huggingface.co/<repo>/resolve/<40-hex commit>/<file>`), with the exact size and sha256 recorded, so the file can't change under the app, and the licence card links the source. This covers the stock models in `ggerganov/whisper.cpp` (turbo q5_0 and q8_0, small q5_1). The downloader already opens any HTTPS URL and follows redirects (`Downloader.allowUrl`), so no code change is needed for Hugging Face's CDN hosts.
- **A file we derive is hosted by us**, because no source file exists to download: the ivrit.ai q5_0 (already) and q8_0 (quantized in CI from ivrit.ai's f16 file). They stay in this repository's `models-N` releases (the 2 GB per file limit is not a problem at about 875 MB).
- **Optional mirror**: a registry row may carry a second `mirror` URL (same sha256), tried if the first fails (a deleted or moved source repo). Small change in `ModelRegistry` (parse the field, validate https) and `Downloader` (try it on a failed or refused first URL; the sha256 check is the same). Not required for the first beta; add it if the work is small.
- The web already downloads its Hebrew model from a Hugging Face repo directly (see `docs/parity.md`: the same source risk).

### What to offer (researched; Hugging Face pages could not be opened from the cloud session, so items marked "unverified" come from search snippets and must be checked by the implementer)

| Tier | Hebrew | Other languages | Size | Notes |
|---|---|---|---|---|
| **Standard** (default, today) | ivrit.ai large-v3-turbo q5_0 | stock large-v3-turbo q5_0 | 574 MB / about 574 MB (stock listed at 547 MiB) | already in the app |
| **Accurate** | ivrit.ai large-v3-turbo **q8_0**, quantized in CI from the ivrit.ai f16 file with the same quantizer | stock large-v3-turbo **q8_0** (listed at 834 MiB in whisper.cpp's table; Apache-2.0 / MIT as the source) | about 835-875 MB (exact size after the build) | closer to the unquantized model than q5_0, so equal or better accuracy; more RAM and storage; offer only where they allow it |
| **Fast** | ivrit.ai **zipformer2-66m** int8 (sherpa-onnx) | **tinyasr** for Arabic and Persian; stock **small** multilingual q5_1 for Automatic, English and the rest | 72 MB; 33 / 38 MB; 190 MB | see "Small models" below |

Earlier there was no Fast tier for Hebrew (the whisper-based candidates below did not pass).  ivrit.ai publishes ggml builds of the turbo, large-v3 and v2-d4 models only (no small or medium; unverified, from the organization's model list). Stock small is not usable in Hebrew: one third-party model card (Ozen-v1) reports word error rates of 29.9% / 39.6% / 37.4% for whisper-small against 5.5% / 6.1% / 8.1% for the ivrit.ai turbo on three Hebrew sets (unverified, the author's own harness). That would break the rule "no loss of quality". Candidates for a Hebrew Fast tier, none usable yet:

- `itayinbar/Ozen-v1`: a 61M model distilled from the ivrit.ai turbo, base `openai/whisper-base`; the card says it closes much of the gap, not all of it. Licence, exact architecture and any ggml file: unverified.
- `imvladikon/whisper-medium-he`: a third-party Hebrew medium with a `ggml-hebrew.bin`. Licence, quality and provenance: unverified.
- **Acceptance rule for a Hebrew Fast model**: run it and the Standard model on the ivrit.ai evaluation sets (`ivrit-ai/eval-d1`, `eval-whatsapp`) with whisper.cpp; accept only if its WER is within 2 points absolute of Standard on each, its licence allows redistribution, and its ggml conversion is reproducible in `models.yml` from a pinned revision. Until then the Hebrew screen shows no Fast tier, and says why ("a faster model for Hebrew is not available yet").
- Not now: Qualcomm AI Hub's precompiled Whisper large-v3-turbo for Snapdragon NPUs (aihub.qualcomm.com): a different runtime and licence, a research task of its own.

### Small models (Fast for Hebrew, Arabic and Persian)

Not Whisper, so not ggml: a second and third engine behind `SpeechEngine` (`A/subs/SpeechEngine.kt`); the chunk loop, journal, progress, cancel and language locking are the same. The journal holds the model's file name, so it never resumes under another engine or model. The acceptance rule above (within 2 points of Standard) is **not** met by these and was not applied: the owner chose speed and size for this tier, to be tried in a test build first.

| Language | Model | Runtime | Files | Licence |
|---|---|---|---|---|
| Hebrew | `ivrit-ai/zipformer2-66m-streaming-he` at `ee769a2a13b8`, int8 export | sherpa-onnx 1.13.8 (`ci/fetch-sherpa-onnx.sh`: built without text to speech, so without the GPL espeak-ng; static ONNX Runtime): online transducer, `zipformer2`, modified beam search, 4 paths, 1.5 s of zeros at the end | encoder, decoder, joiner, tokens (72.3 MB) | CC BY 4.0: credit in the licence screen |
| Arabic, Persian | tinyasr `ar` / `fa` at `c2e03f26442a` | tinyasr built by `ci/fetch-tinyasr.sh`: the whole-file API, beam 0, one language | `.tzf` and Silero VAD, downloaded gzipped (33.2 / 37.8 MB), unpacked once (49.9 / 42.3 MB on the phone) | Apache-2.0 (VAD: MIT) |

**Word times** (measured against the app's DTW times): zipformer's starts are about 0.20 s late and tinyasr's about 0.18 s early, and after that constant 90% of starts are within 0.10 / 0.14 s. Ends are not usable (over a quarter of words under 60 ms). So (`LooseTimes`): starts are corrected; an end is the next word's start, or earlier where the sound goes quiet; every word is marked untrusted (`TimedWord.loose`, saved in the DTW section as -2), and its bleep covers from 300 ms before its start to 250 ms past the next word's start (with no next word, past the end of the speech), at least 600 ms, and never less than the rule for any other word. The editor shows it as bleeped only when all of that stretch is under bleeps, so a neighbour's wide bleep that reaches into it does not make it look bleeped.

### The picker

- In Subtitles > Create, next to the language chips: the tiers that exist for the chosen language, each with its **exact size from the registry** and **the time it would take for this video** (`audio seconds x that model's learned speed`; a model never run uses a default from its size, marked "estimate"). The warning card of section 5 shows the chosen one.
- The default stays Standard. A tier is not shown when it has no registry row, or when the phone can't hold it (RAM, storage).
- Download on demand as the other models (Settings > Models lists the tiers, with the licence card and the Wi-Fi note).
- The web has its own model choice (`W/lib/speech.ts`): `docs/parity.md` gets the row; the web is not changed here.

### How a model file gets into the app (exact sizes exist only after the file is checked or built)

1. **Pin the stock files** (step 0, and Accurate/Fast stock files): add a `verify` mode to `models.yml` that downloads a file from the source at a given commit on a GitHub runner, prints its exact size and sha256, and publishes nothing. (Hugging Face is reachable from the runner, not from cloud sessions.)
2. **Build the derived files**: extend `models.yml` with the q8_0 of the ivrit.ai model (the quantizer step it already has, another type), published to a new `models-N` release. A published file is never replaced (the workflow refuses).
3. Someone with write access runs the workflow (Actions > Subtitle models > Run workflow); each log gives the exact size and sha256.
4. A PR adds the registry rows (name, size, sha256, url, title, licence, copyright, source, note; the licence metadata of #28; `unverified` where a card could not be read). Never invent a size or hash.
5. The picker shows the new tiers by itself.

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
6. `SpeedTest` and its report (phase 0, can ship in the first beta so the numbers come back early), then the model tiers (section 8, the rows added when the files are hosted) and the options of section 7 that the numbers support.
7. Whole-diff review, `ci/i18n_check.py`, the web measurement, the PR.

## Risks and what is not covered

- **Real phones**: the Android code is compiled by CI only (no SDK here). The speed and warn/block numbers are estimates until a beta runs on a phone. The numbers are constants for that reason.
- **Whole run time**: an hour of speech is about 35 min of work on the learned speed, longer when the phone gets hot. The warning says so; nothing makes it faster here.
- **Process kill during a chunk** loses that chunk (at most 5 min of sound, about 3 min of work).
- **Cache cleared** while a job is stopped: decoded again (about a minute an hour), no result lost.
- **Android's 6 hour limit** on the foreground types: handled by pausing and the journal.
- **A video whose uri stops opening** after a kill (permission lost): the resume card says so and offers to pick the video again.
- **Quality at a cut**: owned by the plan (4 s of context each side, cut in a quiet spot); proven on desktop (test 3), not on a phone.

## Handover to the implementing agent

**Decisions already made by the product owner**
- One branch (`feature/long-video-subtitles`), one PR into `develop`, commits in the order above, all of it in the next beta.
- A really long video may be refused (section 5); a long one that can be done warns first, with the estimate.
- Quality is never lowered for speed. Voice-detection skipping is dropped. Word timing (DTW) stays on by default. The model is chosen by the user by speed and accuracy (section 8). No model is bundled.
- A hidden speed test with a copy/share report (section 7); a report from a low-end phone is wanted.
- Design and visual layout belong to Elad: the new cards (warning, resume, model picker) follow the editor's existing look; ask before inventing a new pattern.

**Open for Elad**: whether the small models of section 8 stay after a phone trial; who runs `models.yml`; the numbers in section 5 (they are constants and are tuned after the first phone reports).

**Definition of done**: the unit tests, the flat-memory harness, the desktop whole-against-chunked comparison and the emulator tests of "Tests" pass; `python3 ci/i18n_check.py` is clean; `docs/parity.md` and `docs/followups.md` are updated; the PR template is filled in; the Opus review loop of `CLAUDE.md` has no blocking finding; the PR says what was verified on desktop and what only a phone can verify (Android code is compiled by CI here, speeds are estimates).
