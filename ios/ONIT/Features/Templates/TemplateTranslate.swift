// A template's translation, with no screen (web/src/lib/translate.ts `translateCues` and `translateNote`): which
// languages, whether it can run here, what is sent and what is kept. The texts come from `SubsTranslate.inputs` (the same
// path as the Subtitles card): the MASKED text of each line, and no line the mask cannot vouch for.
// It never blocks the export: what cannot be translated stays in the spoken language, and a note says so.
import Foundation

enum TemplateTranslate {
    enum Skip: Equatable {
        /// Before iOS 18 there is no translation.
        case needsNewerOS
        /// The device does not translate the pair.
        case unavailable
        /// A batch never downloads a language pack by itself.
        case notDownloaded
        /// Every line may hold a bleeped word.
        case nothingToTranslate
        case failed
    }

    struct Output {
        var results: [Int: SubsTranslation] = [:]
        /// Lines left out: the mask cannot vouch for them.
        var skipped: [Int] = []
        /// Why nothing was translated.
        var skip: Skip? = nil
    }

    /// How long (seconds, the app in front) a batch's translation may report no progress before it is given up: a batch
    /// has nobody to cancel a call that never returns.
    static let stallTicks = 60

    private final class Stall {
        private let lock = NSLock()
        private var idle = 0
        private var over = false
        var gaveUp: Bool {
            lock.lock()
            defer { lock.unlock() }
            return over
        }
        func moved() {
            lock.lock()
            idle = 0
            lock.unlock()
        }
        /// One more tick with no progress: true when that makes `limit` of them.
        func tick(limit: Int) -> Bool {
            lock.lock()
            defer { lock.unlock() }
            idle += 1
            if idle >= limit { over = true }
            return over
        }
    }

    /// `SubsTranslate.translate`, cancelled after `limit` ticks with no progress. Time in the background does not count
    /// (the request waits there for the app to come back).
    private static func watched(_ items: [SubsTranslateInput], steps: [(String, String)], translator: SubsTranslating,
                                stall: Stall, limit: Int, tick: UInt64, app: AppFront,
                                progress: @escaping (SubsTranslateStage, Double) -> Void) async throws -> [SubsTranslation] {
        let job = Task { () async throws -> [SubsTranslation] in
            try await SubsTranslate.translate(items, steps: steps, translator: translator) { st, p in
                stall.moved()
                progress(st, p)
            }
        }
        let watcher = Task {
            while true {
                do { try await Task.sleep(nanoseconds: tick) } catch { return }
                if app.inBackground {
                    stall.moved()
                } else if stall.tick(limit: limit) {
                    job.cancel()
                    return
                }
            }
        }
        defer { watcher.cancel() }
        return try await withTaskCancellationHandler {
            try await job.value
        } onCancel: {
            job.cancel()
        }
    }

    /// The language spoken: the template's when it names one, else what the recognition found.
    static func source(language: String?, subs: SubsEdit) -> String {
        let code = TemplateSettings.languageCode(language)
        return SubsTranslate.codes.contains(code) ? code : SubsTranslate.sourceLanguage(subs)
    }

