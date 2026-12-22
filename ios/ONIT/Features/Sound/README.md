# Sound (ניקוי / קול / אפקטים)

The Sound group of the editor: cleanup, voice change, sound effects, the sound of the bleeps, and the sound-only
export. Everything audible goes through `AudioPlan` (`ios/ONIT/Render/AudioPlan.swift`), so the preview is the export.

## How it works

`AudioPlan.make(edit:timeMap:)` builds a `SoundJob` from `edit.sound` and `FeatureBridge.bleepSpans/bleepTone`.
When anything is on, `SoundRenderer` renders the processed sound OFFLINE (decode with AVAssetReader -> Float PCM ->
the chain below -> 16-bit WAV in `Caches/ONITSound/<source>-<hash>.wav`), in SOURCE time with the source's own length,
cached by a hash of everything that shapes it. `AudioPlan.prepare(source:forExport:)` (an export throws unless the processed file is ready; the preview may get the silent fallback) returns a composition: the source's picture
plus that file as the ONLY audio track; the Cut feature's time map applies to it unchanged. The preview and the export
both call it. While the file is made the status strip shows "מעבד את הקול…" with Cancel.

Chain (`SoundPipeline`): mono mix -> cleanup (if on) -> voice change + bleeps -> effects mixed in. Effects only (no
cleanup, voice or bleeps): the source's channels are kept. A moved or re-gained effect re-runs only the last step (the
renderer keeps the last result before the effects in memory).

## Privacy (fail closed)

`replacesOriginal` = voice change or bleeps. Then the original sound is never played or exported:
- while the file is made, `prepare` returns the picture with NO audio track; if the render failed it throws (the
  preview pauses with a notice, the export fails with no file);
- `SoundFeature.exportBlockers` blocks the export (video and sound-only) until the file exists, with "try again";
- inside a bleep the original samples are discarded (gain 0 on the speech, replaced by the beep or silence); only the
  8 ms fades outside the padded span cross-fade;
- when the processed sound cannot be had (the render failed, the file is unreadable) the editor's player gets the picture with NO audio
  (`AudioPlan.silentFallback`, `RenderPipeline.prepareSilentOrEmpty`) and stays muted while the plan replaces the original and the file
  is not ready; a failed render is forgotten when the edit changes (undo / redo included) and on "try again";
- every decoder (this one, the 16 kHz one for the words, Cut's silence envelope) places samples by presentation time
  (`SoundDecode.silencePadding`), so the bleeps land on their words;
- an effect id this version does not have (a project from a newer one) is skipped like a deleted imported sound;
- a voice id this version does not know loads as "no sound" (mute);
- the sound-only export runs `AudioPlan.prepare` too and the metadata check of the video export.

## Ported from

| iOS | Web | Android |
|---|---|---|
| `SoundVoice.swift` (WSOLA stretch + resampling pitch shift, ring modulation, bleeps with 1 kHz beep, fades, padding, level) | `lib/voice.ts` | `audio/VoiceDsp.kt`, `BleepLevel.kt` |
| `SoundCleanup.swift` (Wiener denoiser, FFT, voice EQ, compressor, limiter, BS.1770 loudness) | `lib/cleanup.ts` | `audio/Denoiser.kt`, `VoiceEnhancer.kt`, `Loudness.kt` |
| `SoundLibrary.swift` (51 sounds, groups, mixInto with its soft limit, my sounds up to 20 s) | `lib/sfx.ts`, `sfx-list.ts` | `audio/Sfx.kt` |
| `SoundPanel.swift` (three tabs) | `ui/EditorTabs.tsx` (`CleanupCard`, `SoundTab`) | `ui/VoicePanel.kt` |
| `SoundOnlyExport.swift` | `ui/ExportSheet.tsx` (MP3) | `audio/Mp3Plan.kt` |

Same algorithm, same constants (`shared/audio/bleep.json` values are asserted against `web/src/gen/bleep.ts`), arrays in
Float and arithmetic in Double as the web's Float32Array. The test fixtures (`ONITTests/Fixtures/sound_cases.json`)
come from the web code: `node --experimental-transform-types --no-warnings ios/scripts/make_fixtures_sound.mjs`.
NOT `AVAudioUnitTimePitch`: the voice change is the web's own WSOLA.

## Not done / differences

- **Sound-only is .m4a (AAC), not MP3**: iOS has no MP3 encoder. The sheet says so ("סאונד בלבד (M4A)").
- **The sound effects are bundled as AAC** (`ios/ONIT/Resources/sfx/*.m4a`, made from the Android Ogg files by
  `ios/scripts/make_sfx_m4a.sh`, the web's recipe): AVFoundation cannot decode Ogg Vorbis, and a Vorbis decoder is not worth
  writing. Rerun the script when the Android sounds change.
- `resample.ts` is not ported: it is the subtitles' 16 kHz resampler (Subtitles), the Sound chain runs at the source's rate.
- `silence.ts` (finding pauses) belongs to Cut, not Sound.
- No ducking: the reference has none (only each effect's volume, 0 to 200%).
- Only the first audio track of the source is processed (the others are dropped from the output).
- The whole sound is held in memory while it is processed (4 bytes a sample: about 35 MB a minute at 48 kHz stereo).
- "Loudness for social media" shows the gain measured by the render (the web and Android show it the same way).
