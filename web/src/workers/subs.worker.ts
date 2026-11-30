// Speech to text, on the device: Whisper (OpenAI, MIT; ONNX with word timings by onnx-community)
// through Transformers.js. Which model, processor and file kinds is decided by the page (see
// lib/speech.ts: a phone gets a small one); the model is downloaded once and kept by the browser,
// and the audio never leaves the device. The page ends this worker when the job is over or
// cancelled, and it watches the messages below: every phase says so, so nothing looks frozen.
import { ALL_FORMATS, AudioSampleSink, BlobSource, Input } from 'mediabunny'
import { pipeline, env } from '@huggingface/transformers'
import type { Word } from '../lib/subtitles'
import { isMemoryError } from '../lib/memerr'
import { Resampler } from '../lib/resample'
import { guardWords, norm, planWindow, QUIET, QUIET_DB } from '../lib/subguard'
import type { Dtype } from '../lib/speech'
// The runtime's own files, served by this site (not a CDN): the threads' workers start from the
// same file, the page's isolation (COEP) has nothing to allow, and it works offline once cached.
import ortWasmUrl from '../../node_modules/onnxruntime-web/dist/ort-wasm-simd-threaded.asyncify.wasm?url'
import ortMjsUrl from '../../node_modules/onnxruntime-web/dist/ort-wasm-simd-threaded.asyncify.mjs?url'

export type SubsRequest = {
  file: File; language: string | null; repo: string; revision: string | null; device: 'webgpu' | 'wasm'
  /** The file kinds of the encoder and the decoder. */
  encDtype: Dtype; dtype: Dtype
  /** WebAssembly threads (the page asks for more than one only when it is cross-origin isolated). */
  threads: number
}
/** Settings > Models: only load the model (its files come into the browser's cache), then let it go. */
export type PreloadRequest = { preload: true; repo: string; revision: string | null; device: 'webgpu' | 'wasm'; encDtype: Dtype; dtype: Dtype; threads: number }
export type SubsMessage =
  /** Preload only: the model's files are all in the browser. */
  | { type: 'preloaded' }
  /** Still working (no news): resets the page's watchdog for [from] (the sound's reading, or the model; default the model). */
  | { type: 'tick'; from?: 'audio' | 'model' }
  /** Reading the sound out of the video (it runs beside the model's download and load): how far (0..1; 1 = done); `only`: nothing else is going on, the model is ready and this is what is waited for. */
  | { type: 'audio'; progress: number; only?: boolean }
  /** Loading the model into memory (its files are here): no percent exists for this phase. */
  | { type: 'load' }
  | { type: 'download'; progress: number; loaded: number; total: number }
  /** [win]: the 30-second window being recognized (1-based) and how many there are about. */
  | { type: 'transcribe'; progress: number; win?: { i: number; n: number } }
  | { type: 'done'; words: Word[]; device: string; /** Milliseconds: loading the model (or finding it kept), and recognizing. */ ms: { load: number; recognize: number; /** Where recognition went: up to the first token (the audio's features and the encoder), the other tokens, what follows (the word timings), and the token count. */ first: number; decode: number; after: number; tokens: number } }
  | { type: 'error'; code: string; message: string }

const RATE = 16000
/** Whisper's decoder holds 448 tokens; the prompt (start, language, task) takes 3 of them. */
const MAX_NEW = 440
const post = (m: SubsMessage) => (self as unknown as Worker).postMessage(m)

self.onmessage = async (e: MessageEvent<SubsRequest | PreloadRequest>) => {
  try {
    if ('preload' in e.data) await preload(e.data)
    else await run(e.data)
  } catch (err) {
    post({ type: 'error', code: isMemoryError(err) ? 'memory' : offlineMiss(err) ? 'offline' : 'failed', message: String((err as Error)?.message ?? err) })
  }
}

/** Offline, and a file of the model is not in the browser: the model was never (fully) downloaded. */
function offlineMiss(err: unknown): boolean {
  return navigator.onLine === false && /could not locate file|not found locally|failed to fetch|network|load failed/i.test(String((err as Error)?.message ?? err))
}

