// The Subtitles feature's live state: the speech run (a TaskCenter task that goes on when the editor is closed and the
// app stays in the foreground), the model choice and download, the open line, find and replace, the SRT import.
// One session per project, kept by `SubsSessions` (the editor model is made again each time the editor opens; the run
// must outlive it). While a run goes the session holds the LATEST editor model it was shown, and applies the result to
// it, so the result never lands on a stale copy of the edit.
//
// Privacy: a bleeped word is never dropped by a new run (SubsOps.carryBleeps keeps the ones the new words do not cover);
// a failed or cancelled run changes nothing.
import SwiftUI
import AVFoundation
import UIKit

final class SubsSessions {
    static let shared = SubsSessions()
    private var map: [UUID: SubsSession] = [:]
    private let lock = NSLock()

    func session(for project: UUID) -> SubsSession {
        lock.lock()
        defer { lock.unlock() }
        if let s = map[project] { return s }
        let s = SubsSession(projectID: project)
        map[project] = s
        return s
    }
}

/// A flag a running job reads from any thread.
final class SubsActiveFlag {
    private let lock = NSLock()
    private var on = true
    var isOn: Bool { lock.lock(); defer { lock.unlock() }; return on }
    func off() { lock.lock(); on = false; lock.unlock() }
}

final class SubsSession: ObservableObject {
    enum Stage: Equatable {
        case idle
        case downloading
        case running
        case failed(String)
    }

    let projectID: UUID
    @Published private(set) var stage = Stage.idle
    /// 0...1 over the whole run.
    @Published private(set) var progress: Double = 0
    @Published private(set) var stageText = ""
    /// A finished chunk is saved on disk and the run can go on from it.
    @Published private(set) var resumable = false
    /// The speech language the user picked ("auto", "he", "ar", "en", "fa").
    @Published var lang: String {
        didSet { UserDefaults.standard.set(lang, forKey: "subs.lang") }
    }
    /// A run with its own model and language: "Continue" (the stopped run's) or a template's. The panel's choices are
    /// not touched by it.
    struct Override: Equatable {
        var variant: SubsVariant
        var lang: String
        var fromTemplate = false
        /// A template's run that asked for a translation (kept in the journal for "Continue").
        var translateAfter = false
        /// A template's line splitting (also kept in the journal).
        var splitWords = 0
        var splitChars = 0
    }
    private var override: Override?
    /// What the last started run decodes with.
    private(set) var lastRun: (variant: SubsVariant, lang: String)?
    /// The speech models (a test gives its own).
    var store = SubsModelStore.shared
    /// The model whose download the session waits for, and a counter that retires an older wait.
    private var downloading: SubsVariant?
    private var downloadRound = 0
    /// The model picked (nil: the default rule, `SubsHebrewOffer.defaultFamily`).
    @Published var familyPick: SubsModelFamily?
    /// Chosen in this session.
    @Published var pickedNow: SubsModelFamily?
    /// The model quality, per model family.
    @Published private(set) var tierChoice: [String: String] = [:]
    /// The line being edited.
    @Published var openCueID: Int?
    /// The line whose dialog is open (SubsCueDialog).
    @Published var editorCueID: Int?
    @Published var quickBleep = false
    @Published var findText = ""
    @Published var replText = ""
    @Published var findResult: String?
    @Published var listNote: String?
    /// An SRT that is waiting for the user to confirm that it replaces the subtitles.
    /// The SRT file picker (the Text tab's import button asks for it; the Create tab shows it).
    @Published var importing = false
    @Published var pendingImport: [SubsCue]?
    @Published var importError: String?
    /// The model whose terms must be accepted before it downloads.
    @Published var consentFor: SubsVariant?
    /// Bleeps that the last run could not carry over (never > 0 now: they are kept) is reported in the list note.
    @Published var lastRunNote: String?

