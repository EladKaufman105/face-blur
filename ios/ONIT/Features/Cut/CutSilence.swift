// Pauses in speech from the sound's level, and filler sounds from the words: a port of web/src/lib/silence.ts (the Android
// app's SilenceFinder). The thresholds, the minimum lengths and the padding are the web's.
import Foundation
import AVFoundation

enum CutSilence {
    static let step = 0.02
    /// Kept at each side of a cut pause: a breath, so the cut doesn't sound chopped.
    static let keep = 0.14

    /// The 20 ms level envelope in dB of mono samples at `rate` (the web's `db`).
    static func envelope(_ x: [Float], rate: Double) -> [Float] {
        let st = max(1, Int((rate * step).rounded()))
        let n = x.count / st
        var db = [Float](repeating: 0, count: max(0, n))
        for i in 0..<n {
            var s = 0.0
            for j in (i * st)..<((i + 1) * st) {
                let v = Double(x[j])
                s += v * v
            }
            db[i] = Float(10 * log10(max(s / Double(st), 1e-10)))
        }
        return db
    }

    /// Stretches to cut (seconds): quiet runs longer than `minPause`, less `keep` at each end, never over a spoken `words` stretch.
    /// `db`: the 20 ms envelope.
    static func find(db: [Float], minPause: Double, words: [TimeSpan]) -> [TimeSpan] {
        let n = db.count
        if n < 10 { return [] }
        let sorted = db.sorted()
        let floorDb = Double(sorted[Int((Double(n) * 0.1).rounded(.down))])
        let speech = Double(sorted[min(n - 1, Int((Double(n) * 0.9).rounded(.down)))])
        let thr = min(max(floorDb + 6, floorDb + (speech - floorDb) * 0.35), speech - 6)
        // Smoothed a little so a click doesn't split a pause.
        var quiet = [Bool](repeating: false, count: n)
        for i in 0..<n {
            var q = 0, t = 0
            for k in max(0, i - 1)...min(n - 1, i + 1) {
                t += 1
                if Double(db[k]) < thr { q += 1 }
            }
            quiet[i] = q * 2 > t
        }
        var out: [TimeSpan] = []
        var i = 0
        while i < n {
            if !quiet[i] { i += 1; continue }
            var j = i
            while j < n && quiet[j] { j += 1 }
            let a = Double(i) * step, b = Double(j) * step
            if b - a >= minPause - 1e-9 {
                let ca = i == 0 ? 0 : a + keep
                let cb = j >= n ? b : b - keep
                if cb - ca >= 0.12 { out.append(TimeSpan(start: ca, end: cb)) }
            }
            i = j
        }
        return subtract(out, words)
    }

    /// `ranges` with the `words`' stretches taken out (a word is never cut by a pause).
    static func subtract(_ ranges: [TimeSpan], _ words: [TimeSpan]) -> [TimeSpan] {
        if words.isEmpty { return ranges }
        let ws = words.filter { $0.end > $0.start }.sorted { $0.start < $1.start }
        var out: [TimeSpan] = []
        for r in ranges {
            var pieces: [TimeSpan] = [r]
            for w in ws {
                if w.start >= r.end { break }
                if w.end <= r.start { continue }
                var next: [TimeSpan] = []
                for p in pieces {
                    if w.end <= p.start || w.start >= p.end {
                        next.append(p)
                    } else {
                        let left = TimeSpan(start: p.start, end: w.start - 0.06)
                        let right = TimeSpan(start: w.end + 0.06, end: p.end)
                        for x in [left, right] where x.end - x.start >= 0.2 { next.append(x) }
                    }
                }
                pieces = next
            }
            out.append(contentsOf: pieces)
        }
        return out
    }

    // MARK: Filler words

    static let fillers: Set<String> = [
        "אה", "אהה", "אההה", "אמ", "אממ", "אמממ", "אממממ", "אהם", "אהמ", "המ", "הממ", "הממם", "אמם", "אהממ",
        "um", "umm", "uh", "uhh", "uhm", "erm", "er", "hmm", "hm", "mm", "mmm", "ah", "eh",
        "اه", "امم", "اممم", "ااا",
    ]

