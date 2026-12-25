// Runs a template's background work on ONE project, step by step, each waited for (web/src/lib/templaterun.ts
// `processVideo`): the faces, the subtitles and their translation (TemplateTranslate), the cuts (pauses, filler words), the people for a background, the
// stabilizer's measuring, the processed sound. Every step goes through the feature's own session, as a user's tap would,
// so each shows in the status strip, can be cancelled, and the export blockers are the single-project ones.
//
// PRIVACY: a step that protects (face blur, a voice change, a people background) that did not finish is a FAILURE, never
// a note: the caller must not export (the batch lists the video as failed). The protective states are in the edit from
// the first change (the pending face-blur mark, the voice in the sound edit, the background without masks), so an
// interruption at any point leaves the export blocked.
import Foundation
import SwiftUI

struct TemplateRunResult {
    /// Steps that did not work out but are not protective (the video can still be exported); shown on the video.
    var notes: [String] = []
    /// Protective steps that did not finish: the video must NOT be exported.
    var failures: [String] = []
    var cancelled = false
    /// A step that does not protect did not run to its end (the batch makes the video again if the app was in the
    /// background then, BatchEngine).
    var stepFailed = false
    /// The faces found were not found clearly (the batch flags the video for another look).
    var faceCheck = false
    /// Face blur was wanted and no face was found.
    var noFaces = false

    var protectiveOK: Bool { return failures.isEmpty && !cancelled }
}

enum TemplatePhase: String {
    case faces, comparing, subtitles, languagePack, translate, cuts, people, steady, sound, export
}

@MainActor
final class TemplateRunner {
    let model: EditorModel
    let settings: TemplateSettings
    /// The editor's sheet: a model that has to be downloaded asks the person (the Subtitles tab); a batch never downloads by itself.
    let interactive: Bool
    /// The categories the template includes (the editor's sheet runs only those); nil: all (a batch).
    let included: Set<TemplateCategory>?
    var report: (TemplatePhase, Double) -> Void = { _, _ in }
    private(set) var cancelled = false
    private let cutFlag = SteadyCancel()
    private var translating: Task<TemplateTranslate.Output, Error>?
    /// This run's "create subtitles" wrote its words ("cut filler words" uses no older ones).
    private var recognized = false

    init(model: EditorModel, settings: TemplateSettings, interactive: Bool, included: Set<TemplateCategory>? = nil) {
        self.model = model
        self.settings = settings
        self.interactive = interactive
        self.included = included
    }

    private func on(_ c: TemplateCategory) -> Bool {
        guard let i = included else { return true }
        return i.contains(c)
    }

    /// The settings the final check judges: only what the template asked for counts.
    private var gateSettings: TemplateSettings {
        var g = settings
        if !on(.blur) { g.blurOff = true }
        if !on(.voice) { g.voice = .none }
        if !on(.background) { g.background = TemplateBackground.none }
        return g
    }

    /// Stops the step that runs and every step after it.
    func cancel() {
        cancelled = true
        cutFlag.cancel()
        translating?.cancel()
        model.faces.cancelDetection()
        SubsSessions.shared.session(for: model.projectID).cancel()
        PictureSession.of(model).cancel()
        SteadyEngine.shared.cancel(model)
    }

    private func wait(_ phase: TemplatePhase, progress: () -> Double, until done: () -> Bool) async -> Bool {
        while !done() {
            if cancelled || Task.isCancelled { return false }
            report(phase, min(1, max(0, progress())))
            try? await Task.sleep(nanoseconds: 250_000_000)
        }
        return !(cancelled || Task.isCancelled)
    }

    /// A detection run, waited for, saying whether it looks for faces or compares them.
    private func waitForRun(_ faces: FacesSession) async -> Bool {
        while faces.isRunning {
            if cancelled || Task.isCancelled { return false }
            if let c = faces.comparing {
                report(.comparing, min(1, max(0, c)))
            } else {
                report(.faces, min(1, max(0, faces.progress)))
            }
            try? await Task.sleep(nanoseconds: 250_000_000)
        }
        return !(cancelled || Task.isCancelled)
    }