/** The longest sound read (three hours of 16 kHz mono: about 690 MB). */
const MAX_SAMPLES = RATE * 3 * 3600

/** A buffer of [n] samples; when the device can't give it, an out-of-memory error that says how big it was. */
function alloc(n: number): Float32Array {
  try { return new Float32Array(n) } catch { throw new Error(`out of memory: no room for ${Math.round((n * 4) / 1e6)} MB of sound`) }
}

/** The sound is longer than [MAX_SAMPLES]. */
class TooLong extends Error {}

/** The sound, mono at 16 kHz (what Whisper takes). Written straight into one buffer sized from the file's length (no list of parts to join at the end: half the peak memory). */
async function audio16k(file: File, onProgress: (p: number) => void): Promise<Float32Array | null> {
  let seen = 0
  const input = new Input({ source: new BlobSource(file), formats: ALL_FORMATS })
  const track = await input.getPrimaryAudioTrack()
  if (!track || !(await track.canDecode())) return null
  // The length from the file's header (fast); without one the bar stays empty until the end.
  const dur = (await track.getDurationFromMetadata().catch(() => null)) ?? 0
  let lastP = 0
  // Sized from the header (a minute when it has none), grows by half when full, and stops at three hours.
  // (A header that says more than the cap fails at once, before anything is allocated or decoded.)
  if (dur * RATE > MAX_SAMPLES) throw new TooLong()
  let buf = alloc(Math.min(dur > 0 ? Math.ceil(dur * RATE) + RATE : RATE * 60, MAX_SAMPLES))
  let n = 0
  const append = (x: Float32Array) => {
    if (n + x.length > buf.length) {
      if (n + x.length > MAX_SAMPLES) throw new TooLong()
      const bigger = alloc(Math.min(Math.max(Math.ceil(buf.length * 1.5), n + x.length), MAX_SAMPLES)); bigger.set(buf.subarray(0, n)); buf = bigger
    }
    buf.set(x, n)
    n += x.length
  }
  // Mono, then a Kaiser-windowed-sinc low-pass down to 16 kHz (lib/resample.ts; the plain average of the samples in each step that this was
  // let the band above 8 kHz fold into the speech: about 15 dB against a reference resampler on full-band noise; now about 40 dB on speech-band noise, and -64 dB from 8.1 kHz).
  let rs: Resampler | null = null
  for await (const sample of new AudioSampleSink(track).samples()) {
    if (++seen % 50 === 0) post({ type: 'tick', from: 'audio' })
    if (dur > 0) {
      const now = Date.now()
      if (now - lastP > 150) { lastP = now; onProgress(Math.max(0, Math.min(0.99, sample.timestamp / dur))) }
    }
    const ch = sample.numberOfChannels, len = sample.numberOfFrames
    const mono = new Float32Array(len)
    const plane = new Float32Array(len)
    for (let c = 0; c < ch; c++) {
      sample.copyTo(plane, { planeIndex: c, format: 'f32-planar' })
      for (let i = 0; i < len; i++) mono[i] += plane[i] / ch
    }
    const rate = sample.sampleRate
    sample.close()
    if (!rs || rs.inRate !== rate) {
      if (rs) append(rs.end())
      rs = new Resampler(rate, RATE)
    }
    append(rs.push(mono))
  }
  if (rs) append(rs.end())
  return buf.subarray(0, n)
}

/** Where to cut the next window: the quietest 100 ms between 24 and 30 s after [from]. */
function cutPoint(x: Float32Array, from: number): number {
  const end = from + 30 * RATE
  if (end >= x.length) return x.length
  const w = RATE / 10
  let best = end, bestE = Infinity
  for (let s = from + 24 * RATE; s + w <= end; s += w / 2) {
    let e = 0
    for (let i = s; i < s + w; i++) e += x[i] * x[i]
    if (e < bestE) { bestE = e; best = s + w / 2 }
  }
  return Math.floor(best)
}