    private weak var model: EditorModel?
    private var retained: EditorModel?
    private var job: Task<Void, Never>?
    /// The last run was stopped because the app is in the background (not a failure; the saved chunks remain).
    private(set) var interrupted = false
    /// The last run found nothing to recognize (no speech, or no sound at all): how the video is, not a step that failed.
    private(set) var nothingToRecognize = false
    /// The last run ended with its words written into the project (not failed, cancelled, interrupted or empty).
    private(set) var finished = false
    /// A real failure that came while the app was in the background (handled as an interruption there): shown on return.
    private var heldError: String?
    /// The recognition itself, when a test gives one: the session then runs without the engine or a model.
    var recognition: (() async throws -> SubsRunResult)?
    private var flag: SubsActiveFlag?
    private var bag: [NSObjectProtocol] = []

    private var taskID: String { "subs-\(projectID.uuidString)" }
    var isRunning: Bool { stage == .running || stage == .downloading }

    init(projectID: UUID) {
        self.projectID = projectID
        lang = SubsLang.speechCode(UserDefaults.standard.string(forKey: "subs.lang"))
        familyPick = UserDefaults.standard.string(forKey: "subs.family").flatMap(SubsModelFamily.init(rawValue:))
        for f in SubsModelFamily.allCases {
            if let t = UserDefaults.standard.string(forKey: "subs.tier.\(f.rawValue)") { tierChoice[f.rawValue] = t }
        }
        let n = NotificationCenter.default.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { [weak self] _ in
            // Unless the system lets the work go on (App/BackgroundWork.swift).
            if !BackgroundWork.isHeld { self?.appWentToBackground() }
        }
        bag.append(n)
        let stopped = NotificationCenter.default.addObserver(forName: BackgroundWork.stopped, object: nil, queue: .main) { [weak self] _ in
            if AppFront.shared.inBackground { self?.appWentToBackground() }
        }
        bag.append(stopped)
        let front = NotificationCenter.default.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { [weak self] _ in
            self?.appCameBack()
        }
        bag.append(front)
        refreshResumable()
    }

    deinit {
        for o in bag { NotificationCenter.default.removeObserver(o) }
    }

    /// The editor that shows this project now (called by the panel and the hooks: cheap).
    func touch(_ m: EditorModel) {
        if model !== m { model = m }
        if retained != nil && retained !== m { retained = m }
    }

    // MARK: model choice

    var family: SubsModelFamily {
        func ready(_ f: SubsModelFamily) -> Bool { SubsVariant.all.contains { $0.family == f && store.isReady($0) } }
        let speech = hebrewSpeech
        // A pick made now stands; a remembered multilingual one gives way to the Hebrew model for Hebrew speech.
        if let p = pickedNow { return p }
        // A language the Hebrew model can't write (kept between launches) is a choice of the multilingual one.
        // A remembered choice of the Hebrew model stands.
        if familyPick != .hebrew && SubsHebrewOffer.needsMultilingual(lang) && ready(.multilingual) { return .multilingual }
        return SubsHebrewOffer.defaultFamily(hebrewReady: ready(.hebrew), multilingualReady: ready(.multilingual),
                                             remembered: familyPick, hebrewSpeech: speech)
    }

    var hebrewSpeech: Bool { SubsHebrewOffer.resolvesToHebrew(lang, appIsHebrew: L.current == .he) }

    /// The language the run decodes: the Hebrew model writes Hebrew (and English speech when asked).
    var runLang: String {
        if family != .hebrew { return lang }
        return lang == SubsLang.english ? SubsLang.english : SubsLang.hebrew
    }

    /// The person's choice of model: kept for next time, the multilingual one only while the speech is not Hebrew.
    func pickFamily(_ f: SubsModelFamily) {
        familyPick = f
        pickedNow = f
        if f == .hebrew || !hebrewSpeech { UserDefaults.standard.set(f.rawValue, forKey: "subs.family") }
    }

    /// How far an interrupted run got (0...99).
    var resumePercent: Int {
        guard let j = SubsJournal.read(projectID.uuidString), !j.plan.isEmpty else { return 0 }
        return min(99, j.doneChunks * 100 / j.plan.count)
    }