    // MARK: The run

    func run() async -> TemplateRunResult {
        var r = TemplateRunResult()
        let s = settings
        if !s.blurOff && on(.blur) {
            await facesStep(&r)
            if cancelled { r.cancelled = true; return r }
        }
        if on(.subs) && TemplateApply.subtitlesWanted(s) {
            await subsStep(&r)
            if cancelled { r.cancelled = true; return r }
        } else if on(.subs) && s.createSubs {
            r.notes.append(L.s("הכתוביות לא נוצרו: %@", L.s("ההגדרה היא בלי כתוביות בסרטון")))
        }
        if on(.cuts) && (s.cutSilences || s.cutFillers) {
            await cutsStep(&r)
            if cancelled { r.cancelled = true; return r }
        }
        if on(.background) && s.needsPeople {
            await peopleStep(&r)
            if cancelled { r.cancelled = true; return r }
        }
        if on(.stabilize) && s.stabilize > 0 {
            await steadyStep(&r)
            if cancelled { r.cancelled = true; return r }
        }
        await soundStep(&r)
        if cancelled { r.cancelled = true; return r }
        // The last word is the edit's own state, not what the steps said.
        r.failures += BatchGate.missingProtection(settings: gateSettings, edit: model.edit)
        if on(.blur), !s.blurOff, let a = model.edit.faces.analysis, model.edit.faces.blurOn {
            // A lighter detection, or a face that may have gone unblurred for a moment.
            r.faceCheck = a.needsFaceCheck || !FacesHoles.of(a, padding: model.edit.faces.look.padding).isEmpty
            r.noFaces = model.edit.faces.enabledCount == 0
        }
        return r
    }

    // MARK: Faces

    func facesStep(_ r: inout TemplateRunResult) async {
        let faces = model.faces
        let want = TemplateApply.detectChoice(settings)
        var satisfied = false
        var attempts = 0
        while !satisfied && attempts < 4 {
            attempts += 1
            if cancelled { return }
            // A blur being followed finishes first (the run would not start over it).
            if faces.isFollowing {
                let waited1 = await wait(.faces, progress: { faces.followProgress }, until: { !faces.isFollowing })
                if !waited1 { return }
            }
            if faces.isRunning {
                if let c = faces.runningChoice, FacesRerun.satisfies(have: c, want: want) {
                    // A run that finds enough is under way: wait for it.
                    let waited2 = await waitForRun(faces)
                    if !waited2 { return }
                    if let o = faces.lastOutcome, o.ok, FacesRerun.satisfies(have: o.choice, want: want) { satisfied = true }
                    else if faces.issue != nil { break }
                    // The run ended with no outcome: the person cancelled it (or it was replaced). Not restarted: the faces
                    // step fails closed below ("detection did not finish"), the blur stays pending.
                    else if faces.lastOutcome == nil { break }
                    continue
                }
                // A run with a weaker choice: stopped and started again with the template's (web `startRerun(..., restart)`).
                faces.cancelDetection()
            }
            let f = model.edit.faces
            if let a = f.analysis {
                if !f.blurOn { model.mutate(L.s("זהה פנים")) { $0.faces.blurOn = true } }
                if FacesRerun.satisfies(have: FacesDetectChoice.of(a), want: want) {
                    // The faces are known and found with enough: nothing to run.
                    faces.clearIssue()
                    satisfied = true
                    continue
                }
                faces.rerun(choice: want, mode: .add)
            } else {
                faces.startDetection(choice: want)
            }
            if faces.isRunning {
                let waited3 = await waitForRun(faces)
                if !waited3 { return }
                if let o = faces.lastOutcome, o.ok, FacesRerun.satisfies(have: o.choice, want: want) { satisfied = true }
                else if faces.issue != nil { break }
                else if faces.lastOutcome == nil { break }
            }
        }
        if cancelled { return }
        if !satisfied || !model.edit.faces.blurActive {
            // The detection the template asked for did not run to its end: never reported as done.
            r.failures.append(faces.issue != nil ? L.s("הפנים לא מטושטשות: זיהוי הפנים נכשל") : L.s("הזיהוי לא הסתיים: הפנים לא מטושטשות"))
        } else if faces.issue != nil {
            r.failures.append(L.s("זיהוי הפנים נכשל"))
        }
    }

