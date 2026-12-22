// The speech recognizer: whisper.cpp v1.9.5 (the same version as Android, ci/fetch-whisper.sh) with the SAME ggml models
// and decoding parameters as Android's whisper_jni.cpp:
//   - beam search, beam size 3 (greedy only if asked), no_context, language forced ("he", "ar", "en", "fa") or "auto",
//     detect_language off, translate off, no printing;
//   - max_len = 1 with token timestamps and split_on_word: one segment per word, each with its own time;
//   - token-level DTW times (cross-attention alignment) when the model's header dims match an alignment-heads preset
//     (flash attention off then; on otherwise); if the DTW init fails the model loads without it.
// Metal (the GPU) is used on a device and not in the simulator, and not in the background (SubsRecognizerSwitch).
//
// The C API is imported with `import whisper` (the XCFramework `ios/vendor/whisper.xcframework`, built by
// ios/scripts/fetch-whisper.sh). When the framework is not there the code below is left out and `SubsRecognizerFactory`
// says so: the rest of the app (and every test of the pure logic) still builds.
import Foundation

enum SubsRecognizerError: Error {
    case engineMissing
    case modelLoadFailed
    case outOfMemory
    case failed(Int)
}

/// One Whisper model loaded, ready to transcribe windows of 16 kHz mono samples. Not thread-safe: one call at a time.
protocol SubsRecognizer: AnyObject {
    /// Token-level DTW times are on for this model.
    var hasDtw: Bool { get }
    /// The words of one window (ms relative to the window, noise left out) and the language heard.
    /// `progress` gets 0...100 per 30 s window; `cancelled` is asked between steps: true stops the call (CancellationError).
    func transcribe(samples: [Float], lang: String, threads: Int, beam: Int, progress: @escaping (Int) -> Void,
                    cancelled: @escaping () -> Bool) throws -> SubsWindowResult
}

enum SubsRecognizerFactory {
    /// Loads the model file. Throws `engineMissing` when the app was built without the whisper framework.
    static func make(modelPath: String, gpu: Bool = true) throws -> SubsRecognizer {
        #if canImport(whisper)
        return try SubsWhisperRecognizer(modelPath: modelPath, gpu: gpu)
        #else
        throw SubsRecognizerError.engineMissing
        #endif
    }

    static var isAvailable: Bool {
        #if canImport(whisper)
        return true
        #else
        return false
        #endif
    }
}

/// The recognizer of one run, on the GPU or the CPU. iOS gives an app in the background no GPU, and whisper.cpp's Metal
/// backend only logs a command that failed there (the words read back could be anything), so a chunk that ran on the GPU
/// while the app was in the background is thrown away, whatever it returned, and made again on a CPU recognizer, which
/// the rest of the run keeps. Used by one thread.
final class SubsRecognizerSwitch {
    private let app: AppFront
    private let make: (_ gpu: Bool) throws -> SubsRecognizer
    private var current: SubsRecognizer?
    private(set) var usesGPU = false

    init(app: AppFront = .shared, make: @escaping (_ gpu: Bool) throws -> SubsRecognizer) {
        self.app = app
        self.make = make
    }

    private func load(gpu: Bool) throws -> SubsRecognizer {
        // The one before is let go first: two models do not have to fit in memory together.
        current = nil
        let r = try make(gpu)
        current = r
        usesGPU = gpu
        return r
    }

    /// One chunk. `body` gets the recognizer and `stale`: true once this attempt cannot be trusted (stop it). `isActive`
    /// false: the run was stopped, nothing is made again.
    func chunk<R>(isActive: () -> Bool, _ body: (SubsRecognizer, _ stale: @escaping () -> Bool) throws -> R) throws -> R {
        if usesGPU && app.inBackground { current = nil }
        if current == nil && app.inBackground { _ = try load(gpu: false) }
        if let r = current, !usesGPU { return try body(r, { false }) }
        if let out = try onGPU(body) { return out }
        // Nothing holds the GPU recognizer any more: it is freed before the CPU one is loaded.
        current = nil
        if !isActive() { throw CancellationError() }
        return try body(load(gpu: false), { false })
    }

    /// One attempt on the GPU (the model's load included). nil: the app was in the background meanwhile, so whatever it
    /// returned or threw is thrown away.
    private func onGPU<R>(_ body: (SubsRecognizer, _ stale: @escaping () -> Bool) throws -> R) throws -> R? {
        let mark = app.mark()
        let app = self.app
        do {
            let r = try current ?? load(gpu: true)
            let out = try body(r, { app.wasInBackground(since: mark) })
            if !app.wasInBackground(since: mark) { return out }
        } catch {
            if !app.wasInBackground(since: mark) { throw error }
        }
        return nil
    }
}