    func discardResume() {
        SubsJournal.remove(projectID.uuidString)
        resumable = false
    }

    /// The panel's file of a family (Android `TierDefault.pick`), and the faster one to offer.
    func pick(of f: SubsModelFamily) -> SubsTierDefault.Pick {
        let user = tierChoice[f.rawValue].flatMap(SubsTier.init(rawValue:))
        let offered = SubsVariant.all.filter { $0.family == f && canHold($0) }
        return SubsTierDefault.pick(f, userTier: user, totalRAM: SubsTierRules.totalRAM, i8mm: SubsCpu.i8mm,
                                    offered: offered, isReady: { store.isReady($0) })
    }

    func tier(of f: SubsModelFamily) -> SubsTier { pick(of: f).variant.tier }

    func setTier(_ t: SubsTier, of f: SubsModelFamily) {
        tierChoice[f.rawValue] = t.rawValue
        UserDefaults.standard.set(t.rawValue, forKey: "subs.tier.\(f.rawValue)")
    }

    var variant: SubsVariant? { pick(of: family).variant }

    /// A tier this phone can hold (RAM, free space) or already has.
    func canHold(_ v: SubsVariant) -> Bool {
        SubsTierRules.canHold(v, totalRAM: SubsTierRules.totalRAM, freeBytes: freeBytes() + store.partialBytes(v), installed: store.isReady(v))
    }

    /// The free space the offers go by (Android `HebrewOfferCard`: decided once): while a download is live or waiting the
    /// last reading stands, or the offer would change as the .part file grows.
    func freeBytes(read: () -> Int64 = { SubsTierRules.freeBytes }) -> Int64 {
        if let f = decidedFree, !store.progress.isEmpty || !store.waiting.isEmpty { return f }
        let f = read()
        decidedFree = f
        return f
    }
    private var decidedFree: Int64?

    // MARK: the run

    /// Android `refreshResume`: "Continue" is offered only for a journal that can go on (its model file is here, the plan
    /// numbers are the same, a chunk is saved). Any other journal is deleted.
    func refreshResumable() {
        guard flag == nil else { return }
        guard let j = SubsJournal.read(projectID.uuidString) else {
            resumable = false
            return
        }
        // (The store's list of models is only current right after a refresh on the main thread.)
        guard Thread.isMainThread else { return }
        store.refresh()
        resumable = resumeVariant(j) != nil && !j.chunks.isEmpty
        if !resumable { SubsJournal.remove(projectID.uuidString) }
    }

    private func resumeVariant(_ j: SubsJournal) -> SubsVariant? {
        SubsVariant.all.first {
            $0.fileName == j.model && store.isReady($0) && store.expectedSize($0) == j.modelSize && j.constants == SubsChunkPlan.constants
        }
    }

    /// "Continue": goes on with the very model file and language of the stopped run, whatever is picked in the panel now,
    /// so what it saved is used.
    func resume(_ m: EditorModel) {
        guard !isRunning else { return }
        store.refresh()
        guard let j = SubsJournal.read(projectID.uuidString), let v = resumeVariant(j) else {
            discardResume()
            return
        }
        start(m, override: Override(variant: v, lang: j.lang, translateAfter: j.translateAfter ?? false,
                                    splitWords: j.splitWords ?? 0, splitChars: j.splitChars ?? 0))
    }

    /// A template's run: its own model and language; it translates in its own step.
    func startForTemplate(_ m: EditorModel, variant: SubsVariant, lang: String, translate: Bool,
                          splitWords: Int = 0, splitChars: Int = 0) {
        start(m, override: Override(variant: variant, lang: lang, fromTemplate: true, translateAfter: translate,
                                    splitWords: splitWords, splitChars: splitChars))
    }