    // MARK: Subtitles

    private func subsStep(_ r: inout TemplateRunResult) async {
        let session = SubsSessions.shared.session(for: model.projectID)
        session.touch(model)
        let store = session.store
        store.refresh()
        // The model and language by Android's rule; the panel's own choices are not touched.
        let speech = SubsTemplateSpeech.of(settings, store: store)
        let v = SubsTemplateSpeech.variant(speech.family, store: store)
        if session.recognition == nil && store.readyURL(v) == nil && !interactive {
            r.notes.append(L.s("הכתוביות לא נוצרו: %@", L.s("מודל זיהוי הדיבור לא הורד")))
            return
        }
        session.startForTemplate(model, variant: v, lang: speech.lang, translate: settings.translate,
                                 splitWords: settings.splitWords, splitChars: settings.splitChars)
        if session.consentFor != nil {
            // A model whose terms must be accepted: the person does that in the Subtitles tab.
            model.open(.subs)
            r.notes.append(L.s("הכתוביות לא נוצרו: %@", L.s("מודל זיהוי הדיבור לא הורד")))
            return
        }
        if session.downloadIsHeld {
            // The model waits for the answer about mobile data, or for a connection: the template goes on without
            // subtitles (the app's "model not ready" note). Nobody cancelled it.
            session.leaveHeldDownload()
            r.notes.append(L.s("הכתוביות לא נוצרו: %@", L.s("מודל זיהוי הדיבור לא הורד")))
            return
        }
        let done = await wait(.subtitles, progress: { session.progress }, until: { !session.isRunning || session.downloadIsHeld })
        if !done { return }
        if session.downloadIsHeld {
            // The connection dropped while the model was downloading: the same note, the template goes on.
            session.leaveHeldDownload()
            r.notes.append(L.s("הכתוביות לא נוצרו: %@", L.s("מודל זיהוי הדיבור לא הורד")))
            return
        }
        // Cancelled in the status strip: the whole template is cancelled with it (web runTemplate).
        if session.endedByCancel {
            cancelled = true
            return
        }
        recognized = session.finished
        // The template's line splitting, on the words of this run and before they are translated (Android `changeSplit`).
        if recognized && (settings.splitWords > 0 || settings.splitChars > 0) {
            let words = settings.splitWords, chars = settings.splitChars, duration = model.sourceDuration
            session.apply(model, L.s("חלוקת הכתוביות")) { SubsOps.regroup(&$0, maxWords: words, maxChars: chars, duration: duration) }
        }
        if session.interrupted {
            r.stepFailed = true
            r.notes.append(L.s("הכתוביות לא נוצרו: %@", L.s("הזיהוי נעצר ברקע")))
        } else if case .failed(let why) = session.stage {
            // No speech or no sound: a note on the video. No protective step here needs the words (BatchGate).
            if !session.nothingToRecognize { r.stepFailed = true }
            r.notes.append(L.s("הכתוביות לא נוצרו: %@", why))
            session.dismissError()
        } else if (model.edit.subs?.cues.isEmpty ?? true) {
            r.notes.append(L.s("לא נמצא דיבור בסרטון"))
        }
        // Only over the words of this run: after a recognition that failed, was cancelled or stopped, the subtitles the
        // project had before are not translated (web runTemplate: only the cues of a transcribe that succeeded).
        if TemplateTranslate.runsAfter(translate: settings.translate, recognized: session.finished,
                                       cues: model.edit.subs?.cues.count ?? 0) {
            await translateStep(&r, language: TemplateRunner.spokenLanguage(speech.lang))
        }
    }