    /// Automatic, as the web's template: to English, English speech to Hebrew. `interactive` (a template applied in the
    /// editor): the system may ask to download the language pack; a batch needs it on the device. Throws only on a cancel.
    static func run(subs: SubsEdit, cutRanges: [TimeSpan], language: String?, interactive: Bool, platformSupported: Bool,
                    translator: SubsTranslating, status: (String, String) async -> SubsPairStatus,
                    progress: @escaping (SubsTranslateStage, Double) -> Void,
                    stallLimit: Int = TemplateTranslate.stallTicks, stallTick: UInt64 = 1_000_000_000,
                    app: AppFront = .shared) async throws -> Output {
        var out = Output()
        guard platformSupported else { out.skip = .needsNewerOS; return out }
        let from = source(language: language, subs: subs)
        let to = SubsTranslate.autoTarget(from)
        // The pair, and both halves through English.
        var known: [String: SubsPairStatus] = [:]
        for (a, b) in [(from, to), (from, "en"), ("en", to)] where a != b && known["\(a)>\(b)"] == nil {
            known["\(a)>\(b)"] = await status(a, b)
            try Task.checkCancellation()
        }
        let pairStatus: (String, String) -> SubsPairStatus = { a, b in known["\(a)>\(b)"] ?? .unknown }
        guard let steps = SubsTranslate.route(from: from, to: to, status: pairStatus) else { out.skip = .unavailable; return out }
        if !interactive {
            let missing = steps.map { pairStatus($0.0, $0.1) }.filter { $0 != .installed }
            if !missing.isEmpty {
                out.skip = missing.contains(.unknown) ? .failed : .notDownloaded
                return out
            }
        }
        let (items, skipped) = SubsTranslate.inputs(subs, cutRanges: cutRanges)
        out.skipped = skipped
        if items.isEmpty {
            if !skipped.isEmpty { out.skip = .nothingToTranslate }
            return out
        }
        let stall = Stall()
        do {
            let list: [SubsTranslation]
            if interactive {
                list = try await SubsTranslate.translate(items, steps: steps, translator: translator, progress: progress)
            } else {
                list = try await watched(items, steps: steps, translator: translator, stall: stall, limit: stallLimit,
                                         tick: stallTick, app: app, progress: progress)
            }
            for (k, item) in items.enumerated() { out.results[item.id] = list[k] }
        } catch {
            if Task.isCancelled || (error is CancellationError && !stall.gaveUp) { throw CancellationError() }
            out.skip = .failed
        }
        return out
    }

    /// Whether a template's translation runs after its "create subtitles" step: only over the subtitles that step has
    /// just written. After a recognition that failed, was cancelled or was interrupted, the subtitles the project
    /// had before stay untranslated (web `runTemplate`: only the cues of a transcribe that succeeded).
    static func runsAfter(translate: Bool, recognized: Bool, cues: Int) -> Bool {
        return translate && recognized && cues > 0
    }

    /// Why a template's translation was not made, as a note on the video.
    static func note(_ skip: Skip) -> String {
        let failed = L.s("התרגום לא הצליח, והכתוביות נשארו בשפת הדיבור.")
        switch skip {
        case .needsNewerOS: return failed + " " + L.s("תרגום זמין מ-iOS 18")
        case .unavailable: return failed + " " + L.s("אין תרגום בין השפות האלה באייפון.")
        case .notDownloaded: return L.s("התרגום לא נוצר: חבילת השפה עוד לא הורדה. אפשר לתרגם פעם אחת בעורך כדי להוריד אותה, ואז התרגום יעבוד גם כאן.")
        case .nothingToTranslate: return L.s("אין כתוביות שאפשר לתרגם: בכל אחת מהן עלולה להופיע מילה מצופצפת.")
        case .failed: return failed
        }
    }

    static func skippedNote(_ count: Int) -> String {
        return count == 1
            ? L.s("כתובית אחת לא תורגמה: עלולה להופיע בה מילה מצופצפת. תקן אותה ותרגם שוב.")
            : L.s("%d כתוביות לא תורגמו: בכל אחת מהן עלולה להופיע מילה מצופצפת. תקן אותן ותרגם שוב.", count)
    }

    /// The translations that still have their line: it says what was translated, and has no translation typed meanwhile.
    static func fitting(_ results: [Int: SubsTranslation], cutRanges: [TimeSpan], in s: SubsEdit) -> [Int: SubsTranslation] {
        let d = SubsDerived.of(s, cutRanges: cutRanges)
        return results.filter { id, r in
            guard let c = s.cues.first(where: { $0.id == id }) else { return false }
            return (c.tr ?? "").isEmpty && (d.masked[id] ?? c.text) == r.source
        }
    }

    /// Each line the translation still fits takes it; the video shows what the template's burned-in language says.
    static func apply(_ results: [Int: SubsTranslation], burn: TemplateBurn, cutRanges: [TimeSpan], to s: inout SubsEdit) {
        let fits = fitting(results, cutRanges: cutRanges, in: s)
        if !fits.isEmpty { SubsTranslate.apply(fits, to: &s) }
        s.style.show = TemplateApply.shownLanguage(burn)
        s.touch()
    }
}