/// Whisper's non-speech markers: [Music], (applause), ♪… (Android's WhisperWords.isNoise)
enum SubsWhisperWords {
    static func isNoise(_ t: String) -> Bool {
        (t.hasPrefix("[") && t.hasSuffix("]")) || (t.hasPrefix("(") && t.hasSuffix(")")) || !t.unicodeScalars.contains { $0.subsIsLetter || $0.subsIsNumber }
    }
}

/// The DTW alignment-heads preset of a model file, by the dims in its ggml header (not by its file name): the code of
/// whisper.cpp's `whisper_alignment_heads_preset` as a name; nil when they match none of the presets. The header is
/// magic, n_vocab, n_audio_ctx, n_audio_state, n_audio_head, n_audio_layer, n_text_ctx, n_text_state, n_text_head,
/// n_text_layer, n_mels, ftype (Int32 each). A fine-tune (ivrit.ai's) has the dims of the model it came from.
enum SubsDtwPreset: String {
    case tinyEn, tiny, baseEn, base, smallEn, small, mediumEn, medium, largeV2, largeV3, largeV3Turbo

    static func of(header h: [Int32]) -> SubsDtwPreset? {
        guard h.count >= 12, UInt32(bitPattern: h[0]) == 0x67676d6c else { return nil }
        let vocab = h[1], state = h[3], aHead = h[4], aLayer = h[5], tState = h[7], tHead = h[8], tLayer = h[9], mels = h[10]
        if state != tState || aHead != tHead || tHead * 64 != state { return nil }
        let en = vocab == 51864, multi = vocab == 51865
        if state == 1280 && aLayer == 32 {
            if vocab == 51866 && mels == 128 { return tLayer == 4 ? .largeV3Turbo : (tLayer == 32 ? .largeV3 : nil) }
            if multi && mels == 80 && tLayer == 32 { return .largeV2 }
            return nil
        }
        if mels != 80 || aLayer != tLayer || !(en || multi) { return nil }
        if state == 384 && aLayer == 4 { return en ? .tinyEn : .tiny }
        if state == 512 && aLayer == 6 { return en ? .baseEn : .base }
        if state == 768 && aLayer == 12 { return en ? .smallEn : .small }
        if state == 1024 && aLayer == 24 { return en ? .mediumEn : .medium }
        return nil
    }

    static func of(path: String) -> SubsDtwPreset? {
        guard let f = FileHandle(forReadingAtPath: path) else { return nil }
        defer { try? f.close() }
        guard let d = try? f.read(upToCount: 48), d.count == 48 else { return nil }
        var h = [Int32](repeating: 0, count: 12)
        for i in 0..<12 {
            h[i] = d.withUnsafeBytes { $0.loadUnaligned(fromByteOffset: i * 4, as: Int32.self) }
        }
        return of(header: h)
    }
}

#if canImport(whisper)
import whisper

private final class SubsWhisperBox {
    let progress: (Int) -> Void
    let cancelled: () -> Bool
    init(progress: @escaping (Int) -> Void, cancelled: @escaping () -> Bool) {
        self.progress = progress
        self.cancelled = cancelled
    }
}

final class SubsWhisperRecognizer: SubsRecognizer {
    private var ctx: OpaquePointer?
    private(set) var hasDtw = false

    private static func cPreset(_ p: SubsDtwPreset) -> whisper_alignment_heads_preset {
        switch p {
        case .tinyEn: return WHISPER_AHEADS_TINY_EN
        case .tiny: return WHISPER_AHEADS_TINY
        case .baseEn: return WHISPER_AHEADS_BASE_EN
        case .base: return WHISPER_AHEADS_BASE
        case .smallEn: return WHISPER_AHEADS_SMALL_EN
        case .small: return WHISPER_AHEADS_SMALL
        case .mediumEn: return WHISPER_AHEADS_MEDIUM_EN
        case .medium: return WHISPER_AHEADS_MEDIUM
        case .largeV2: return WHISPER_AHEADS_LARGE_V2
        case .largeV3: return WHISPER_AHEADS_LARGE_V3
        case .largeV3Turbo: return WHISPER_AHEADS_LARGE_V3_TURBO
        }
    }