    /// The language to translate from: the one the run decoded with; nil when it found it itself (the recognized one then).
    static func spokenLanguage(_ runLang: String) -> String? {
        return runLang == SubsLang.auto ? nil : TemplateSettings.languageName(runLang)
    }

    // MARK: Translation

    /// Web `translateCues` in `processVideo`: automatic target, a note when it can't be made, never a blocker.
    private func translateStep(_ r: inout TemplateRunResult, language: String?) async {
        let subs = model.edit.subsValue
        let ranges = model.edit.cutRanges
        let asks = interactive
        report(.translate, 0)
        let running = SubsActiveFlag()
        let task = Task { () async throws -> TemplateTranslate.Output in
            try await TemplateTranslate.run(
                subs: subs, cutRanges: ranges, language: language, interactive: asks,
                platformSupported: SubsTranslateJob.platformSupported,
                translator: SubsTranslateCoordinator.shared, status: SubsTranslatePlatform.status,
                progress: { [weak self] stage, p in
                    Task { @MainActor [weak self] in
                        guard running.isOn, let me = self, !me.cancelled else { return }
                        me.report(stage == .download ? .languagePack : .translate, p)
                    }
                })
        }
        translating = task
        let result = await task.result
        running.off()
        translating = nil
        if cancelled { return }
        guard case .success(let out) = result else { return }
        if let skip = out.skip {
            // (a failure of the run itself, not a rule: the batch makes the video again if the app was in the background)
            if skip == .failed { r.stepFailed = true }
            r.notes.append(TemplateTranslate.note(skip))
            return
        }
        // No line fits any more (the person undid "create subtitles" meanwhile): no empty undo step, which would drop Redo.
        if !TemplateTranslate.fitting(out.results, cutRanges: model.edit.cutRanges, in: model.edit.subsValue).isEmpty {
            let burn = settings.burn
            model.mutate(L.s("תרגם")) { e in
                var s = e.subsValue
                TemplateTranslate.apply(out.results, burn: burn, cutRanges: e.cutRanges, to: &s)
                e.subs = s
            }
        }
        if !out.skipped.isEmpty { r.notes.append(TemplateTranslate.skippedNote(out.skipped.count)) }
    }

    // MARK: Cuts

    private func cutsStep(_ r: inout TemplateRunResult) async {
        let s = settings
        let words = FeatureBridge.spokenWords(model.edit)
        var spans: [TimeSpan] = []
        if s.cutSilences {
            report(.cuts, 0)
            let url = model.videoURL
            let flag = cutFlag
            let wspans = words.map { CutSilence.wordSpan($0) }
            let minPause = Double(s.minPauseMs) / 1000
            let found: Result<[TimeSpan], Error> = await Task.detached(priority: .userInitiated) { () -> Result<[TimeSpan], Error> in
                do {
                    let db = try CutAudioLevel.envelope(url: url, progress: { _ in }, isCancelled: { flag.cancelled })
                    return .success(CutSilence.find(db: db, minPause: minPause, words: wspans))
                } catch {
                    return .failure(error)
                }
            }.value
            if cancelled { return }
            switch found {
            case .success(let list): spans += list
            case .failure(let why):
                // (no sound at all is how the video is, not a step that failed)
                if case CutSilenceError.noSound = why {} else { r.stepFailed = true }
                r.notes.append(L.s("אין סאונד בסרטון"))
            }
        }
        if s.cutFillers {
            // Only the words recognized in this run (web runTemplate).
            let heard = recognized ? words : []
            if heard.isEmpty {
                r.notes.append(L.s("אין כתוביות, אז לא נחתכו מילות מילוי"))
            } else {
                spans += CutSilence.fillerSpans(heard)
            }
        }
        if spans.isEmpty { return }
        let fps: Double? = model.fps
        let duration = model.sourceDuration
        let all = spans
        model.mutate(L.s("חיתוך")) { e in
            _ = CutOps.addMany(&e, all, fps: fps, duration: duration)
        }
    }