    /// "Create subtitles". Downloads the model first when it is not on the device.
    func start(_ m: EditorModel, override: Override? = nil) {
        touch(m)
        guard !isRunning else { return }
        self.override = override
        interrupted = false
        nothingToRecognize = false
        finished = false
        heldError = nil
        if recognition == nil && !SubsRecognizerFactory.isAvailable {
            stage = .failed(L.s("מנוע זיהוי הדיבור אינו זמין בגרסה הזו"))
            return
        }
        guard let v = override?.variant ?? variant else { return }
        // The length limits hold for every start (the panel, a resume, a template).
        if recognition == nil, let why = SubsLongVideo.refusal(SubsLongVideo.check(audioSec: Int(m.sourceDuration), speed: SubsLongVideo.speed(v))) {
            stage = .failed(why)
            return
        }
        store.refresh()
        if recognition == nil && store.readyURL(v) == nil {
            if store.pendingAcceptance(v) != nil {
                consentFor = v
                return
            }
            download(v, then: true)
            return
        }
        run(v)
    }

    /// The consent dialog's "Download and continue".
    func acceptAndStart(_ m: EditorModel) {
        guard let v = consentFor else { return }
        store.accept(v)
        consentFor = nil
        start(m, override: override?.variant == v ? override : nil)
    }

    private func download(_ v: SubsVariant, then go: Bool) {
        let store = self.store
        stage = .downloading
        downloading = v
        downloadRound += 1
        let round = downloadRound
        progress = store.progress[v.packID] ?? 0
        stageText = L.s("מוריד את המודל…")
        store.download(v, tasks: model?.tasks)
        Task { @MainActor [weak self] in
            // Waits for the download to end (finished, failed or cancelled), then goes on to the run. A download that
            // waits for the person's answer about mobile data, or for a connection, has not ended.
            try? await Task.sleep(nanoseconds: 300_000_000)
            while let self = self, self.downloadRound == round, self.stage == .downloading,
                  store.isDownloading(v) || store.question == v || store.waiting[v.packID] != nil {
                let wifi = store.waiting[v.packID]
                self.stageText = wifi == nil ? L.s("מוריד את המודל…") : (wifi == true ? L.s("ממתין ל-Wi-Fi") : L.s("ממתין לרשת"))
                self.progress = store.progress[v.packID] ?? 0
                try? await Task.sleep(nanoseconds: 400_000_000)
            }
            guard let self = self, self.downloadRound == round, self.stage == .downloading else { return }
            self.downloading = nil
            store.refresh()
            if store.readyURL(v) != nil {
                self.stage = .idle
                if go { self.run(v) }
            } else if let why = store.failed[v.packID] {
                self.stage = .failed(why)
            } else {
                self.stage = .idle
            }
        }
    }

    /// The model the session waits for.
    var downloadingVariant: SubsVariant? { stage == .downloading ? downloading : nil }

    /// The model's download is not running: it waits for the answer about mobile data, or for a connection.
    var downloadIsHeld: Bool {
        guard stage == .downloading, let v = downloading else { return false }
        return !store.isDownloading(v) && (store.question == v || store.waiting[v.packID] != nil)
    }

    /// Stops waiting for a held download without cancelling it: the question stays, and the model still comes when
    /// the person says yes or a connection comes. Nothing runs after it (a template goes on without subtitles).
    func leaveHeldDownload() {
        guard downloadIsHeld else { return }
        downloadRound += 1
        downloading = nil
        stage = .idle
    }

    func cancelDownload() {
        guard stage == .downloading, let v = downloading ?? variant else { return }
        store.cancel(v)
        downloadRound += 1
        downloading = nil
        stage = .idle
    }