    /// Whether `word` (punctuation and vowel marks aside) is a filler sound.
    static func isFiller(_ word: String) -> Bool {
        var w = ""
        for u in word.lowercased().unicodeScalars {
            if u.value >= 0x591 && u.value <= 0x5C7 { continue }   // the web's '֑'...'ׇ'
            switch u.properties.generalCategory {
            case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter:
                w.unicodeScalars.append(u)
            default:
                break
            }
        }
        return fillers.contains(w)
    }

    /// A spoken word's stretch: a word without a length gets the app's 80 ms (web `wordSpan`).
    static func wordSpan(_ w: SpokenWord) -> TimeSpan {
        TimeSpan(start: w.start, end: max(w.end, w.start + 0.08))
    }

    /// The stretches of the filler words among `words`.
    static func fillerSpans(_ words: [SpokenWord]) -> [TimeSpan] {
        words.filter { isFiller($0.text) }.map { wordSpan($0) }
    }
}

enum CutSilenceError: Error {
    case noSound
    case cancelled
    case failed(String)
}

/// Reads the sound of a video as a 20 ms level envelope (mono, 16 kHz, streamed: the sound is never held whole).
enum CutAudioLevel {
    static func envelope(url: URL, progress: @escaping (Double) -> Void, isCancelled: @escaping () -> Bool) throws -> [Float] {
        let asset = AVURLAsset(url: url)
        guard let track = asset.tracks(withMediaType: .audio).first else { throw CutSilenceError.noSound }
        let reader: AVAssetReader
        do { reader = try AVAssetReader(asset: asset) } catch { throw CutSilenceError.failed("\(error)") }
        let rate = 16000.0
        let settings: [String: Any] = [
            AVFormatIDKey: kAudioFormatLinearPCM,
            AVSampleRateKey: rate,
            AVNumberOfChannelsKey: 1,
            AVLinearPCMBitDepthKey: 32,
            AVLinearPCMIsFloatKey: true,
            AVLinearPCMIsBigEndianKey: false,
            AVLinearPCMIsNonInterleaved: false,
        ]
        let output = AVAssetReaderTrackOutput(track: track, outputSettings: settings)
        guard reader.canAdd(output) else { throw CutSilenceError.failed("cannot read the sound") }
        reader.add(output)
        guard reader.startReading() else { throw CutSilenceError.failed(reader.error.map { "\($0)" } ?? "cannot start reading") }
        let st = max(1, Int((rate * CutSilence.step).rounded()))
        let total = max(0.001, CMTimeGetSeconds(asset.duration))
        var db: [Float] = []
        var acc = 0.0
        var inStep = 0
        /// Samples placed so far (silence included).
        var fed = 0
        var done = false
        while !done {
            if isCancelled() {
                reader.cancelReading()
                throw CutSilenceError.cancelled
            }
            autoreleasepool {
                guard let sb = output.copyNextSampleBuffer() else { done = true; return }
                guard let block = CMSampleBufferGetDataBuffer(sb) else { return }
                let length = CMBlockBufferGetDataLength(block)
                var data = [UInt8](repeating: 0, count: length)
                if CMBlockBufferCopyDataBytes(block, atOffset: 0, dataLength: length, destination: &data) != kCMBlockBufferNoErr { return }
                // Source time base (as the processed sound and the words' times): audio that starts after 0 or
                // after a gap is preceded by silence, so a pause is found where it really is.
                var pad = SoundDecode.silencePadding(pts: CMTimeGetSeconds(CMSampleBufferGetPresentationTimeStamp(sb)),
                                                     rate: rate, have: fed)
                while pad > 0 {
                    acc += 0
                    inStep += 1
                    fed += 1
                    pad -= 1
                    if inStep == st {
                        db.append(Float(10 * log10(max(acc / Double(st), 1e-10))))
                        acc = 0
                        inStep = 0
                    }
                }
                data.withUnsafeBytes { raw in
                    let f = raw.bindMemory(to: Float.self)
                    for k in 0..<(length / 4) {
                        let v = Double(f[k])
                        acc += v * v
                        inStep += 1
                        fed += 1
                        if inStep == st {
                            db.append(Float(10 * log10(max(acc / Double(st), 1e-10))))
                            acc = 0
                            inStep = 0
                        }
                    }
                }
                progress(min(0.99, Double(db.count) * CutSilence.step / total))
            }
        }
        if reader.status == .failed { throw CutSilenceError.failed(reader.error.map { "\($0)" } ?? "reading failed") }
        if db.isEmpty { throw CutSilenceError.noSound }
        return db
    }
}
