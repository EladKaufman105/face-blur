// What each export choice gives (Android pipeline/ExportOptions.kt, the same formulas and numbers; the web's
// lib/exportopts.ts): size, frame rate, video bitrate, estimated bytes, and the sentences said about them.
import Foundation

/// Android `ExportQuality`. The raw values are the template JSON's names in lower case (`TemplateQuality`).
enum ExportQuality: String, Codable, CaseIterable, Identifiable {
    case original, high, saver
    var id: String { rawValue }
}

/// What the estimates need to know about the source (Android `VideoInfo`).
struct ExportSourceInfo: Equatable {
    /// Display (upright) size.
    var width: Double
    var height: Double
    var durationMs: Int
    /// The container's total bits a second (the video's plus the sound's 128 kbit/s); 0: unknown.
    var bitrate: Int
    var fps: Double
    var isHevc: Bool
    var hasAudio: Bool = true
    var isHdr: Bool = false
}

/// One quality's result (Android `QualityEstimate`).
struct QualityEstimate: Equatable {
    var quality: ExportQuality
    var bitrate: Int
    var bytes: Int64
    var percentOfOriginal: Int
    var sameAsOriginal: Bool
}

/// Which sentence about the chosen quality is true for this video (Android `QualityCase`).
enum QualityCase: Equatable {
    case plain, scaled, otherCodec, unknown, floor
}

/// The short side the encoder really gave, when it is not the size asked for; 0: as asked.
func encoderResizedTo(askedW: Int, askedH: Int, gotW: Int, gotH: Int) -> Int {
    if gotW <= 0 || gotH <= 0 { return 0 }
    let got = min(gotW, gotH)
    return abs(got - min(askedW, askedH)) > 16 ? got : 0
}

struct ExportOptions: Equatable {
    /// Target short side in pixels; 0: as the source.
    var shortSide = 0
    /// Target frame rate; 0: as the source.
    var fps = 0
    var quality: ExportQuality = .original
    var codec: ExportCodec = .same
    var aspect: PictureAspect = .original

    static let audioBitrate = 128_000
    private static let sameRate = 0.97
    private static let minBitrate = 500_000
    private static let maxBitrate = 150_000_000

    init(shortSide: Int = 0, fps: Int = 0, quality: ExportQuality = .original, codec: ExportCodec = .same,
         aspect: PictureAspect = .original) {
        self.shortSide = shortSide
        self.fps = fps
        self.quality = quality
        self.codec = codec
        self.aspect = aspect
    }

    init(prefs: ExportPrefs, aspect: PictureAspect) {
        self.init(shortSide: prefs.resolution.shortSide, fps: prefs.fps, quality: prefs.quality, codec: prefs.codec,
                  aspect: aspect)
    }

    private static func even(_ v: Double) -> Int { max(2, Int((v / 2).rounded()) * 2) }

    /// Output size (display orientation), even dimensions.
    func outputSize(_ info: ExportSourceInfo) -> (w: Int, h: Int) {
        var cw = 1.0, ch = 1.0
        if aspect != .original && info.width > 0 && info.height > 0 {
            (cw, ch) = PictureGeometry.cropFraction(w: info.width, h: info.height, ratio: aspect.ratio)
        }
        let w = ExportOptions.even(info.width * cw), h = ExportOptions.even(info.height * ch)
        let short = min(w, h)
        if shortSide <= 0 || shortSide >= short || short <= 0 { return (w, h) }
        let s = Double(shortSide) / Double(short)
        return (ExportOptions.even(Double(w) * s), ExportOptions.even(Double(h) * s))
    }

    func outputFps(_ info: ExportSourceInfo) -> Double {
        fps <= 0 || Double(fps) >= info.fps - 0.5 ? info.fps : Double(fps)
    }

    /// Whether what is written is HEVC.
    func hevcOut(_ info: ExportSourceInfo) -> Bool {
        switch codec {
        case .hevc: return true
        case .h264: return false
        case .same: return info.isHevc
        }
    }

    /// HDR can only be kept in HEVC.
    func canKeepHdr(_ info: ExportSourceInfo) -> Bool {
        codec != .h264 && (codec == .hevc || info.isHevc)
    }

    func changesTheSource(_ info: ExportSourceInfo, durationMs: Int) -> Bool {
        let size = outputSize(info)
        return Double(min(size.w, size.h)) < min(info.width, info.height) - 1
            || outputFps(info) < info.fps - 0.5 || aspect != .original || durationMs < info.durationMs
            || hevcOut(info) != info.isHevc
    }