    private func run(_ v: SubsVariant) {
        guard let m = model else { return }
        let url = store.url(of: v)
        let size = store.expectedSize(v)
        let flag = SubsActiveFlag()
        self.flag = flag
        retained = m
        stage = .running
        progress = 0
        stageText = L.s("מכין את הקול…")
        lastRunNote = nil
        let tasks = m.tasks
        let id = taskID
        tasks.set(ActiveTask(id: id, projectID: projectID, kind: .subtitles, title: L.s("מכין את הקול…"), progress: nil,
                             cancel: { [weak self] in self?.cancel() }, long: true))
        let asset = m.asset
        let duration = m.sourceDuration
        let firstID = max(m.edit.subs?.nextCueID ?? 1, (m.edit.subs?.cues.map { $0.id + 1 }.max() ?? 1))
        let key = projectID.uuidString
        let own = override
        override = nil
        let pick = own?.lang ?? runLang
        lastRun = (v, pick)
        let given = recognition
        let began = Date()
        // A resumed run does only part of the work: it teaches nothing about the speed.
        let fresh = !resumable
        job = Task { [weak self] in
            do {
                let res: SubsRunResult
                if let given = given {
                    res = try await given()
                } else {
                    res = try await SubsEngine.run(
                        asset: asset, key: key, modelURL: url, modelSize: size, lang: pick, videoDuration: duration,
                        firstCueID: firstID, resume: true, translateAfter: own?.translateAfter ?? false,
                        split: (own?.splitWords ?? 0, own?.splitChars ?? 0),
                        recognizer: { try SubsRecognizerFactory.make(modelPath: url.path, gpu: $0) },
                        isActive: { flag.isOn },
                        onStage: { st, p in
                            DispatchQueue.main.async { self?.report(st, p, flag: flag) }
                        },
                        onChunk: { _, _ in })
                }
                if given == nil && fresh { SubsLongVideo.learn(v, seconds: Date().timeIntervalSince(began), audioSec: duration) }
                await MainActor.run { self?.finish(res, own: own, flag: flag) }
            } catch {
                await MainActor.run { self?.fail(error, flag: flag) }
            }
        }
    }

    private func report(_ st: SubsEngine.Stage, _ p: Double, flag: SubsActiveFlag) {
        guard flag.isOn, flag === self.flag else { return }
        let clamped = min(1, max(0, p))
        let overall: Double
        switch st {
        case .audio:
            overall = clamped * 0.08
            stageText = L.s("מכין את הקול…")
        case .speech:
            overall = 0.08 + clamped * 0.92
            stageText = L.s("מזהה דיבור…")
        }
        progress = overall
        retained?.tasks.update(taskID, title: stageText, progress: overall)
    }

    private func endRun(_ flag: SubsActiveFlag) {
        retained?.tasks.remove(taskID)
        retained = nil
        job = nil
        self.flag = nil
        flag.off()
        refreshResumable()
    }

    /// Android: the switch as it is at the END of the run decides (turned off meanwhile: no translation). A template
    /// translates in its own step; its stopped run, continued, translates as it asked.
    static func translates(own: Override?, switchOn: Bool) -> Bool {
        if own?.fromTemplate == true { return false }
        return switchOn || own?.translateAfter == true
    }

    private func finish(_ res: SubsRunResult, own: Override?, flag: SubsActiveFlag) {
        guard flag === self.flag, flag.isOn, let m = retained else { endRun(flag); stage = .idle; return }
        defer { endRun(flag) }
        // Nothing recognized: the old words and their bleeps stay as they are.
        if res.cues.isEmpty {
            nothingToRecognize = true
            stage = .failed(L.s("לא זוהה דיבור בסרטון"))
            return
        }
        let dur = m.sourceDuration
        let lang = res.language
        m.mutate(L.s("צור כתוביות")) { e in
            var s = e.subs ?? SubsEdit()
            let carried = SubsOps.carryBleeps(oldWords: s.words, oldBleeped: s.bleepedSet, newWords: res.words)
            s.words = carried.words
            s.bleeped = carried.bleeped
            s.cues = carried.words.count == res.words.count ? res.cues
                : Subs.wordsToCues(carried.words, duration: dur, firstID: s.nextCueID)
            s.reserveIDs()
            s.language = lang
            // New lines are whole sentences (Android resets its SplitRule).
            s.splitWords = 0
            s.splitChars = 0
            // A template's stopped run, continued: its split (a template's own run splits in its step).
            if let o = own, !o.fromTemplate, o.splitWords > 0 || o.splitChars > 0 {
                SubsOps.regroup(&s, maxWords: o.splitWords, maxChars: o.splitChars, duration: dur)
            }
            s.touch()
            e.subs = s
        }
        finished = true
        stage = .idle
        openCueID = nil
        if let first = res.cues.map({ $0.start }).min() { m.seek(source: first + 0.01) }
        SubsJournal.remove(projectID.uuidString)
        resumable = false
        if own?.fromTemplate == true { return }
        if SubsSession.translates(own: own, switchOn: UserDefaults.standard.bool(forKey: "subs.translateOnCreate"))
            && SubsTranslateJob.platformSupported {
            m.notice = L.s("נוצרו %d כתוביות. מתרגם…", res.cues.count)
            SubsTranslateJobs.shared.job(for: projectID).start(m)
        } else {
            m.notice = L.s("נוצרו %d כתוביות. אפשר לערוך כל אחת בהקשה.", res.cues.count)
        }
    }