/** Quiet enough to skip: Whisper only makes up words for silence, and the device stays cooler. */
function silent(x: Float32Array, from: number, to: number): boolean {
  let e = 0
  for (let i = from; i < to; i++) e += x[i] * x[i]
  return e / Math.max(1, to - from) < 1e-8
}

const sleep = (ms: number) => new Promise<void>((r) => setTimeout(r, ms))

/**
 * Offline, a request to the Hub is answered "not found" on the spot (a 404 that never leaves the device): a file of the model that is
 * in the browser's cache is read from the cache and never asks (Transformers.js looks in the cache first, its Range "metadata"
 * requests included), while a file that isn't there (an optional one the repo doesn't have; or a model that was never downloaded)
 * is simply missing, instead of a request that fails or waits. (Turning `env.allowRemoteModels` off would do the same, but with
 * local models off too Transformers.js refuses to load anything at all.)
 */
const realFetch = env.fetch
function offlineFetch(input: any, init?: any) {
  const href = String(input?.url ?? input)
  if (navigator.onLine === false && href.startsWith(String(env.remoteHost))) return Promise.resolve(new Response(null, { status: 404, statusText: 'offline' }))
  return realFetch(input, init)
}

/**
 * Transformers.js's settings for a job: the runtime's own files, the threads, the pinned commit, and the network (see offlineFetch).
 */
function configure(revision: string | null, device: 'webgpu' | 'wasm', threads: number): any {
  env.allowLocalModels = false
  env.fetch = offlineFetch
  const wasm: any = (env.backends as any).onnx?.wasm
  if (wasm) {
    wasm.wasmPaths = { mjs: new URL(ortMjsUrl, self.location.href).href, wasm: new URL(ortWasmUrl, self.location.href).href }
    // Threads are for the CPU's path, and only in an isolated page (else the runtime would say it can't).
    wasm.numThreads = device === 'wasm' && self.crossOriginIsolated ? Math.max(1, threads) : 1
  }
  // Every request of the model (its metadata too) goes to the pinned commit: Transformers.js reads the
  // revision into the URL of some requests only, and its metadata requests ignore it, so the commit goes
  // into the path template itself (a fully cached model then needs no request to the Hub at all).
  env.remotePathTemplate = revision ? `{model}/resolve/${revision}/` : '{model}/resolve/{revision}/'
  return wasm
}

/** The same pipeline a job opens, so the files it reads are the files that come into the cache. */
function openAsr(repo: string, device: 'webgpu' | 'wasm', encDtype: Dtype, dtype: Dtype, progress_callback: (p: any) => void) {
  return pipeline('automatic-speech-recognition', repo, {
    device,
    // `model` too: Transformers.js 4.3.2's file listing for the download total (get_model_files -> selectDtype)
    // looks the encoder's dtype up by its session key `model`, not `encoder_model` (a bug of the library), and
    // without it falls back to the device's default (wasm: q8, encoder_model_quantized.onnx). That file is
    // never loaded and may not exist (ivrit.ai's repo has only q4): one uncacheable request to the Hub per load.
    // The sessions themselves read `encoder_model` and ignore `model`.
    dtype: { model: encDtype, encoder_model: encDtype, decoder_model_merged: dtype },
    progress_callback,
  })
}

/** Settings > Models: load the model once (downloading and caching what it needs), report the download, release it. */
async function preload({ repo, revision, device, encDtype, dtype, threads }: PreloadRequest) {
  configure(revision, device, threads)
  post({ type: 'load' })
  let lastPost = 0
  const asr: any = await openAsr(repo, device, encDtype, dtype, (p: any) => {
    const now = Date.now()
    if (p.status === 'progress_total') { lastPost = now; post({ type: 'download', progress: p.progress / 100, loaded: p.loaded, total: p.total }) }
    else if (now - lastPost > 500) { lastPost = now; post({ type: 'tick' }) }
  })
  await Promise.race([asr.dispose?.(), sleep(1000)]).catch(() => {})
  post({ type: 'preloaded' })
}

