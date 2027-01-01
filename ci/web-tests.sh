#!/usr/bin/env bash
# The web app's tests. Usage: ci/web-tests.sh <unit|1-11|subs>.
#   unit  the pure tests (no browser, no server, no media; a few seconds): run them first, so a failure shows fast.
#   1-11  the Chromium tests, in shards that take about the same time each. A shard's own header gives its job time in seconds (set-up
#         included) as measured on CI run 46289665733, or as estimated after a rebalance; the number after each test is the test's own
#         seconds (measured on CI, [~n] estimated from a local run). They need the built web/dist served at http://localhost:4173
#         (vite preview) and the test-media clips in /tmp/samples.
#   subs  the subtitles (Whisper and ivrit.ai's models, downloaded): its own job.
# FULL=1 (the weekly and manual runs) adds the longer variants: picture.cjs on the people's whole video, and
# `e2e.cjs ... tablet` [34 s] and `edit.cjs ... phone` [18 s] (variants of flows that run on desktop, and for e2e on
# a phone, in every run).
set -euo pipefail
cd "$(dirname "$0")/../web"
# ?coi=0: the service worker doesn't isolate the page (no reload on the first visit): the same pages as before it was added. coi.cjs and the subs job test the isolated page.
U="http://localhost:4173/?backend=wasm&coi=0"
# The phone editor is the tool sheet everywhere; ?sheet=0 (the last sheet= in the address counts) shows the layout before it, for the tests only.
# Most tests below were written on that layout and still run on it. U1 turns the tool sheet on (the flows that must work in it). sheet.cjs tests the sheet.
U="$U&sheet=0"
U0="$U"
U1="$U&sheet=1"
S=/tmp/samples
R=/tmp/web-results
FULL="${FULL:-0}"
export FULL
# A script that fails is run once more (a timing flake shows as a warning); two failures fail the shard.
# The failure's own lines (FAIL ..., the error and its first call frames), as an annotation anyone can read
# on the run page (the log itself needs sign-in). A GitHub annotation is one line: newlines are %0A.
note() {
  local level=$1 title=$2 log=$3 text
  text=$(grep -v '^\s*at .*node_modules' "$log" | grep -E -A12 'FAIL|Error|error:|Timeout|expect' | head -40)
  [ -n "$text" ] || text=$(tail -25 "$log")
  text=${text//'%'/'%25'}; text=${text//$'\r'/}; text=${text//$'\n'/'%0A'}
  echo "::$level title=$title::$text"
}
t() {
  echo "::group::$*"
  local log
  log=$(mktemp)
  if ! node "tests/$1" "${@:2}" 2>&1 | tee "$log"; then
    note warning "tests/$1 failed once, running it again" "$log"
    if ! node "tests/$1" "${@:2}" 2>&1 | tee "$log"; then
      echo "::endgroup::"
      note error "tests/$1 failed" "$log"
      rm -f "$log"
      return 1
    fi
  fi
  rm -f "$log"
  echo "::endgroup::"
}

case "${1:?shard}" in
  unit) # 3 s
    # Bleeped words never show in the subtitles: 5000 random sequences of split, merge, retime, delete, bleep, edit, translate and undo (pure, no browser).
    node tests/splitmask.cjs   # 2
    # Subtitles appear just before the speech and leave just before it ends (shared/vectors/subs/cues.json, the app's CueHoldTest), and the bleep spans never read a cue's times (pure, no browser).
    node tests/cuehold.cjs   # 1
    # Two languages at once, word by word: neither moves, rescales or restarts the other (the app's TwoLanguageWordsTest; pure, no browser).
    node tests/wordsboth.cjs   # 1
    # When subtitles show (the shift of all of them, "no gaps": shared/vectors/subs/timing.json, the app's CueShowTest): in order, inside the video, none lost, and what is bleeped or masked never changes (pure, no browser).
    node tests/subtiming.cjs   # 1
    # Face detection's pure parts: YuNet's decoding, the fusion with RetinaFace (the app's rules), the pace (1280 / 960 / 640 px, the full rate down to 8 a second), which frames get a detection and what that really covered (any frame rate, timestamps, VFR, cuts; never weaker in frames than before), the low-confidence flag, the old fast detection's 5 a second (what Fast goes back to without YuNet), the sensitivity (0 the default exactly; a higher one never covers less) (pure, no browser).
    node tests/fusion.cjs   # 1
    # Holes in the blur: a face lost for a moment is bridged, never over a hard cut, out through the edge or into another face; the suspected holes the notice tells; a stage's lights are not a cut (the app's HolesTest and iOS read the same vectors; pure, no browser).
    node tests/holes.cjs   # 1
    # The export sheet's line about the faces: on how many the blur is on and off (partly off counts as off, cut out, by hand; the app's ExportFacesTest; pure, no browser).
    node tests/exportfaces.cjs   # 1
    # Fast detection, the hybrid (YuNet at the frame's full size 15 a second + the fused pass 2.5 a second): the strides (ceil(fps / rate)), reduced when the target is missed, the stream's pace, its scoring, the merge of the two streams and the tracks they make (pure, no browser).
    node tests/hybrid.cjs   # 1
    # Face re-identification's pure parts: tracks that are one person grouped by their face embeddings (the vectors the app's FaceReidTest reads too), never when they share a frame, every group pairwise alike, grouping only relabels (no track loses a frame, the blur's coverage never shrinks), the alignment onto SFace's template, the choice of crops, splitting and merging people by hand (pure, no browser).
    node tests/reid.cjs   # 1
    # Selfie detection's pure parts: BlazeFace's anchors, decoding, weighted NMS and letterbox against MediaPipe's own results (the Android app's BlazeFaceTest checks the same fixture), the sensitivity's threshold (0.5 at 0 exactly, 0.3 at 1), the choice of mode (pure, no browser).
    node tests/blazeface.cjs   # 1
    # The remembered choices (what may be remembered, the settings list) and the merge of a second detection into the blurs ("Run detection again": Add never fewer, Replace keeps manual and edited blurs, the flags never weaker with Add) (pure, no browser).
    node tests/choices.cjs   # 1
    # The device report's pure parts and the rules that use the cores: how many CPU detectors run side by side (cores, memory, phones; never fewer than before), a software WebGPU adapter never used, the runtime's node placement read as counts, the pace not counting a detection that compiled shaders (pure, no browser).
    node tests/devdiag.cjs   # 1
    # The bleep's loudness follows the speech it replaces (the app's BleepLevelTest checks the same vectors): a quiet word a quiet beep, a loud one a louder beep under the cap, nothing clips (pure, no browser).
    node tests/bleep.cjs   # 1
    # Collapsed word times (a word with no length) are mended and a bleep over one covers the word and a pad past it (the app's WordTimesTest checks the same vectors; pure, no browser).
    node tests/wordtimes.cjs   # 1
    # A bleep over a word covers it by the recognizer's token-level DTW times (the app's DtwSpanTest checks the same vectors: DTW times and by-ear marks of 16 words, numbers only; pure, no browser).
    node tests/dtwspan.cjs   # 1
    node tests/cutsrt.cjs   # 1
    # "Translate" for one subtitle and "I checked, show it": when a translation shows with and without a bleep, every way an approval becomes void, projects saved before it, the masked text only to the translator (pure, no browser).
    node tests/linetranslate.cjs   # 1
    # The translations when the bleeps change: brought back, made again from the masked text, or checked; hidden meanwhile (pure, no browser).
    node tests/retranslate.cjs   # 1
    # What each export quality really gives: bitrate, size, "no difference" (the app's QualityEstimateTest has the same cases; pure, no browser).
    node tests/quality.cjs   # 1
    # The mask check warns on under 3% of small edits that keep the bleeped word hidden.
    node tests/warnrate.cjs   # 1
    node tests/heldwords.cjs   # 3
    node tests/watchdog.cjs   # 1
    # The size the preview is drawn at: the box it fills on the screen at most 2 px per CSS pixel (never an iPhone's 3x), steps of 160, 640 to 1280 (pure, no browser).
    node tests/previewsize.cjs   # 1
    # The renderer's frame cache (a frame with the same key is not uploaded again) never names a frame the texture does not hold: invalidated, unkeyed and changed keys upload (pure, a fake GL).
    node tests/framecache.cjs   # 1
    # The network rule for downloads (the app's NetworkPolicy.decide): mobile data asks or waits over the limit, Wi-Fi only, Download now; an unknown size is over any limit and is not printed as a size (pure, no browser).
    node tests/netrule.cjs   # 1
    # Cutting and masking share one alignment of tokens to words (seeded random cuts, bleeps and text edits).
    node tests/cutfuzz.cjs   # 1
    node tests/cutsnap.cjs
    # The alert strip's rule for what is not a privacy gate: it never takes any of a gate in view out of view (pure, no browser).
    node tests/stripscroll.cjs   # 1
    # Masking an edited subtitle: the shared vectors (shared/vectors/subs/align.json), which the app's AlignVectorsTest runs too (pure, no browser).
    node tests/alignvec.cjs   # 1
    # Russian subtitles' pure parts: the script, ё and stress marks in masked words, fillers; Persian from an older version is never translated (pure, no browser).
    node tests/russian.cjs   # 1
    # The keyboard's height (--kb) and which screens let it resize the layout viewport: a phone yes, a tablet no (its layout follows the viewport's height and orientation).
    node tests/keyboard.cjs   # 1
    # The subtitle guards (a loop of a word or a phrase cut, a stuck window and the stock lines made up for silence dropped, normal sentences untouched) and the sound's resampler (a windowed sinc: tones in the band keep their level, tones above 8 kHz vanish, chunks equal the whole) (pure, no browser).
    node tests/resample.cjs   # 1
    # The hidden game's rules, seeded: a fallen face and a touched dog or cat cost a life, a fast finger's whole segment hits, the streak's bonus, the difficulty curve, the magic cube, five taps to open, never more than three white flashes a second (none with less motion).
    node tests/egg.cjs   # 1
    # Extended detection's tiled fine pass for small, distant faces (the plan: every pixel in a tile at the frame's own size, none over 640 px, overlap on the seams; flat tiles; a tile's faces back in the frame, seam boxes dropped; the tiles only ever add detections, never change a default box) (pure, no browser).
    node tests/tiles.cjs   # 1
    # The batch's time estimate by detection mode: Extended's tiles make its analysis several times slower, so each mode (Normal, Extended, Fast, Selfie) learns its own speed on this device (pure, no browser).
    node tests/batchspeed.cjs   # 1
    # Which device is a phone for the "turn your phone" screen: a short screen, a coarse pointer and a main pointer that can't hover; a touch laptop never (pure, no browser).
    node tests/orient.cjs   # 1
    # The note a running analysis leaves in the tab's session storage, so that a page the browser killed (WebKit does, silently, when a tab uses too much memory) is told on the home screen (pure, no browser).
    node tests/crashmark.cjs   # 1
    # The low-memory profile (iPhone and iPad also with the desktop site, 4 GB or less): who gets it, the step down after a kill and the flag that remembers it, what each level changes (never what is found at level 1), and one heavy job (faces or speech) at a time (pure, no browser).
    node tests/lowmemlogic.cjs   # 1
    # The breadcrumb of a running detection or subtitles job (written at once for a new phase and at most once a second inside one, numbers and words only, read back after a kill into the crash report's line, a page that is gone told from a second tab; pure, no browser).
    node tests/breadcrumb.cjs   # 1
    ;;
  1) # about 595 s (274 + offline.cjs ~170 + playdet.cjs ~150, estimated)
    # Face detection with YuNet: RetinaFace + YuNet at 960 px (in the detector workers, and as one detector with YuNet in its own worker) finds no fewer faces than the old web detector (RetinaFace alone, 640 px) on the same frames of the stress clip and the classroom.
    t detect.cjs "$U" $R/detect 1.5 $S/stress_cuts.mp4 $S/classroom.mp4   # 73
    # Templates (a built-in look applied, edited and restored, copied and deleted) and two videos
    # at once as a batch kept in a folder of projects. The speech model is blocked, not downloaded.
    t templates.cjs "$U" $S/speech_two.mp4 $S/walk.mp4 $R/templates   # 88
    # Settings: language, light / dark / the device's, the color palette; kept after a reload.
    t settings.cjs "$U" $R/settings   # 2
    # A video shared to the installed app (Web Share Target) or opened with it.
    t share.cjs "$U" $S/walk.mp4 $R/share   # 2
    # The page is cross-origin isolated by the service worker (threads for WebAssembly): one reload on the first visit, none after.
    t coi.cjs "http://localhost:4173/?backend=wasm" $R/coi   # 8
    # Two fingers on the video resize the selected blur, one undo step each.
    t pinch.cjs "$U" $S/walk.mp4 $R/pinch   # 8
    # The keyboard: groups by number, play / pause, a frame step, undo and redo.
    t keys.cjs "$U" $S/walk.mp4 $R/keys.png   # 6
    # Open-source licences (the Settings row): the models, libraries and fonts the web app is made of, each with its notice and full text, served by the site itself (no request leaves it).
    t licences.cjs "$U" $R/licences   # 3
    # The privacy policy: Settings' row opens privacy/ (Hebrew and English, the contact), no script, 390 px light and dark, never replaced by the app under the service worker.
    t privacypolicy.cjs "$U" $R/privacypolicy   # ~8, estimated
    # The export's privacy gates and defaults as the app has them: the no-blur warning, the export blocked while the people background has no masks, quality like the source, the HDR note and the faces' count on the done screen.
    t parityexport.cjs "$U" $S/walk.mp4 $R/parityexport   # ~40
    # The "thumb" home (the main action whole in the lower part of the first screen at 360x640, 390x844 and 1440x900, the quick tools by group color, the privacy line, no promise of automatic blur, recent projects with their status as an icon and a word, the alert for an unfinished detection, the batch reachable) and the flat Settings (sections, Models as the one sub-page, back and Escape close one level, a full page on a phone).
    t homethumb.cjs "$U" $R/homethumb   # ~15
    # The home screen, settings and templates as the app's: Hebrew first in a Hebrew browser, the six quick tools (Remove background opens the picture tab), the Licences row, a restore that asks, the template editor's export lists and watermark switch.
    t parityhome.cjs "$U" $S/walk.mp4 $R/parityhome   # ~12
    # The language of a first visit (he / iw, ar, en, another; used before; a saved choice), the three-language picker at 360 px, Arabic right to left (no media).
    t langfirst.cjs "$U" $R/langfirst   # ~15, estimated
    # Settings > Models, as the app's: the speech models in the browser (Cache Storage "transformers-cache", seeded with fake files of known sizes) among the packs, with their states and sizes, one deleted after a question, Delete all, Escape closing only the sheet; he and en, phone and desktop. No model downloads.
    t modelstore.cjs "$U" $R/modelstore   # ~6
    # The web app offline, only when asked ("Keep the app for offline"): nothing is cached before; on mobile data the question with the size, Wait for Wi-Fi, Download now fills the core only; then the test's own server is stopped and the page reloads from the cache (still isolated), finds faces, a model in the browser needs no request, one that isn't says so; a deploy (a changed copy of the build): online the page is the new build, its fill copies unchanged files, a file that never arrives keeps it incomplete, offline the older complete cache serves the older build whole (its page's chunk too), then the older cache goes. Uses web/dist directly (not the server on 4173) and the isolated page.
    t offline.cjs dist $S/walk.mp4 $S/speech_two.mp4 $R/offline   # ~170 (measured locally)
    # The video plays as usual while the faces are searched for (on a phone too): Play is on, the picture is the video's own frame (paused, playing, after a seek, full screen) under the label that the faces are not blurred yet, which is never absent until a frame is drawn with what was found; a hand blur added meanwhile is kept, the export waits, the video plays on when the search ends and the blur is the one of a run with no playback; a stopped search takes the label away.
    t playdet.cjs "$U1" $S/walk.mp4 $S/headpose.mp4 $S/classroom.mp4 $R/playdet   # ~150, estimated
    # The same, part 2: alerts that arrive while something is scrolled or typed, "Go to the subtitle", the export sheet's "Bleep settings".
    t deskalerts.cjs "$U" $S/walk.mp4 $S/stress_cuts.mp4 $R/deskalerts2 2   # ~390 (measured locally)
    ;;
  2) # about 520 s (360 + blurwanted.cjs ~160, estimated)
    # Face blur is never reported as protecting what it did not search, and never silently turns off: a blur by hand with no search is a check and the export warns, a failed detection is blocked (the done screen claims nothing), a template with its own detection restarts a running one, a project reopened mid-detection is listed as unfinished and opens blocked.
    t blurwanted.cjs "$U" $S/walk.mp4 $R/blurwanted   # ~160
    # A blurred or pixelated face has no ring of the original background when a background effect is on (a green screen keyed out, the people's mask): the faces are drawn from the frame with its new background, as the app does; no background: the same pixels as before; the export's canvas the same. Synthetic frame, the renderer run directly (no clip, no server).
    t ringbg.cjs $R/ringbg   # ~25
    # The hidden game: five taps on the version in Settings open it (none of its files asked for before), a round played and lost, Escape, X and Back close it and leave Settings exactly as it was (he on a phone, en on a wide screen with less motion).
    t egggame.cjs "$U" $R/egggame   # ~40, measured locally
    # The editor's panels on a phone (390 px), as the app's, part 1: each group one compact panel of a bounded height with its tools as chips, the video in view, nothing sideways, no empty "more options" (he and en, four phone sizes); no detection; jobs that outlive a group switch.
    t panels.cjs "$U0" $S/speech_two.mp4 $R/panels1 $S/classroom.mp4 1   # ~65
    # Detection that ran lighter than the app's is never silent: the notice in the editor, on a phone, on the "no faces" screen (he and en), none after a full run; "blur and save straight" stopping at the check screen.
    t reduced.cjs "$U" $S/walk.mp4 $R/reduced   # 63
    # The "check these faces" notice: said once with a close button, remembered in the project, back after a new detection; suspected holes counted and gone through place by place; what says faces are not blurred cannot be closed.
    t checknotice.cjs "$U" $S/walk.mp4 $R/checknotice   # ~120, estimated
    # The preview never freezes silently or shows an unblurred face: a player that plays over a frozen picture (a 4K clip on a phone) still redraws on the eye, the guides and the finished detection, is paused with a notice and a retry, the "original" view is labelled, a preview that cannot be drawn is covered (never the raw video), a 4K frame is drawn at most 1280 px.
    t playback.cjs "$U1" $S/walk.mp4 $R/playback   # ~100
    # The preview keeps playing on a phone (Android Chrome, a 4K clip, a throttled CPU): the source video is a real full-size element under the picture (decoded and presented, never seen, not even with the picture hidden), a gone frame leaves the blurred picture with a small pill and not the black cover (the cover stays for a picture the eye or the faces changed under), a slow start and a page in the background are not stalls, a reload that makes no frame is tried again by itself.
    t previewcover.cjs "$U1" $S/walk.mp4 $R/previewcover   # ~130
    # The preview plays smoothly on an iPhone's numbers (390 px wide at a device pixel ratio of 3, the CPU 4x slower, a 1080p and a small 30 fps clip with faces, blurred): the picture's canvases are drawn at no more than 2 px for each CSS pixel (800 px, not the screen's 1170 or 1280), the media clock keeps up with the wall clock, the editor's root is rendered at most about ten times a second (not for every frame).
    t iosplay.cjs "$U1" $S/walk.mp4 $R/iosplay   # ~150, estimated
    # A mouse drags the timeline on a desktop (1280x800): the filmstrip and the ruler scrub, a click seeks.
    t timelinedrag.cjs "$U" $R/timelinedrag   # ~15
    # Fast detection, the hybrid, on the crowded classroom clip: YuNet's stream really runs (its counter is above 0) and the hybrid finds at least as many face tracks as the old Fast (the fused pass alone) on the same clip; a stream pinned under its target says reduced.
    t fasthybrid.cjs "$U" $S/classroom.mp4 $S/walk.mp4 $R/fasthybrid   # ~50 (~100 measured locally)
    # Subtitle design: styles, fonts (one imported with Hebrew, one without), effects, burned into the export.
    t style.cjs "$U" $S/speech_two.mp4 ../app/src/main/assets/fonts/heebo.ttf /usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf $R/style   # 38
    # An SRT imported over subtitles that have bleeped words asks first; keeping changes nothing; replacing is undone with its words and bleeps.
    t subsimport.cjs "$U" $S/speech_two.mp4 $R/subsimport   # 5
    # The subtitles' timing and "no gaps" on a phone: buttons, slider and reset move the SRT and the paused preview, kept with the project, a bleeped word stays hidden, no hand-set times while shifted, an import resets the shift.
    t subtiming-ui.cjs "$U1" $S/speech_en.mp4 $R/subtiming   # ~20, estimated
    # Speakers found from their voices (the sample's two halves).
    t speakers.cjs "$U" $S/speech_two.mp4 $R/speakers   # 10
    # Sounds imported from the device: kept, placed, mixed into the export, deleted.
    t mysounds.cjs "$U" $S/walk.mp4 $R/mysounds   # 8
    if [ "$FULL" = 1 ]; then
      # Face detection, the editor and the export on a tablet.
      t e2e.cjs "$U" $S/walk.mp4 $R/tablet tablet   # 34
    fi
    # The same, part 3: a running task beside the warning, a chosen sound, everything at once in longer languages.
    t deskalerts.cjs "$U" $S/walk.mp4 $S/stress_cuts.mp4 $R/deskalerts3 3   # ~200 (measured locally)
    ;;
  3) # about 575 s (236 + the alert strip at its cap, ~70, + the new-alert screens ~60, the subtitle's bar ~50 and the pills in the strip ~40: estimated; + statusdismiss.cjs ~120)
    # The editor's panels on a phone, part 2: many face tracks and a failed sound step on the smallest phone; the phone's states at four sizes and on short screens (he and en); a wide screen's "more options".
    t panels.cjs "$U0" $S/speech_two.mp4 $R/panels2 $S/classroom.mp4 2   # ~63
    # A deep voice on a clip with speech.
    (export VOICE=1; t e2e.cjs "$U" $S/speech_two.mp4 $R/voice)   # 58
    # The editor as the app's, part two: effect cards that play (still with less motion), font cards each in its font, a group's tool chips on one row (360-412 px, he and en), the tablet layouts (upright under 840 px: one column; the rail of groups and the panel beside the video).
    t parity.cjs "$U" $S/speech_two.mp4 $R/parity ../app/src/main/assets/fonts/heebo.ttf   # 54
    # Subtitles on a phone (390 px): the one button on the first screen, the looks as drawn cards, one tap applies one, a subtitle edited where it is, 44 px targets. No model.
    t subsmobile.cjs "$U0" $S/speech_two.mp4 $R/subsmobile   # 10
    # "Translate" for one subtitle and "I checked, show it" on a phone: both languages typed by hand, the button, a bleep, approvals and what voids them; the note and the .srt each time. No model, a stubbed translator.
    t linetranslate-ui.cjs "$U0" $S/speech_two.mp4 $R/linetranslate   # [~20]
    # The bleeped line translated again by itself, the typed one checked, undo, and a project reopened meanwhile. Stubbed translator.
    t retranslate-ui.cjs "$U0" $S/speech_two.mp4 $R/retranslate   # [~60]
    # Where it was filmed and on what phone don't go out with the export.
    t privacy.cjs "$U" $S/speech_two.mp4 $R/privacy   # 13
    # The phone editor's tool sheet, the alert strip at its cap: three alerts (a failed voice change, the people background's block, the reduced-detection notice; privacy first) with the keyboard up at 26 and 40 px text, 360x560 (he, en) and 360x640: no row squashed, the strip scrolls as a whole, its first row whole at scroll 0.
    t sheet.cjs "$U" $S/speech_two.mp4 $R/sheetcap cap   # ~270 (70 + 60 + 50 + 40: the cap screens, the alerts that come in at a scrolled strip, the selected subtitle's bar, the pills that move into the strip)
    # The status line's "protected" is swiped away (either way, a fling, its X) and stays away until a new detection; a tap, a vertical move and a short swipe do nothing; a warning or a blocked line can never be thrown away.
    t statusdismiss.cjs "$U0" $S/walk.mp4 $R/statusdismiss   # ~120, estimated
    ;;
  4) # about 730 s (2026-12: it hit the 25-minute limit with tasks, iossafe and install.cjs, now in shards 9 and 6; FULL=1: more)
    # The app installs as a full-screen app (no browser bar), each channel as an app of its own: standalone, a relative start_url and scope, ids that differ, the 192, 512 and maskable icons as real PNGs, the service worker (the built release; web.yml checks the beta's build the same way before it publishes).
    t manifest.cjs dist release   # 1
    # The face detector is made ahead once face blur is wanted (a tap on the Faces group; nothing for someone who only edits): "Turn on" takes it at once, with no request for them; turned on before it is made the strip says the engine is loading; with the model refused the blur is blocked, never protected.
    t prewarm.cjs "$U" $S/walk.mp4 $R/prewarm   # ~40
    # While face blur was never asked for, nothing is under the video (a running task still is), on a phone, a tablet on its side and a computer; blur is turned on from the Faces menu; a cancelled detection says the faces are not blurred until "No face blur"; a selected blur has the strength of all the faces.
    t bluroff.cjs "$U" $S/walk.mp4 $R/bluroff   # ~90, estimated
    # The start of detection: the strip counts the engine's steps (no 0% that does not move); a speech download does not hold detection back (not low-memory), and on a low-memory device the strip says it waits for the speech.
    t engstart.cjs "$U" $S/walk.mp4 $S/speech_en.mp4   # ~25
    # The picture: a green screen, a 9:16 frame, a steadied camera, the people's background (on 6 s of their video; FULL=1: all of it).
    t picture.cjs "$U" $S/green_screen.mp4 $S/classroom.mp4 $S/walk.mp4 $S/speech_two.mp4 $R/picture   # ~60
    # The editor first: a picked video opens the editor, blur is one optional tool found in the background, the strip under the video, the template sheet, a calm export without blur and the download on the done screen.
    t editorfirst.cjs "$U" $S/walk.mp4 $S/classroom.mp4 $R/editorfirst   # ~60
    # A template renamed where it is picked; no face detection with no face blur (one video, a batch); the home screen's several videos apart; the template editor's subtitle preview moving; a template's font; a template saved from a tool's video.
    t usernotes.cjs "$U" $S/speech_two.mp4 $S/walk.mp4 $R/usernotes   # 43
    # The speech model's flow with no download: faster / better quality kept, a stuck recognition ends with an error and a retry, Cancel ends the worker, a template asks before downloading.
    t subsflow.cjs "$U" $S/speech_two.mp4 $R/subsflow   # 38
    # A software WebGPU adapter (headless Chromium's SwiftShader, not told ?backend=wasm) is never used for detection: the CPU workers run (more than one on a machine with cores), the report says why and lists the adapter, node placement, threads, isolation and the detector pool.
    t softgpu.cjs "http://localhost:4173/?coi=0" $S/walk.mp4 $R/softgpu   # ~25
    # A subtitles job shows life at once (no model: a stub for the Hub): the model is asked for at the start, beside the sound's reading, and the sound's percent shows with the model's phase.
    t subsstart.cjs "$U" $S/speech_two.mp4 $R/subsstart strict   # 8
    # Settings > Models downloads, as the app's: every pack (Hebrew subtitles, the Whisper sizes) with its state, Download through the pipeline a subtitles job opens (the Hub is a local route with small fake files) filling "transformers-cache" under Transformers.js's own keys, progress, On device, Cancel, mobile data asking first, Wi-Fi only, "Download all for offline" with the storage kept or not, no connection.
    t modeldl.cjs "$U" $R/modeldl   # ~10
    # The Hebrew model's offer in Subtitles > Create, on a phone (390 x 844, Hebrew; the Hub is a local route with small fake files): the card (why, the pack's size, Wi-Fi, on the device, offline) when the speech is Hebrew, chosen or "Automatic" in the Hebrew app; "Not now" hides it for 14 days (or until Settings > Models opens); Use downloads with progress and Cancel, then chooses it and keeps it as Hebrew's default; a failed download says why and keeps the current model; the Automatic chip names the app's language whatever chip was tapped last; English.
    t hebmodel.cjs "$U" $S/speech_two.mp4 $R/hebmodel   # ~60
    # Memory on a phone (iPhone, WebKit): the ready screen's player is let go of when the analysis starts, the running analysis leaves a note that a killed page reads (told once on the home screen, with details), a reload on purpose does not, and a 4K 60 fps clip (made with ffmpeg) starts in Normal detection with no tiles and cancels cleanly.
    t iosmem.cjs "$U" $S/walk.mp4 $R/iosmem   # ~45
    # The low-memory profile (an iPhone's Safari and an iPad's desktop site by user agent; a 4 GB phone): one detector and no second set of workers, one analysis worker alive, frames and bitmaps closed (counted in the worker), the blur not fewer, a kill steps the next run down (smaller pass, said on the video) and a good run forgets it, subtitles never the Hebrew or large model on an iPhone.
    t lowmem.cjs "$U" $S/walk.mp4 $R/lowmem $S/speech_en.mp4   # ~120
    ;;
  5) # about 640 s (reidbrowser.cjs took about 650 s of the job's 1040 s while it also grouped by hand, exported twice and ran the Wi-Fi and Cancel cases; those are now reidexport.cjs in shard 6 and reidwifi.cjs in shard 10)
    # Face re-identification in the real pipeline (detection, tracking, SFace on the device) on test-media clips: stress_cuts (two men and a woman seen again after cuts) has its stretches grouped into fewer people with the faces coming in already grouped with no tap (the model fetched by the detection, no button) and the blurs exactly the same as with the grouping off (coverage never shrinks); with the grouping turned off nothing is fetched or grouped and the button asks and groups by hand, a person's stretches in one lane row and never overlapping, its tile turning all of them off and on, separate and merge by hand with undo, two people on screen together refused; classroom (four people on screen together) groups nobody.
    t reidbrowser.cjs "$U" $R/reid $S/stress_cuts.mp4 $S/classroom.mp4   # ~60
    # The calm phone editor (360x640 and 390x844, Hebrew and English): the detecting strip is one row with a big percentage and a centred 48 px Cancel under the transport, the waiting Export is quiet and says why, the "Found N faces" snackbar is one line outside the picture, the done screen has Download, Share and the privacy reminder in view.
    t calm.cjs "$U" $S/walk.mp4 $R/calm   # ~300 (measured locally on 2 cores: 10 min)
    # A subtitle edited so a bleeped word may show: the alert, the mark on the timeline, the export asking first; a deleted subtitle's bleeps listed.
    t maskwarn.cjs "$U" $S/speech_two.mp4 $R/maskwarn   # 37
    # SRT is no switch in the export sheet: "Save subtitles (SRT)" in the subtitles panel writes the masked file; the unmasked one (for editing) asks first.
    t srtsave.cjs "$U" $S/speech_two.mp4 $R/srtsave   # 12
    # A question never takes the second tap of the double tap that opened it (real touch taps: the unmasked SRT, SRT with the masking off, Models' "Delete all"); the keyboard answers at once but not from a held key, and no shortcut reaches the editor under a question.
    t askguard.cjs "$U1" $S/speech_two.mp4 $R/askguard   # ~120
    # The landing page (/home/): it loads whole, its parts work, its links lead to the editor.
    t home.cjs "http://localhost:4173/" $R/home   # 32
    # The watermark's logo kept between visits and a template's logo shown; the template editor asking before it drops changes, and "Edit" for the chosen template (ready screen, batch); the safe zone's switch, chooser and mock (9:16 only, never in the export); the thin scrubber over a phone's panel; the low-confidence rule.
    t parity2.cjs "$U0" $S/speech_two.mp4 $S/stress_cuts.mp4 $R/parity2   # 30
    # Playback over cuts close together (one a frame apart, one to the end of the video): the clock keeps moving, no jumping again and again.
    t cutskip.cjs "$U" $S/speech_two.mp4 $R/cutskip   # 30
    # Face detection on the CPU path, the editor, the export: desktop and a phone.
    t e2e.cjs "$U" $S/walk.mp4 $R/desktop   # 28
    t e2e.cjs "$U" $S/walk.mp4 $R/phone phone   # 28
    # The same flow with the tool sheet on (its Done is a panel close too).
    t e2e.cjs "$U1" $S/walk.mp4 $R/phonesheet phone   # 28
    if [ "$FULL" = 1 ]; then
      # Editing on a phone.
      t edit.cjs "$U" $S/speech_two.mp4 $R/editp phone   # 18
    fi
    # The editor as the app's, part three (in English): a subtitle merged with the one before or after it, a tablet's side panel with
    # the selected subtitle's properties, the blur view (blur / outlines), the export's size estimate, a failed export's details to
    # copy, the report of an error nothing caught.
    t parity3.cjs "$U" $S/speech_two.mp4 $R/parity3   # 25
    # The phone editor, round 2 (the owner's test of the beta), at 320x568 to 430x932 in Hebrew: no page scroll, the top bar's buttons whole, one side gutter, the video taking the free room when only the timeline shows, the reduced-detection notice a line of the alert strip and not a box on the video, the safe zone's overlay the video's own rectangle in a wider stage.
    t sheet2.cjs "$U" $S/stress_cuts.mp4 $R/sheet2   # ~150
    t sheetrows.cjs "$U" $S/classroom.mp4 $R/sheetrows   # ~60: the full timeline with several lanes of faces and subtitles shows whole lanes
    # The cut stretch's restore bar appears only after a tap on the cut (never from the playhead passing over it, so the video never changes size), phone sheet and desktop (~40).
    t cutbar.cjs "$U" $S/stress_cuts.mp4 $R/cutbar
    # A tap on nothing clears the selection (the video, the black around it, the timeline, the time's row); a drag, a long press and scrubbing keep it; phone sheet and desktop (~35).
    t tapclear.cjs "$U" $S/stress_cuts.mp4 $R/tapclear
    # The overlays (blur outlines, safe zone, subtitles) are the video's rectangle on every animation frame while the stage changes size (~35).
    t overlayfit.cjs "$U" $S/stress_cuts.mp4 $R/overlayfit
    # The full-screen preview: fills the screen, no editing chrome, controls that hide, back at the same time; with the Fullscreen API and without (~60).
    t fullscreen.cjs "$U" $S/stress_cuts.mp4 $R/fullscreen
    # A phone is upright only: the manifest has no orientation (an installed phone is locked by the page); a phone held sideways (740x360, coarse pointer) outside the full-screen preview sees the "turn your phone" screen (home and editor), playback paused, nothing unmounted; turned back, the editor is as it was; full screen in landscape shows none; a tablet and a desktop never see it (~40).
    t portrait.cjs "$U" $S/walk.mp4 $R/portrait
    ;;
  6) # about 665 s
    # The sound's cleanup, MP3 (from the export sheet), a lower size and frame rate.
    t sound.cjs "$U" $S/speech_two.mp4 $S/classroom60.mp4 $R/sound   # 28
    # No faces found: wider detection offered, a blur by hand in the editor.
    t nofaces.cjs "$U" $R/nofaces   # 25
    # Editing: a blur by hand (followed, split, deleted, ended), cuts by hand and of pauses.
    t edit.cjs "$U" $S/speech_two.mp4 $R/edit   # 24
    # A tool from the home screen; faces found later; the editor kept across the export.
    t tools.cjs "$U" $S/walk.mp4 $R/tools   # 22
    # A sound step that fails never exports the original voice: the editor's export stays blocked, a batch item fails.
    t soundfail.cjs "$U" $S/speech_two.mp4 $R/soundfail   # 19
    # Subtitles as a list (from an SRT) and their translation; projects kept, opened, renamed, deleted.
    t project.cjs "$U" $S/speech_two.mp4 $R/project   # 15
    # Which speech model the subtitles tab offers (no download): ivrit.ai's for Hebrew, with its size; Whisper for the other languages.
    t subsplan.cjs "$U" $S/speech_two.mp4 $R/subsplan   # 15
    # Phone feedback, third round: the speech model's choice is a list (one full-width option a row, the Hebrew model's warnings in lines of their own, nothing overlapping), the speaker count chips (the Automatic pill whole, equal circles), the timeline's filmstrip ending where the video ends; 360x640 and 390x844, he and en, both phone layouts.
    t phonefb3.cjs "$U" $S/speech_two.mp4 $R/phonefb3   # ~90, estimated
    # Phone feedback, round 4: square home pictures and the list's lead card, whole dates, the context bars' equal buttons and scroll hint, the faces notice's colour, × and swipe.
    t phonefb4.cjs "$U" $S/walk.mp4 $S/speech_two.mp4 $R/phonefb4   # ~150, estimated
    # The analysis stats panel: tiles and charts that update, more details, an (i), Copy details (the report, with the GPU, node placement, threads, isolation and detector pool).
    t stats.cjs "$U" $S/walk.mp4 $R/stats   # 14
    # The export's stats panel: a tap on the percentage opens tiles (encode speed, frames, blur per frame, encoder, time), details, (i), Copy; phone (he) and desktop (en); the pure history and report.
    t exportstats.cjs "$U" $S/speech_two.mp4 $R/exportstats   # ~25
    # Subtitles on the timeline, as the app's: a tap selects, the bar's Start / End here, split, merge, delete and text, the edges dragged, all undone; bleeps follow their words. Desktop and a phone.
    t cues.cjs "$U" $S/speech_two.mp4 $R/cues   # 13
    t cues.cjs "$U" $S/speech_two.mp4 $R/cuesp phone   # 13
    t cues.cjs "$U1" $S/speech_two.mp4 $R/cuespsheet phone   # 13
    # A template's translation (no model, a stubbed translator): the editor's switch and the video's four choices, the switch on the ready screen, translated in "save straight away" and in the editor it opens; a browser with none: a note, the subtitles kept.
    t tpltranslate.cjs "$U" $S/speech_two.mp4 $R/tpltranslate   # 22
    # Every face still blurred when the faces are grouped by the detection: stress_cuts exported with the grouping off and on (never asked: on), the two videos the same (encoder noise only) and blurred against the clip, the faces grouped with no tap.
    t reidexport.cjs "$U" $R/reidexport $S/stress_cuts.mp4   # ~300, estimated
    # An iPhone's safe mode (WebGPU present in the mock, no ?backend in the address): detection on the CPU path and never the GPU, nothing lowered, the same blur as a computer's CPU run, no worker left when it ends, a breadcrumb kept (and none after a good run), the crash report saying where a closed page was (also the subtitles'), the kill remembered for three good runs, the lighter-mode note before the next run, level 2 marked partial.
    t iossafe.cjs "$U" $S/walk.mp4 $R/iossafe $S/speech_en.mp4   # ~120
    # The offer to add ONIT to the home screen: a fake beforeinstallprompt on a phone shows the sheet and "הוספה" asks the browser; "לא עכשיו", Escape and back snooze it for 14 days; nothing on a computer, in the installed app, in an app's browser or in Chromium without its prompt; Safari on iPhone and iPad, and Firefox, show the steps (no media).
    t install.cjs "$U" $R/install   # ~75
    ;;
  7) # about 705 s (229 + the alert strip, part 2, ~170 + lineedit.cjs twice ~120 + bleepset.cjs twice ~80 + bleepfold.cjs twice ~60, estimated; it took 570 s as one part with the reduced-notice screens)
    # Which frames get a detection, measured in the browser: a clip re-timed to 20, 24, 25 (WebM), 30 and 31 fps at the full rate (15 a second or the app's cadence), no notice; a tune under the need measured short.
    t gate.cjs "$U" $S/walk.mp4 $R/gate   # ~70 (110 measured locally)
    # Fast detection and the sensitivity: the Faces panel's modes, fast's warning and the slider; a fast run measured near 5 a second
    # (not reduced) with its notice kept in the editor (he; en on a phone) and "blur and save straight" stopping at the check screen;
    # a higher sensitivity finding extra detections and no fewer faces (classroom, pinned at 320 px).
    t fast.cjs "$U" $S/walk.mp4 $S/classroom.mp4 $R/fast   # ~90 (measured locally)
    # Selfie detection (BlazeFace on every frame): the Faces panel's four modes and selfie's warning; a face on (nearly) every frame of two
    # talking-head clips (one stored sideways), the notice kept in the editor (he; en on a phone), faster than normal detection on the same
    # clip; "blur and save straight" stopping at the check screen; the mode kept in a template (older versions read normal); a sensitivity
    # finding extra detections and no fewer faces (classroom).
    t selfie.cjs "$U" $S/headpose.mp4 $S/portrait_rot90.mp4 $S/classroom.mp4 $R/selfie   # ~60 (measured locally)
    # The phone editor's tool sheet, the alert strip, part 2: the same at 360x560 (he and en).
    t sheet.cjs "$U" $S/speech_two.mp4 $R/sheetalerts2 alerts2   # ~170
    # The one page that edits subtitle words (Subtitles list; Edit > By text only opens it), both phones in Hebrew (dark): compact rows, one line opened alone (the playhead jumps to it), its text edited, a word cut and brought back, bleeped, quick-bleeped and un-bleeped, the whole line cut (also a line with no words); the saved SRT (before and after a text edit), the picture's subtitle and the mask warning (above the text, in view with the keyboard up) keep a bleeped word hidden
    t lineedit.cjs "$U0" $S/speech_two.mp4 $R/lineedit0   # ~60, estimated
    t lineedit.cjs "$U1" $S/speech_two.mp4 $R/lineedit1   # ~60, estimated
    # One place for the subtitle lines: no Bleep tab and no second list or text box in any tool or group; the bleep settings (the sound, hiding in the subtitles, clear, the bleeps with no subtitle) are a fold at the top of the list, both phones, he and en, dark; the tool sheet off and on.
    t bleepset.cjs "$U0" $S/speech_two.mp4 $R/bleepset0   # ~40, estimated
    t bleepset.cjs "$U1" $S/speech_two.mp4 $R/bleepset1   # ~40, estimated
    # The bleep fold's polish: bleeps with no subtitles stay reachable (Create tool), "shown in subtitles" in the closed fold when hiding is off, the export sheet's link opens the fold.
    t bleepfold.cjs "$U0" $S/speech_two.mp4 $R/bleepfold0   # ~30, estimated
    t bleepfold.cjs "$U1" $S/speech_two.mp4 $R/bleepfold1   # ~30, estimated
    # The computer layout's privacy alerts stay whole and reachable (1101x540 up, panel open or closed, a subtitle, face or sound selected), and "Bleep settings" shows them.
    t deskalerts.cjs "$U" $S/walk.mp4 $S/stress_cuts.mp4 $R/deskalerts 1   # ~200 (measured locally): the window sizes
    ;;
  8) # about 620 s (255 + the alert strip, part 3, ~170 + homedelete.cjs ~180 + homestamp.cjs ~30, estimated)
    # Run detection again: the sheet, the question (Add / Replace, Remember my choice), Add and Replace each one undo step, no question once remembered, Settings > Remembered choices (Clear, Clear all, the empty state, in English), Stop leaving the blurs as they were, a Fast run's notice kept by Add.
    t rerun.cjs "$U" $S/walk.mp4 $R/rerun   # ~150
    # Privacy pins on a phone (360x640, 390x844, 412x915; he and en): the export sheet's warning, gates and button in its footer and inside the screen, the editor's alert cards never pushing the video, panel or groups off it, the detection notices on the video and not over the timeline.
    t pins.cjs "$U" $S/walk.mp4 $R/pins   # ~100
    # The phone editor's tool sheet, the alert strip, part 3: the same at 360x560 with the reduced-detection notice (he and en).
    t sheet.cjs "$U" $S/speech_two.mp4 $R/sheetalerts3 alerts3   # ~170
    # The home screen's projects (no media): deleting asks in a bottom sheet that is whole at 360x640 and 390x844 (he, en), never under the bottom bar; the card fades out, "Project deleted" with Undo shows above the bar for 6 s; the records are deleted only then, on pagehide, or when another one is deleted, and a killed page finishes it on the next load; Undo restores in place; one tidy meta line by Intl; the grid and the list view; and the privacy rule (no picture for a project whose face blur never finished).
    t homedelete.cjs "$U" $R/homedelete   # ~180, estimated
    t homelist.cjs "$U" $R/homelist   # ~40, estimated
    # The home's picture of a project with face blur (privacy): stamped once the detection is done; an old picture with no stamp shows a placeholder; opening the project draws a new blurred one and stamps it.
    t homestamp.cjs "$U" $S/classroom.mp4 $R/homestamp   # ~30, estimated
    t desk.cjs "$U" $S/walk.mp4 $S/stress_cuts.mp4 $R/desk   # ~150, estimated: the computer layout
    ;;
  9) # about 830 s (with tasks.cjs ~425; 320 + smallfaces.cjs ~300, estimated; sheet.cjs as a whole took 1072 s on CI: its parts are in shards 9, 10, 7, 8 and 3)
    # The phone editor's tool sheet (the flag on), the snaps: the pinned stage and the three snaps at 390x844, 360x740, 360x640 and 412x915, in he and en; the box checks, the handle, a drag, the keyboard.
    t sheet.cjs "$U" $S/speech_two.mp4 $R/sheet snaps   # ~215 (shard 9 took 317 s of job time)
    # Small, distant faces (15 to 30 px in a 1080 x 1920 frame, made from the test-media clips) in Extended detection on the CPU path: at 100% at least 10 of the 12 are blurred (1 without the tiled fine pass), at 0% at least 8, no box of the run without tiles lost or moved, the tiles in the stats line; the default detection's boxes the same as recorded before the tiles (tests/smallfaces-normal.json).
    t smallfaces.cjs "$U" $S $R/smallfaces   # ~300 (estimated: 12 analyses on the CPU path)
    # Every background task shows in the strip under the video (the face detection's place): each kind with its own icon and its feature's color in one line, the real engine loading, detection, speech (held model) and background removal with their Cancel, several at once as +N, reduced motion.
    t tasks.cjs "$U" $S/walk.mp4 $S/speech_two.mp4 $S/classroom.mp4 $R/tasks   # ~425 (up to 510)
    ;;
  10) # about 580 s (shard 10 took 564 s of job time with all five screens; + reidwifi.cjs ~200 and phonefeedback.cjs ~200, estimated)
    # The phone editor's tool sheet, the alert strip, part 1: a failed voice change (and the reduced-detection notice) at 390x844 and 360x640, in he and en: one line each, between the timeline and the sheet at every snap, a tap opens one, and with the keyboard up the strip, the video's minimum, the 56 px of the sheet and the focused field.
    t sheet.cjs "$U" $S/speech_two.mp4 $R/sheetalerts alerts   # ~280
    # Grouping never blocks or delays the blur (stress_cuts): "Wi-Fi only" on mobile data detects without grouping, every blur there, the export open and no model fetched, the panel says "Grouping into people runs on Wi-Fi", and Wi-Fi coming groups by itself; Cancel while the faces are compared keeps them blurred and ungrouped, opens the export and is not retried.
    t reidwifi.cjs "$U" $R/reidwifi $S/stress_cuts.mp4   # ~200, estimated
    # The menus' shared controls: segments become chips when a name does not fit, a switch row is one switch, the watermark's number is transparency.
    t controls.cjs "$U" $S/walk.mp4 $R/controls   # ~20, estimated
    # The owner's phone feedback at 360x640 and 390x844, he and en: no quick-tools row on the home, the editor's top bar (back, undo and redo, a ⋮ menu, Export a filled pill), the label that the faces are not blurred yet (up to three lines), the guides' menu (closing it keeps the guides) and the export card's one-line texts, and no orphan row in any segmented control.
    t phonefeedback.cjs "$U1" $S/walk.mp4 $S/stress_cuts.mp4 $S/speech_en.mp4 $R/phonefeedback   # ~200, estimated
    # The label over the player while faces are searched for ("not blurred yet") fits the player box, at its top, with a toast, in a short box and in full screen (320/360/390 px, he/en, portrait and landscape, low-memory lock on and off, wide letters); synthetic video.
    t detectlabel.cjs "$U1" $R/detectlabel   # ~120, estimated
    ;;
  subs) # Whisper's model downloads from Hugging Face: its own job, only when subtitle code changes. The small one (whisper-base, 77 MB on the CPU) is forced: the phone path, and quick. The page is isolated here (threads), as on the site.
    t subs.cjs "http://localhost:4173/?backend=wasm&subsmodel=base" $S/speech_en.mp4 $R/subs   # 60
    # The same clip on one thread (as before the page was isolated): the two recognition times are in the log.
    t subs.cjs "http://localhost:4173/?backend=wasm&subsmodel=base&threads=1" $S/speech_en.mp4 $R/subs1
    # Hebrew with ivrit.ai's model (the app's), on the CPU: a clip of Hebrew speech made here by a text-to-speech
    # voice (edge-tts, Microsoft's he-IL voice; nothing of a person's), over the picture of walk.mp4. The model is 760 MB.
    # The test runs twice (the second time with the Hub blocked). If the voice service can't be reached the test is
    # skipped with a warning (it isn't the app's failure); speech_he.mp4 on the test-media branch would replace this.
    mkdir -p /tmp/he
    HE=$S/speech_he.mp4
    if [ ! -s "$HE" ]; then
      TEXT="שלום, קוראים לי אבי ואני גר בתל אביב. היום מזג האוויר יפה מאוד בישראל."
      HE=/tmp/he/speech_he.mp4
      # (Inside the if, a failed install takes the skip below instead of failing the shard under set -e.)
      if python3 -m venv /tmp/he/venv && /tmp/he/venv/bin/pip install --quiet edge-tts==7.3.1; then
        # (A try that fails can leave part of a file: each try starts without one.)
        for i in 1 2 3; do rm -f /tmp/he/he.mp3; /tmp/he/venv/bin/edge-tts --voice he-IL-AvriNeural --text "$TEXT" --write-media /tmp/he/he.mp3 && break || { rm -f /tmp/he/he.mp3; sleep 5; }; done
      fi
      # A voice file that ffmpeg can't read (cut off) is the voice service's failure too: skipped.
      if ! { [ -s /tmp/he/he.mp3 ] && ffmpeg -v error -y -stream_loop -1 -i $S/walk.mp4 -i /tmp/he/he.mp3 -map 0:v -map 1:a -shortest -c:v libx264 -pix_fmt yuv420p -c:a aac -ar 44100 -ac 2 $HE; }; then
        echo "::warning::edge-tts could not be installed or reached, or its voice file was unreadable: the Hebrew subtitles test (tests/subshe.cjs) was skipped"
        HE=
      fi
    fi
    if [ -n "$HE" ]; then
      t subshe.cjs "http://localhost:4173/?backend=wasm" $HE "תל אביב|ישראל" $R/subshe   # model download + two CPU runs, minutes
    fi
    ;;
  11) # about 12 min (measured locally, about 4 min a shape)
    # The computer layout's fit: no part overlaps another or leaves its cell, every warning is reachable, over window sizes and states.
    t deskfit.cjs "$U" $S/walk.mp4 $S/stress_cuts.mp4 $R/deskfit-tall tall
    t deskfit.cjs "$U" $S/walk.mp4 $S/stress_cuts.mp4 $R/deskfit-wide wide
    t deskfit.cjs "$U" $S/walk.mp4 $S/stress_cuts.mp4 $R/deskfit-square square
    ;;
  *) echo "unknown shard: $1" >&2; exit 2 ;;
esac