    private func fail(_ error: Error, flag: SubsActiveFlag) {
        let mine = flag === self.flag
        let cancelled = !flag.isOn
        endRun(flag)
        guard mine else { return }
        if cancelled { stage = .idle; return }
        switch SubsSession.kind(of: error, inBackground: AppFront.shared.inBackground) {
        case .nothingToRecognize:
            nothingToRecognize = true
            stage = .failed(SubsSession.message(error))
        case .interrupted:
            interrupted = true
            if !(error is CancellationError) { heldError = SubsSession.message(error) }
            stage = .idle
        case .failure:
            stage = .failed(SubsSession.message(error))
        }
    }

    enum FailureKind: Equatable {
        case nothingToRecognize, interrupted, failure
    }

    /// A video with no sound stays one, in front or not. Any other failure while the app is in the background is taken as
    /// an interruption, like the stop that is made there.
    static func kind(of error: Error, inBackground: Bool) -> FailureKind {
        if let a = error as? SubsPcmError, a == .noAudio { return .nothingToRecognize }
        return inBackground ? .interrupted : .failure
    }

    static func message(_ e: Error) -> String {
        if let r = e as? SubsRecognizerError {
            switch r {
            case .engineMissing: return L.s("מנוע זיהוי הדיבור אינו זמין בגרסה הזו")
            case .outOfMemory: return L.s("אין מספיק זיכרון לזיהוי. נסה מודל קטן יותר.")
            case .modelLoadFailed: return L.s("טעינת המודל נכשלה. נסה להוריד אותו שוב.")
            case .failed: return L.s("משהו השתבש")
            }
        }
        if e is SubsNotEnoughMemory || e is SubsWindowOutOfMemory { return L.s("אין מספיק זיכרון לזיהוי. נסה מודל קטן יותר.") }
        if let a = e as? SubsPcmError, a == .noAudio { return L.s("לסרטון אין פס קול.") }
        return L.s("משהו השתבש")
    }

    /// Stops the run (the saved chunks stay: "continue" goes on from them).
    func cancel() {
        guard let flag = flag else {
            if stage == .downloading { cancelDownload() }
            return
        }
        flag.off()
        job?.cancel()
        endRun(flag)
        stage = .idle
    }

    /// The last run ended with no words and no failure or interruption: the person cancelled it (the run or its model's
    /// download).
    var endedByCancel: Bool { return !finished && !interrupted && stage == .idle }

    /// Back in front: a failure that was kept is said now.
    func appCameBack() {
        guard let why = heldError else { return }
        heldError = nil
        if stage == .idle { stage = .failed(why) }
    }

    func dismissError() {
        if case .failed = stage { stage = .idle }
    }

    /// The app is in the background and may not go on there: the run stops, and its saved chunks let it go on later.
    private func appWentToBackground() {
        if stage == .running {
            interrupted = true
            cancel()
        }
    }

    // MARK: edits (each ONE undo step)