    /// Whether "as the original" is the source's own file in all but name.
    func comparesWithSource(_ info: ExportSourceInfo, durationMs: Int) -> Bool {
        let source = ExportOptions.sourceVideoBitrate(info)
        var original = self
        original.quality = .original
        return !changesTheSource(info, durationMs: durationMs) && source > 0
            && abs(Double(original.videoBitrate(info)) - source) <= source * (1 - ExportOptions.sameRate)
    }

    func qualityCase(_ info: ExportSourceInfo) -> QualityCase {
        let source = ExportOptions.sourceVideoBitrate(info)
        if rawBitrate(info) < Double(ExportOptions.minBitrate) { return .floor }
        if source <= 0 && quality != .saver { return .unknown }
        if quality != .original { return .plain }
        if Double(videoBitrate(info)) < source * ExportOptions.sameRate { return .scaled }
        if info.isHevc && !hevcOut(info) { return .otherCodec }
        return .plain
    }

    /// Video bitrate to ask the encoder for (bits a second).
    func videoBitrate(_ info: ExportSourceInfo) -> Int {
        let raw = rawBitrate(info)
        guard raw.isFinite else { return ExportOptions.minBitrate }
        return min(ExportOptions.maxBitrate, max(ExportOptions.minBitrate, Int(min(raw, 1e12).rounded())))
    }

    private func rawBitrate(_ info: ExportSourceInfo) -> Double {
        let size = outputSize(info)
        let w = Double(size.w), h = Double(size.h)
        let f = outputFps(info)
        // About YouTube's recommended H.264 rates: 1080p30 about 8 Mbps, 1080p60 about 12 Mbps.
        let recommended = w * h * 30 * 0.13 * pow(f / 30, 0.6) * (hevcOut(info) ? 0.65 : 1)
        let source = ExportOptions.sourceVideoBitrate(info)
        let scaled = source * (w * h / max(1, info.width * info.height)) * pow(f / max(1, info.fps), 0.6)
        switch quality {
        case .original: return source > 0 ? scaled : recommended * 1.4
        case .high: return source > 0 ? min(recommended, scaled) : recommended
        case .saver: return (source > 0 ? min(recommended, scaled) : recommended) * 0.5
        }
    }

    /// Estimated output file size; `durationMs`: how long the result is (the source less the cuts).
    func estimatedBytes(_ info: ExportSourceInfo, durationMs: Int) -> Int64 {
        Int64(videoBitrate(info) + (info.hasAudio ? ExportOptions.audioBitrate : 0)) * Int64(max(0, durationMs)) / 8000
    }

    /// What each quality really gives with everything else as chosen, in the order of the choices.
    func qualityEstimates(_ info: ExportSourceInfo, durationMs: Int) -> [QualityEstimate] {
        var original = self
        original.quality = .original
        let originalRate = original.videoBitrate(info)
        let originalBytes = original.estimatedBytes(info, durationMs: durationMs)
        return ExportQuality.allCases.map { q in
            var o = self
            o.quality = q
            let rate = o.videoBitrate(info)
            let bytes = o.estimatedBytes(info, durationMs: durationMs)
            return QualityEstimate(
                quality: q, bitrate: rate, bytes: bytes,
                percentOfOriginal: originalBytes > 0 ? Int((Double(bytes) * 100 / Double(originalBytes)).rounded()) : 100,
                sameAsOriginal: q != .original && Double(rate) >= Double(originalRate) * ExportOptions.sameRate)
        }
    }

    private static func sourceVideoBitrate(_ info: ExportSourceInfo) -> Double {
        info.bitrate > audioBitrate * 2 ? Double(info.bitrate - audioBitrate) : 0
    }

    /// Short sides offered for this source in the frame's shape, largest first.
    static func resolutionChoices(_ info: ExportSourceInfo, aspect: PictureAspect = .original) -> [Int] {
        let size = ExportOptions(aspect: aspect).outputSize(info)
        let short = min(size.w, size.h)
        return [2160, 1440, 1080, 720, 480].filter { $0 < short - 8 }
    }
}

/// The export sheet's sentences (Android ui/SettingsPanels.kt).
enum ExportWords {
    private static func ltr(_ s: String) -> String { "\u{2066}\(s)\u{2069}" }
    private static let posix = Locale(identifier: "en_US_POSIX")