    // MARK: People (a background)

    private func peopleStep(_ r: inout TemplateRunResult) async {
        let ps = PictureSession.of(model)
        ps.findPeople()
        let done = await wait(.people, progress: { ps.progress }, until: { !ps.isRunning })
        if !done { return }
        if !PictureMaskStore.ready(model.edit) {
            // Never exported with the original background left in (the web's "no-masks").
            r.failures.append(L.s("הרקע של האנשים לא מוכן: אי אפשר לייצא"))
        }
    }

    // MARK: Stabilizing

    private func steadyStep(_ r: inout TemplateRunResult) async {
        let level = model.edit.steadyLevel
        if level <= 0 { return }
        // A measuring that failed before (the same video made again after an interruption) is measured afresh.
        SteadyEngine.shared.retry(model)
        let pid = model.projectID
        let key = SteadyEngine.storeKey(pid)
        var idle = 0
        let done = await wait(.steady, progress: { SteadyEngine.shared.progress(for: pid) }, until: {
            if SteadyStore.shared.isReady(key: key, level: level) { return true }
            if SteadyEngine.shared.phase(for: pid) == .failed { return true }
            // Neither measuring nor ready for a while: another editor took the engine.
            if SteadyEngine.shared.phase(for: pid) == .idle { idle += 1 } else { idle = 0 }
            return idle > 12
        })
        if !done { return }
        if !SteadyStore.shared.isReady(key: key, level: level) {
            // Not a privacy step: without the measure there is nothing to steady (the web's "steadying wasn't applied").
            SteadyEngine.shared.cancel(model)
            model.mutate(L.s("ייצוב")) { e in
                var c = e.cut ?? CutEdit()
                c.steady = 0
                e.cut = c
            }
            r.stepFailed = true
            r.notes.append(L.s("הייצוב לא הופעל"))
        }
    }

    // MARK: Sound

    private func soundStep(_ r: inout TemplateRunResult) async {
        guard AudioPlan.make(edit: model.edit, timeMap: model.timeMap).job != nil else { return }
        SoundCache.activeSource = model.videoURL
        let sound = model.sound
        var tries = 0
        var ok = false
        // The sound session notices the edit a moment after it is made: give it a moment before judging "idle".
        var grace = 0
        while grace < 12, !cancelled {
            if case .idle = sound.status { try? await Task.sleep(nanoseconds: 250_000_000); grace += 1 } else { break }
        }
        while !cancelled {
            let done = await wait(.sound, progress: { sound.isProcessing ? 0.5 : 1 }, until: { !sound.isProcessing })
            if !done { return }
            if case .ready = sound.status {
                ok = true
            } else if tries < 2 {
                tries += 1
                sound.retry()
                continue
            }
            break
        }
        if ok { return }
        if settings.voice != .none {
            // A voice change hides who speaks: never saved with the real voice.
            r.failures.append(L.s("עיבוד הקול נכשל, ולכן לא ניתן לייצא."))
        } else {
            // Only a cleanup: the video goes on with its own sound, said on the video (the web's note).
            model.mutate(L.s("ניקוי")) { e in
                var snd = e.soundValue
                snd.denoise = 0
                snd.enhance = false
                snd.loud = false
                e.soundValue = snd
            }
            r.stepFailed = true
            r.notes.append(L.s("עיבוד הסאונד נכשל, והסרטון יישמר עם הסאונד המקורי: %@", L.s("משהו השתבש")))
        }
    }
}