/** The model kept from the last job (the page keeps this worker for a while): the next job with the same model skips loading it. */
let loaded: { key: string; asr: any } | null = null

async function run({ file, language, repo, revision, device, encDtype, dtype, threads }: SubsRequest) {
  // The sound is read at once and beside the model's download and load (before: first, alone, with
  // the model not even asked for yet, so a long video sat at 0% for as long as its sound took).
  let failed = false
  let audioDone = false
  let audioP = 0
  post({ type: 'audio', progress: 0 })
  // A failure of the sound is said at once (not when the model has loaded): the page ends this worker on it.
  const audioJob = audio16k(file, (progress) => { audioP = progress; if (!failed) post({ type: 'audio', progress }) }).then((x) => {
    audioDone = true
    if (!failed) post({ type: 'audio', progress: 1 })
    if ((!x || x.length < RATE / 2) && !failed) { failed = true; post({ type: 'error', code: 'no-audio', message: 'no sound' }) }
    return x
  }, (err) => {
    audioDone = true
    if (!failed) { failed = true; post({ type: 'error', code: err instanceof TooLong ? 'too-long' : isMemoryError(err) ? 'memory' : 'audio', message: String((err as Error)?.message ?? err) }) }
    return null
  })

  const wasm = configure(revision, device, threads)
  const key = `${repo}|${revision ?? ''}|${device}|${encDtype}|${dtype}|${wasm?.numThreads}`
  // Phase: loading (or starting to download). The files' bytes come as 'download'; when they are all
  // here the sessions are created, which has no percent: 'load' says so.
  post({ type: 'load' })
  if (wasm && loaded?.key !== key) {
    // A phone that can't start the threads says so early (the page then tries again with one).
    // Transformers.js loads the runtime's wasm (from its cache) before the runtime starts this timer,
    // so the timeout measures only the threads' start, not a download. One thread: no timeout.
    wasm.initTimeout = wasm.numThreads > 1 ? 20000 : 0
  }
  const t0 = performance.now()
  let loading = true
  let news = 0
  let lastPost = 0
  let loadTimer = 0
  let asr: any = loaded?.key === key ? loaded.asr : null
  if (!asr && loaded) { const old = loaded.asr; loaded = null; await Promise.race([old.dispose?.(), sleep(1000)]).catch(() => {}) }
  if (!asr) try { asr = await openAsr(repo, device, encDtype, dtype, (p: any) => {
      const now = Date.now()
      if (p.status === 'progress_total') {
        const n = ++news
        if (p.total > 0 && p.loaded >= p.total) {
          // All of what is known so far is here: if no other file starts soon, it is the loading.
          // (The page itself moves to its loading phase at once, from loaded >= total.)
          clearTimeout(loadTimer)
          loadTimer = setTimeout(() => { if (n === news && !loading) { loading = true; post({ type: 'load' }) } }, 1500) as unknown as number
        }
        loading = false
        // One message per update: it is also the sign of life, so no extra tick goes with it.
        lastPost = now
        post({ type: 'download', progress: p.progress / 100, loaded: p.loaded, total: p.total })
      } else if (now - lastPost > 500) {
        lastPost = now
        post({ type: 'tick' })
      }
    }) } catch (e) {
    clearTimeout(loadTimer)
    // Threads that would not start (not a download that failed): the page tries once more with one.
    const message = String((e as Error)?.message ?? e)
    if (isMemoryError(e)) return post({ type: 'error', code: 'memory', message })
    if (offlineMiss(e)) return post({ type: 'error', code: 'offline', message })
    if ((wasm?.numThreads ?? 1) > 1 && !/could not locate file|failed to fetch|network|load failed|https?:\/\/|\b(40\d|50\d)\b/i.test(message)) {
      return post({ type: 'error', code: 'threads', message })
    }
    throw e
  }
  // Loaded: a "loading" still pending from the last download message must not come after the recognition starts.
  clearTimeout(loadTimer)
  loading = true
  // The sound may still be being read: the wait is its own phase, with its own bar. Only its own progress
  // keeps the page's watchdog quiet for it (a hung decode is not hidden by anything else).
  if (!audioDone) post({ type: 'audio', progress: audioP, only: true })
  const x = await audioJob
  if (!x || x.length < RATE / 2) return

  try {
    const words: Word[] = []
    const t1 = performance.now()
    const stat = { first: 0, decode: 0, after: 0, tokens: 0 }
    // Timestamp tokens say how far into the window the speech has got: the progress between windows.
    const gc = asr.model?.generation_config
    const tsBegin: number = (typeof gc?.no_timestamps_token_id === 'number' ? gc.no_timestamps_token_id : 50363) + 1
    const windows = Math.max(1, Math.ceil(x.length / (30 * RATE)))
    let win = { i: 1, n: windows }
    post({ type: 'transcribe', progress: 0, win })
    // The bar only moves forward (a restarted window would take it back a little).
    let shown = 0
    const progress = (v: number) => { shown = Math.max(shown, v); post({ type: 'transcribe', progress: shown, win }) }
    // Restarts at a loop's start in a row (at most 3), and whether this window began at a restart.
    let loopRestarts = 0, fromRestart = false
    for (let from = 0; from < x.length;) {
      const to = cutPoint(x, from)
      win = { i: Math.min(windows, Math.floor(from / (30 * RATE)) + 1), n: windows }
      progress(shown)
      const winSec = (to - from) / RATE
      const base = from / x.length, span = (to - from) / x.length
      if (!silent(x, from, to)) {
        let at = 0, sent = 0, tokens = 0
        // The retry's tokens are not counted in the stats (they are not the window's own).
        let counting = true
        let tFirst = 0, tLast = 0
        const tStart = performance.now()
        // One token at a time through here: a sign of life, and (from the timestamps) how far it is.
        const streamer = {
          put(v: bigint[][]) {
            tokens++
            if (counting) stat.tokens++
            if (counting) {
              if (tokens === 1) tFirst = performance.now()
              tLast = performance.now()
            }
            const row = v?.[0]
            const tok = Number(row?.[row.length - 1])
            if (tok >= tsBegin) at = Math.min(winSec, (tok - tsBegin) * 0.02)
            const now = Date.now()
            if (now - sent > 200) {
              sent = now
              progress(Math.min(0.99, base + span * (at / winSec)))
            }
          },
          end() {},
        }
        // The encoder is one long call with no messages: say so first, so the page's watchdog counts from here.
        post({ type: 'tick' })
        const decode = (extra: Record<string, unknown>) => asr(x.subarray(from, to), {
          return_timestamps: 'word',
          task: 'transcribe',
          ...(language ? { language } : {}),
          streamer,
          // Always set: it keeps the library from re-running the window in a loop when the model
          // makes no progress (the cause of a hot phone stuck at 0%), and caps a runaway output.
          // The whole budget (a 3-token prompt, at most 448): Hebrew, Arabic and Persian need many
          // tokens a second in fast speech, and a smaller cap cuts the end of the window off.
          max_new_tokens: MAX_NEW,
          ...extra,
        })
        const wordsOf = (o: any): { timestamp: [number | null, number | null]; text: string }[] => (o.chunks ?? []).filter((c: { timestamp: [number | null, number | null] }) => c.timestamp[0] != null)
        const asWords = (cs: { timestamp: [number | null, number | null]; text: string }[]): Word[] => cs.map((c) => ({ start: c.timestamp[0] as number, end: c.timestamp[1] ?? (c.timestamp[0] as number) + 0.3, text: c.text }))
        // Quiet: the mean square of the sound under the words is under the floor, and 25 dB under the window's loud frames (the 90th percentile of its 100 ms frames).
        let quietUnder = -1
        const quiet = (a: number, b: number) => {
          if (quietUnder < 0) {
            const fr: number[] = []
            for (let s = from; s + RATE / 10 <= to; s += RATE / 10) { let e = 0; for (let k = s; k < s + RATE / 10; k++) e += x[k] * x[k]; fr.push(e / (RATE / 10)) }
            fr.sort((u, v) => u - v)
            quietUnder = Math.max(QUIET, (fr[Math.floor(fr.length * 0.9)] ?? 0) * Math.pow(10, -QUIET_DB / 10))
          }
          const i = from + Math.max(0, Math.floor(a * RATE)), j = Math.min(to, from + Math.max(Math.floor(b * RATE), Math.floor(a * RATE) + RATE / 10))
          let e = 0
          for (let k = i; k < j; k++) e += x[k] * x[k]
          return e / Math.max(1, j - i) < quietUnder
        }
        const isCapped = (n: number, cs: unknown[]) => n >= MAX_NEW - 2 && cs.length > 1
        let chunks = wordsOf(await decode({}))
        const tEnd1 = performance.now()
        let capped = isCapped(tokens, chunks)
        let plan = planWindow(asWords(chunks), winSec, { capped, isQuiet: quiet }, loopRestarts)
        // A window that is a loop (a word or a phrase said over and over, proven by the cap, the sound or the timing: what Whisper does where it is unsure): once more with a
        // gentle penalty on repeats (the recognizer's own remedy, as whisper.cpp's fallback), and the second is taken only if it is itself fine and keeps at least as many words
        // (lib/subguard.ts). No no-repeat n-gram rule: Hebrew takes about 3 tokens a word, and it garbles real speech. A window that is only too fast is not decoded again (it can not win).
        if (plan.verdict === 'loop') {
          try {
            tokens = 0
            counting = false
            const second = wordsOf(await decode({ repetition_penalty: 1.1 }))
            const cap2 = isCapped(tokens, second)
            const plan2 = planWindow(asWords(second), winSec, { capped: cap2, isQuiet: quiet }, loopRestarts)
            if (plan2.verdict === 'ok' && guardWords(asWords(second), winSec, { capped: cap2, isQuiet: quiet }).words.length >= guardWords(asWords(chunks), winSec, { capped, isQuiet: quiet }).words.length) { chunks = second; plan = plan2; capped = cap2 }
          } catch { /* the first decode stands */ }
        }
        if (tFirst) { stat.first += tFirst - tStart; stat.decode += tLast - tFirst; stat.after += tEnd1 - tLast } else stat.first += tEnd1 - tStart
        const offset = from / RATE
        const kept = plan.keep.slice()
        // A window that starts where the last one was cut: its first word may be the last one kept (the restart begins a little before the cut).
        if (fromRestart && words.length > 0 && kept.length > 0) {
          const prev = words[words.length - 1]
          if (norm(kept[0].text) === norm(prev.text) && offset + kept[0].start < prev.end + 0.3) kept.shift()
        }
        for (const w of kept) {
          words.push({ start: offset + w.start, end: offset + w.end, text: w.text })
        }
        if (plan.restartAt !== null) {
          // The next window starts there (the cut-off word, or where the loop began), which is recognized again in full.
          const next = from + Math.floor(plan.restartAt * RATE)
          if (next > from && next < to) {
            if (plan.atLoop) loopRestarts++
            fromRestart = true
            from = next
            progress(Math.min(1, from / x.length))
            continue
          }
        }
      }
      loopRestarts = 0
      fromRestart = false
      from = to
      progress(Math.min(1, from / x.length))
    }
    // The page keeps this worker (and so the model) for a few minutes, or ends it: either way it frees the memory.
    loaded = { key, asr }
    post({ type: 'done', words, device: `${device}/${encDtype}+${dtype}/${wasm?.numThreads ?? 1}t`, ms: { load: Math.round(t1 - t0), recognize: Math.round(performance.now() - t1), first: Math.round(stat.first), decode: Math.round(stat.decode), after: Math.round(stat.after), tokens: stat.tokens } })
  } catch (e) {
    loaded = null
    await Promise.race([asr.dispose?.(), sleep(1000)]).catch(() => {})
    throw e
  }
}