    /// GB with one decimal from 1 GB, whole MB from 10, else one decimal.
    static func plainSize(_ bytes: Int64) -> String {
        if bytes >= 1_000_000_000 { return String(format: "%.1f GB", locale: posix, Double(bytes) / 1e9) }
        if bytes >= 9_950_000 { return "\(Int((Double(bytes) / 1e6).rounded())) MB" }
        return String(format: "%.1f MB", locale: posix, max(0.1, Double(bytes) / 1e6))
    }

    static func qualityName(_ q: ExportQuality) -> String {
        switch q {
        case .original: return L.s("כמו המקור")
        case .high: return L.s("גבוהה")
        case .saver: return L.s("חיסכון")
        }
    }

    static func qualityNote(_ quality: ExportQuality, _ qualityCase: QualityCase, same: Bool) -> String {
        let what: String?
        if same {
            what = nil
        } else if qualityCase == .floor {
            what = L.s("זה הקצב הנמוך ביותר שמקודדים בו.")
        } else if qualityCase == .unknown {
            what = quality == .original ? L.s("קצב המקור לא ידוע, אז נבחר קצב גבוה.") : L.s("קצב המקור לא ידוע, אז נבחר קצב מומלץ.")
        } else if qualityCase == .scaled {
            what = L.s("קצב המקור, מוקטן לפי הגודל ומספר הפריימים.")
        } else if qualityCase == .otherCodec {
            what = L.s("דוחס בקצב של המקור.")
        } else {
            switch quality {
            case .original: what = L.s("דוחס בקצב של המקור, כך שהאיכות כמעט זהה.")
            case .high: what = L.s("אם הסרטון המקורי כבד, הוא נדחס יותר והקובץ קטן יותר.")
            case .saver: what = L.s("חצי מהקצב של \"גבוהה\": פרטים קטנים ותנועה מהירה עלולים להיראות פחות חדים.")
            }
        }
        return [what, L.s("הרזולוציה לא משתנה כאן, היא נבחרת למעלה.")].compactMap { $0 }.joined(separator: " ")
    }

    /// "2160p as the source · 10.5 Mbps · about 64 MB (half the original)".
    static func qualityLine(_ info: ExportSourceInfo, _ options: ExportOptions, _ chosen: QualityEstimate, durationMs: Int) -> String {
        let size = options.outputSize(info)
        let short = min(size.w, size.h)
        let source = Int(min(info.width, info.height).rounded())
        let fps = options.outputFps(info)
        let about = L.s("בערך %@", ltr(plainSize(chosen.bytes)))
        let ofSource = options.comparesWithSource(info, durationMs: durationMs)
        var compared: String?
        if chosen.quality != .original && !chosen.sameAsOriginal {
            if (45...55).contains(chosen.percentOfOriginal) {
                compared = ofSource ? L.s("חצי מהמקור") : L.s("חצי מ\"כמו המקור\"")
            } else {
                compared = ofSource ? L.s("%d%% מהמקור", chosen.percentOfOriginal) : L.s("%d%% מ\"כמו המקור\"", chosen.percentOfOriginal)
            }
        }
        let shape: String
        if short < source - 1 {
            shape = L.s("%@ (במקור %@)", ltr("\(short)p"), ltr("\(source)p"))
        } else if options.aspect != .original && (Double(size.w) < info.width - 1 || Double(size.h) < info.height - 1) {
            shape = ltr("\(short)p")
        } else {
            shape = L.s("%@ כמו במקור", ltr("\(short)p"))
        }
        var parts = [shape]
        if fps < info.fps - 0.5 { parts.append(ltr("\(Int(fps.rounded())) fps")) }
        parts.append(ltr(String(format: "%.1f Mbps", locale: posix, Double(chosen.bitrate) / 1e6)))
        // The percentage stays with its next word when the line wraps.
        parts.append(compared.map { "\(about) (\($0.replacingOccurrences(of: "% ", with: "%\u{00A0}")))" } ?? about)
        return parts.joined(separator: " · ")
    }

    /// Said when a quality comes out as "as the original" does.
    static func same(_ info: ExportSourceInfo, _ options: ExportOptions, durationMs: Int) -> String {
        options.comparesWithSource(info, durationMs: durationMs) ? L.s("הסרטון כבר דחוס, אז אין הבדל מהמקור")
            : L.s("הסרטון כבר דחוס, אז אין הבדל מ\"כמו המקור\"")
    }
}