    /// One undoable change of the subtitles.
    func apply(_ model: EditorModel, _ label: String, _ change: @escaping (inout SubsEdit) -> Void) {
        touch(model)
        // Typed text first: a delete, a regroup or an import must not drop it (Undo brings it back).
        PendingTextEdits.shared.flush()
        model.mutate(label) { e in
            var s = e.subs ?? SubsEdit()
            change(&s)
            e.subs = s
        }
    }

    /// An undoable change that can fail: nothing is recorded (no empty undo step) when `change` returns false.
    @discardableResult
    func tryApply(_ model: EditorModel, _ label: String, _ change: (inout SubsEdit) -> Bool) -> Bool {
        touch(model)
        PendingTextEdits.shared.flush()
        var s = model.edit.subs ?? SubsEdit()
        guard change(&s) else { return false }
        model.mutate(label) { $0.subs = s }
        return true
    }

    /// The cue's edge dragged: one undo step for the whole drag.
    func dragEdge(_ model: EditorModel, cue id: Int, start: Bool, to t: Double, phase: LaneDragPhase) {
        if phase == .began {
            PendingTextEdits.shared.flush()
            model.beginGesture(L.s("שנה זמן כתובית"))
        }
        let d = model.sourceDuration
        model.mutateLive { e in
            guard var s = e.subs else { return }
            SubsOps.retime(&s, cue: id, start: start, to: t, duration: d)
            e.subs = s
        }
        if phase == .ended { model.endGesture() }
    }

    func setStyle(_ model: EditorModel, _ label: String, _ change: @escaping (inout SubsStyle) -> Void) {
        apply(model, label) { s in
            change(&s.style)
            s.touch()
        }
    }

    // MARK: cutting words and lines (Cut feature, through the bridge)

    func wordSpan(_ s: SubsEdit, _ k: Int) -> TimeSpan? {
        guard k >= 0 && k < s.words.count else { return nil }
        let (a, b) = Subs.wordSpan(s.words[k])
        return TimeSpan(start: a, end: max(b, a + 0.02))
    }

    func lineSpan(_ s: SubsEdit, _ c: SubsCue) -> TimeSpan {
        let spans = c.words.compactMap { wordSpan(s, $0) }
        if let lo = spans.map({ $0.start }).min(), let hi = spans.map({ $0.end }).max() { return TimeSpan(start: lo, end: hi) }
        return TimeSpan(start: c.start, end: c.end)
    }

    /// At least half of the span is cut (Android `cutCovers`, web `covers`). Not its midpoint: with one cut word in the
    /// middle of a line, "bring back the whole line" would put that word back.
    func isCut(_ model: EditorModel, _ span: TimeSpan) -> Bool {
        CutRanges.covers(model.edit.cutRanges, span.start, span.end)
    }

    func toggleCut(_ model: EditorModel, _ span: TimeSpan) {
        touch(model)
        if isCut(model, span) {
            model.mutate(L.s("החזר לסרטון")) { FeatureBridge.restoreCut(&$0, span) }
        } else {
            model.mutate(L.s("חתוך מהסרטון")) { FeatureBridge.addCutBounded(&$0, span, model.sourceDuration, model.fps) }
        }
    }

    // MARK: SRT

    func readSrt(_ model: EditorModel, text: String) {
        touch(model)
        importError = nil
        let first = (model.edit.subs?.nextCueID ?? 1)
        let list = SubsSrt.parse(text, firstID: first)
        if list.isEmpty {
            importError = L.s("לא נמצאו כתוביות בקובץ")
            return
        }
        // Read to its end during a run that writes subtitles: never put in over it. It waits, and asks after the run.
        if isRunning || !(model.edit.subs?.cues.isEmpty ?? true) || !(model.edit.subs?.bleeped.isEmpty ?? true) {
            pendingImport = list
        } else {
            applyImport(model, list)
        }
    }

    func applyImport(_ model: EditorModel, _ list: [SubsCue]) {
        pendingImport = nil
        openCueID = nil
        apply(model, L.s("ייבוא קובץ SRT")) { SubsOps.replace(&$0, with: list) }
        if let first = list.map({ $0.start }).min() { model.seek(source: first + 0.01) }
    }
}