    init(modelPath: String, gpu: Bool) throws {
        var cp = whisper_context_default_params()
        #if targetEnvironment(simulator)
        cp.use_gpu = false
        #else
        cp.use_gpu = gpu
        #endif
        let preset = SubsDtwPreset.of(path: modelPath)
        // Token-level DTW times need flash attention off, which costs speed: used only when the model's dims match a
        // preset, else flash attention and the plain word times.
        if let p = preset {
            cp.flash_attn = false
            cp.dtw_token_timestamps = true
            cp.dtw_aheads_preset = SubsWhisperRecognizer.cPreset(p)
        } else {
            cp.flash_attn = true
            cp.dtw_token_timestamps = false
            cp.dtw_aheads_preset = WHISPER_AHEADS_NONE
        }
        var c = whisper_init_from_file_with_params(modelPath, cp)
        var dtw = preset != nil && c != nil
        if c == nil && preset != nil {
            // The model must load whatever DTW does: again without it, flash attention back on.
            cp.flash_attn = true
            cp.dtw_token_timestamps = false
            cp.dtw_aheads_preset = WHISPER_AHEADS_NONE
            c = whisper_init_from_file_with_params(modelPath, cp)
            dtw = false
        }
        if c == nil && cp.use_gpu {
            // A phone whose GPU can't run the model: the CPU.
            cp.use_gpu = false
            c = whisper_init_from_file_with_params(modelPath, cp)
            dtw = false
        }
        guard let loaded = c else { throw SubsRecognizerError.modelLoadFailed }
        ctx = loaded
        hasDtw = dtw
    }

    deinit {
        if let c = ctx { whisper_free(c) }
    }

    func transcribe(samples: [Float], lang: String, threads: Int, beam: Int, progress: @escaping (Int) -> Void,
                    cancelled: @escaping () -> Bool) throws -> SubsWindowResult {
        guard let c = ctx else { throw SubsRecognizerError.modelLoadFailed }
        var wp = whisper_full_default_params(beam > 1 ? WHISPER_SAMPLING_BEAM_SEARCH : WHISPER_SAMPLING_GREEDY)
        if beam > 1 { wp.beam_search.beam_size = Int32(beam) }
        wp.n_threads = Int32(threads)
        wp.detect_language = false
        wp.translate = false
        wp.print_progress = false
        wp.print_realtime = false
        wp.print_special = false
        wp.print_timestamps = false
        // Like whisper-cli: no repetition loops carried across windows.
        wp.no_context = true
        // One segment per word, each with its own time.
        wp.token_timestamps = true
        wp.max_len = 1
        wp.split_on_word = true
        let box = SubsWhisperBox(progress: progress, cancelled: cancelled)
        let boxPtr = Unmanaged.passUnretained(box).toOpaque()
        wp.progress_callback = { _, _, p, user in
            guard let user = user else { return }
            Unmanaged<SubsWhisperBox>.fromOpaque(user).takeUnretainedValue().progress(Int(p))
        }
        wp.progress_callback_user_data = boxPtr
        wp.encoder_begin_callback = { _, _, user in
            guard let user = user else { return true }
            return !Unmanaged<SubsWhisperBox>.fromOpaque(user).takeUnretainedValue().cancelled()
        }
        wp.encoder_begin_callback_user_data = boxPtr
        wp.abort_callback = { user in
            guard let user = user else { return false }
            return Unmanaged<SubsWhisperBox>.fromOpaque(user).takeUnretainedValue().cancelled()
        }
        wp.abort_callback_user_data = boxPtr
        let code: Int32 = lang.withCString { langPtr in
            wp.language = langPtr
            return samples.withUnsafeBufferPointer { buf in
                whisper_full(c, wp, buf.baseAddress, Int32(buf.count))
            }
        }
        withExtendedLifetime(box) {}
        if cancelled() { throw CancellationError() }
        if code != 0 { throw SubsRecognizerError.failed(Int(code)) }
        return collect(c, lang: lang)
    }

    private func collect(_ c: OpaquePointer, lang: String) -> SubsWindowResult {
        var words: [SubsRawWord] = []
        let n = Int(whisper_full_n_segments(c))
        for i in 0..<n {
            guard let tp = whisper_full_get_segment_text(c, Int32(i)) else { continue }
            let text = String(cString: tp).trimmingCharacters(in: .whitespacesAndNewlines)
            if text.isEmpty || SubsWhisperWords.isNoise(text) { continue }
            var dtw: SubsDtw.Word? = nil
            if hasDtw {
                let nt = Int(whisper_full_n_tokens(c, Int32(i)))
                var toks: [(String, Int)] = []
                for k in 0..<nt {
                    let d = whisper_full_get_token_data(c, Int32(i), Int32(k))
                    let t = whisper_full_get_token_text(c, Int32(i), Int32(k)).map { String(cString: $0) } ?? ""
                    toks.append((t, d.t_dtw >= 0 ? Int(d.t_dtw) * 10 : -1))
                }
                dtw = SubsDtw.word(toks)
            }
            var w = SubsRawWord(startMs: Int(whisper_full_get_segment_t0(c, Int32(i))) * 10,
                                endMs: Int(whisper_full_get_segment_t1(c, Int32(i))) * 10, text: text)
            if let d = dtw {
                w.dtwFirst = d.first
                w.dtwLast = d.last
                w.dtwComma = d.comma
            }
            words.append(w)
        }
        let id = whisper_full_lang_id(c)
        var language = lang
        if id >= 0, let s = whisper_lang_str(id) { language = String(cString: s) }
        return SubsWindowResult(words: words, language: language)
    }
}
#endif
