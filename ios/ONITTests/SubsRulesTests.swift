import XCTest
import Combine
@testable import ONIT

/// "Continue", the speech model rules (Android TierDefault, fitSpeechModel), a download held by the network rule, and
/// the line edits' care for bleeped words.
@MainActor
final class SubsRulesTests: XCTestCase {

    private let gib: UInt64 = 1024 * 1024 * 1024

    private func v(_ pack: String) -> SubsVariant { SubsVariant.all.first { $0.packID == pack }! }

    /// A store whose models are three-byte files in a folder of its own; `installed` are there.
    private func models(installed: [String]) throws -> SubsModelStore {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("subs-models-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let packs = SubsVariant.all.map { variant in
            SubsPack(id: variant.packID, feature: nil, version: nil, licenceVersion: nil,
                     files: [SubsPackFile(name: variant.fileName, size: 3, url: "https://invalid.example/model")])
        }
        for p in installed {
            try Data([1, 2, 3]).write(to: dir.appendingPathComponent(v(p).fileName))
        }
        return SubsModelStore(registry: SubsRegistry(packs: packs), directory: dir)
    }

    private func makeEditor() async throws -> (EditorModel, ProjectStore, Project) {
        let clip = try await TestClip.make()
        let store = ProjectStore()
        let project = try await store.importVideo(from: clip, name: "subs-rules")
        let model = EditorModel(project: project, store: store, tasks: TaskCenter())
        return (model, store, project)
    }

    private func journal(_ key: String, _ variant: SubsVariant, lang: String) -> SubsJournal {
        SubsJournal(key: key, model: variant.fileName, modelSize: 3, lang: lang, totalMs: 1000,
                    constants: SubsChunkPlan.constants,
                    plan: SubsChunkPlan.plan(totalMs: 1000, env: nil), locked: "",
                    chunks: ["0": [SubsRawWord(startMs: 100, endMs: 300, text: "a")]], translateAfter: true)
    }

    /// Keeps the app's saved choices as they were.
    private func keepingDefaults(_ body: () async throws -> Void) async rethrows {
        let d = UserDefaults.standard
        let keys = ["subs.lang", "subs.family"]
        let old = keys.map { d.object(forKey: $0) }
        defer { for (k, value) in zip(keys, old) { d.set(value, forKey: k) } }
        try await body()
    }

    func testContinueUsesTheModelAndLanguageOfTheStoppedRun() async throws {
        try await keepingDefaults {
            let (model, store, project) = try await makeEditor()
            defer { store.delete(project.id) }
            let s = SubsSession(projectID: project.id)
            s.store = try models(installed: ["speech-he", "speech-any-small"])
            s.lang = "he"
            let small = v("speech-any-small")
            journal(project.id.uuidString, small, lang: "ar").write()
            s.refreshResumable()
            XCTAssertTrue(s.resumable)
            s.recognition = {
                try await Task.sleep(nanoseconds: 600_000_000_000)
                return SubsRunResult(words: [], cues: [], language: "ar")
            }
            s.resume(model)
            XCTAssertEqual(s.lastRun?.variant, small)
            XCTAssertEqual(s.lastRun?.lang, "ar")
            XCTAssertEqual(s.lang, "he", "the panel's choice is not touched")
            s.cancel()
            s.discardResume()
            model.close()
        }
    }

    func testAJournalWhoseModelWasDeletedOffersNothing() throws {
        let id = UUID()
        let s = SubsSession(projectID: id)
        s.store = try models(installed: [])
        journal(id.uuidString, v("speech-he"), lang: "he").write()
        s.refreshResumable()
        XCTAssertFalse(s.resumable)
        XCTAssertNil(SubsJournal.read(id.uuidString))
    }

    func testTheTranslateSwitchAsItIsAtTheEndDecides() {
        let own = SubsSession.Override(variant: v("speech-he"), lang: "he")
        var template = own
        template.fromTemplate = true
        template.translateAfter = true
        var continued = own
        continued.translateAfter = true
        XCTAssertFalse(SubsSession.translates(own: nil, switchOn: false))
        XCTAssertTrue(SubsSession.translates(own: nil, switchOn: true))
        XCTAssertFalse(SubsSession.translates(own: own, switchOn: false))
        XCTAssertFalse(SubsSession.translates(own: template, switchOn: true), "a template translates in its own step")
        XCTAssertTrue(SubsSession.translates(own: continued, switchOn: false), "a template's stopped run, continued")
    }

    func testATemplatesRunDoesNotChangeThePanelsChoices() async throws {
        try await keepingDefaults {
            let (model, store, project) = try await makeEditor()
            defer { store.delete(project.id) }
            let s = SubsSession(projectID: project.id)
            s.store = try models(installed: ["speech-he", "speech-any"])
            s.lang = "he"
            UserDefaults.standard.removeObject(forKey: "subs.family")
            let picked = s.familyPick
            s.recognition = {
                try await Task.sleep(nanoseconds: 600_000_000_000)
                return SubsRunResult(words: [], cues: [], language: "ar")
            }
            s.startForTemplate(model, variant: v("speech-any"), lang: "ar", translate: false)
            XCTAssertEqual(s.lastRun?.lang, "ar")
            s.cancel()
            XCTAssertEqual(s.lang, "he")
            XCTAssertEqual(UserDefaults.standard.string(forKey: "subs.lang"), "he")
            XCTAssertNil(UserDefaults.standard.string(forKey: "subs.family"))
            XCTAssertEqual(s.familyPick, picked)
            XCTAssertNil(s.pickedNow)
            model.close()
        }
    }

    func testARememberedHebrewModelStandsForAnotherLanguage() async throws {
        try await keepingDefaults {
            let s = SubsSession(projectID: UUID())
            s.store = try models(installed: ["speech-he", "speech-any"])
            s.lang = "ar"
            s.familyPick = nil
            XCTAssertEqual(s.family, .multilingual)
            s.familyPick = .hebrew
            XCTAssertEqual(s.family, .hebrew)
        }
    }

    /// The network rule holds the download: the session waits, and a template goes on without subtitles and says why.
    func testADownloadHeldByTheNetworkRule() async throws {
        try XCTSkipUnless(SubsRecognizerFactory.isAvailable)
        try await keepingDefaults {
            let (model, store, project) = try await makeEditor()
            defer { store.delete(project.id) }
            let held = try models(installed: [])
            held.net = { SubsNet.none }
            let s = SubsSessions.shared.session(for: project.id)
            s.store = held
            s.startForTemplate(model, variant: v("speech-he"), lang: "he", translate: false)
            XCTAssertEqual(s.stage, .downloading)
            XCTAssertTrue(s.downloadIsHeld)
            try await Task.sleep(nanoseconds: 900_000_000)
            XCTAssertEqual(s.stage, .downloading, "it keeps waiting")
            s.cancelDownload()

            var settings = TemplateSettings.neutral(hebrewUI: true)
            settings.blurOff = true
            settings.createSubs = true
            let r = await TemplateRunner(model: model, settings: settings, interactive: true).run()
            XCTAssertFalse(r.cancelled)
            XCTAssertTrue(r.notes.contains(L.s("הכתוביות לא נוצרו: %@", L.s("מודל זיהוי הדיבור לא הורד"))), "\(r.notes)")
            XCTAssertEqual(s.stage, .idle)
            for variant in SubsVariant.all { held.cancel(variant) }
            model.close()
        }
    }

    func testThePanelsModelFile() {
        let offered = [v("speech-he"), v("speech-he-q8")]
        let pick = SubsTierDefault.pick(.hebrew, userTier: nil, totalRAM: 6 * gib, i8mm: true, offered: offered) { $0.packID == "speech-he" }
        XCTAssertEqual(pick.variant, v("speech-he"))
        XCTAssertEqual(pick.offerFaster, v("speech-he-q8"))
        let fresh = SubsTierDefault.pick(.hebrew, userTier: nil, totalRAM: 6 * gib, i8mm: true, offered: offered) { _ in false }
        XCTAssertEqual(fresh.variant, v("speech-he-q8"))
        XCTAssertNil(fresh.offerFaster)
        let old = SubsTierDefault.pick(.hebrew, userTier: nil, totalRAM: 6 * gib, i8mm: false, offered: offered) { _ in false }
        XCTAssertEqual(old.variant, v("speech-he"))
        let chosen = SubsTierDefault.pick(.hebrew, userTier: .standard, totalRAM: 6 * gib, i8mm: true, offered: offered) { _ in false }
        XCTAssertEqual(chosen.variant, v("speech-he"))
        XCTAssertNil(chosen.offerFaster)
        // Too small a phone never runs the Accurate file, installed or not.
        XCTAssertEqual(SubsTierDefault.forBatch(.hebrew, totalRAM: 4 * gib, i8mm: true) { $0.packID == "speech-he-q8" }, v("speech-he"))
        XCTAssertEqual(SubsTierDefault.forBatch(.hebrew, totalRAM: 6 * gib, i8mm: false) { $0.packID == "speech-he-q8" }, v("speech-he-q8"))
    }

    func testATemplatesModelAndLanguage() {
        func choose(_ model: String?, _ code: String, he: Bool, any: Bool) -> SubsTemplateSpeech.Choice {
            SubsTemplateSpeech.choose(model: model, code: code, hebrewReady: he, multilingualReady: any)
        }
        XCTAssertEqual(choose(nil, "he", he: true, any: true), .init(family: .hebrew, lang: "he"))
        XCTAssertEqual(choose(nil, "he", he: false, any: true), .init(family: .multilingual, lang: "he"))
        XCTAssertEqual(choose("HEBREW", "auto", he: false, any: true), .init(family: .multilingual, lang: "he"))
        XCTAssertEqual(choose(nil, "en", he: true, any: false), .init(family: .hebrew, lang: "en"))
        // "auto" with no model is every language's model, whatever is installed.
        for (he, any) in [(true, true), (true, false), (false, true), (false, false)] {
            XCTAssertEqual(choose(nil, "auto", he: he, any: any), .init(family: .multilingual, lang: "auto"))
            XCTAssertEqual(choose(nil, "ar", he: he, any: any), .init(family: .multilingual, lang: "ar"))
        }
    }

    /// Android `speechModelFallbackOnlyWhenTheOtherModelCanDoTheJob`.
    func testTheOtherModelStandsInOnlyWhenItCanDoTheJob() throws {
        let onlyMulti = try models(installed: ["speech-any"])
        let onlyHebrew = try models(installed: ["speech-he"])
        let both = try models(installed: ["speech-he", "speech-any"])
        let none = try models(installed: [])
        func of(_ model: String, _ language: String?, _ store: SubsModelStore) -> SubsTemplateSpeech.Choice {
            SubsTemplateSpeech.of(TemplateSettings.apply(subsTemplate(model: model, language: language), to: bases().batch), store: store)
        }
        XCTAssertEqual(of("HEBREW", "he", onlyMulti), .init(family: .multilingual, lang: "he"))
        XCTAssertEqual(of("MULTILINGUAL", "en", onlyHebrew), .init(family: .multilingual, lang: "en"))
        XCTAssertEqual(of("MULTILINGUAL", "auto", onlyHebrew), .init(family: .multilingual, lang: "auto"))
        // "By the model" is "auto" for the multilingual one.
        XCTAssertEqual(of("MULTILINGUAL", nil, onlyHebrew), .init(family: .multilingual, lang: "auto"))
        XCTAssertEqual(of("MULTILINGUAL", "he", onlyHebrew), .init(family: .hebrew, lang: "he"))
        XCTAssertEqual(of("HEBREW", "he", onlyHebrew), .init(family: .hebrew, lang: "he"))
        XCTAssertEqual(of("HEBREW", "he", none), .init(family: .hebrew, lang: "he"))
        for store in [both, onlyMulti, none] {
            XCTAssertEqual(of("MULTILINGUAL", "auto", store), .init(family: .multilingual, lang: "auto"))
        }
    }

    func testAContinuedRunKeepsTheTemplatesSplit() async throws {
        try await keepingDefaults {
            let (model, store, project) = try await makeEditor()
            defer { store.delete(project.id) }
            let s = SubsSession(projectID: project.id)
            s.store = try models(installed: ["speech-he"])
            var j = journal(project.id.uuidString, v("speech-he"), lang: "he")
            j.translateAfter = false
            j.splitWords = 1
            j.write()
            s.recognition = {
                let w = [SubsWord(text: "alpha", start: 0.1, end: 0.4), SubsWord(text: "bravo", start: 0.45, end: 0.8)]
                return SubsRunResult(words: w, cues: Subs.wordsToCues(w, duration: 1, firstID: 1), language: "he")
            }
            s.resume(model)
            var n = 0
            while s.isRunning && n < 500 {
                try await Task.sleep(nanoseconds: 10_000_000)
                n += 1
            }
            XCTAssertTrue(s.finished)
            XCTAssertEqual(model.edit.subsValue.cues.count, 2)
            XCTAssertEqual(model.edit.subsValue.splitWords, 1)
            model.close()
        }
    }

    func testANewTemplateIsFaceBlurAndHebrewSubtitles() {
        let t = TemplateSettings.newTemplate(id: "x", name: "n")
        XCTAssertEqual(TemplateCategory.allCases.filter { t.includes($0) }, [.blur, .subs])
        XCTAssertEqual(t.subs?.model, "HEBREW")
    }

    // MARK: line edits and bleeped words

    private func twoLines() -> SubsEdit {
        var s = SubsEdit()
        let texts = ["alpha", "bravo", "charlie", "delta"]
        s.words = texts.enumerated().map { SubsWord(text: $0.element, start: Double($0.offset), end: Double($0.offset) + 0.8) }
        s.cues = [SubsCue(id: 1, start: 0, end: 1.8, text: "alpha bravo", wi: [0, 1]),
                  SubsCue(id: 2, start: 2, end: 3.8, text: "charlie delta", wi: [2, 3])]
        s.nextCueID = 3
        s.bleeped = [2]
        s.style.maskBleeped = true
        return s
    }

    private func shown(_ s: SubsEdit) -> String {
        let d = SubsDerived.of(s, cutRanges: [])
        return SubsOps.sorted(s).map { d.masked[$0.id] ?? $0.text }.joined(separator: " | ")
    }

    func testJoiningAndSplittingKeepTheBleepedWordHidden() {
        var s = twoLines()
        XCTAssertFalse(shown(s).contains("charlie"))
        XCTAssertFalse(SubsOps.mergePrevious(&s, cue: 1), "nothing before the first line")
        XCTAssertTrue(SubsOps.mergePrevious(&s, cue: 2))
        XCTAssertEqual(s.cues.count, 1)
        XCTAssertEqual(s.bleeped, [2])
        XCTAssertFalse(shown(s).contains("charlie"), shown(s))
        XCTAssertTrue(SubsOps.split(&s, cue: 1, at: "alpha bravo ".count, cutRanges: []))
        XCTAssertEqual(s.cues.count, 2)
        XCTAssertEqual(s.bleeped, [2])
        XCTAssertFalse(shown(s).contains("charlie"), shown(s))
    }

    func testSavingTheDialogKeepsWhatATranslationWasMadeFrom() {
        var s = twoLines()
        s.cues[1].tr = "old"
        s.cues[1].trm = "charlie delta"
        XCTAssertTrue(SubsTranslate.todo(s, cutRanges: []).again.contains(2), "made from the unmasked text")
        XCTAssertEqual(SubsTranslate.todo(s, cutRanges: []).missing, [1])
        XCTAssertTrue(SubsOps.setTexts(&s, cue: 2, text: "charlie delta!", translation: "old"))
        XCTAssertEqual(s.cues[1].trm, "charlie delta")
        XCTAssertEqual(s.cues[1].tr, "old")
    }

    // MARK: the store is quiet, and the offers are decided once

    func testARefreshThatChangesNothingPublishesNothing() throws {
        let store = try models(installed: ["speech-he"])
        var changes = 0
        let watch = store.objectWillChange.sink { changes += 1 }
        store.refresh()
        store.refresh()
        XCTAssertEqual(changes, 0)
        watch.cancel()
    }

    func testTheFreeSpaceIsNotReadAgainWhileADownloadWaits() throws {
        let s = SubsSession(projectID: UUID())
        let store = try models(installed: [])
        store.net = { SubsNet.none }
        s.store = store
        XCTAssertEqual(s.freeBytes(read: { 100 }), 100)
        XCTAssertEqual(s.freeBytes(read: { 90 }), 90, "nothing downloads: read again")
        store.download(v("speech-he"))
        XCTAssertEqual(s.freeBytes(read: { 1 }), 90)
        store.cancel(v("speech-he"))
        XCTAssertEqual(s.freeBytes(read: { 80 }), 80)
    }

    // MARK: a template's language

    func testTheSmallFastFileAloneIsNotAReadyModelForATemplate() throws {
        let fast = try models(installed: ["speech-any-small"])
        // No template runs the Fast file, so a Hebrew template asks for the Hebrew model, not for the large multilingual one.
        let choice = SubsTemplateSpeech.of(TemplateSettings.apply(subsTemplate(language: "he"), to: bases().batch), store: fast)
        XCTAssertEqual(choice, .init(family: .hebrew, lang: "he"))
    }

    /// A field as the editor has it, with `text` typed and not yet written.
    private func typing(_ text: String, into id: Int, _ session: SubsSession, _ model: EditorModel) -> UUID {
        let field = UUID()
        var draft = CueDraft(model.edit.subsValue.cues.first { $0.id == id }?.text ?? "")
        draft.text = text
        PendingTextEdits.shared.register(field) {
            guard let now = model.edit.subsValue.cues.first(where: { $0.id == id })?.text, let typed = draft.take(stored: now) else { return }
            PendingTextEdits.shared.write { session.apply(model, "text") { SubsOps.setText(&$0, cue: id, text: typed) } }
        }
        return field
    }

    func testTypedTextIsWrittenBeforeAnotherLineIsDeleted() async throws {
        let (model, store, project) = try await makeEditor()
        defer { store.delete(project.id) }
        let session = SubsSession(projectID: project.id)
        let start = twoLines()
        session.apply(model, "start") { $0 = start }
        let field = typing("typed", into: 1, session, model)
        defer { PendingTextEdits.shared.remove(field) }
        session.tryApply(model, "delete") { s in
            SubsOps.deleteCue(&s, cue: 2)
            return true
        }
        XCTAssertEqual(model.edit.subsValue.cues.map { $0.text }, ["typed"])
        model.undo()
        XCTAssertEqual(model.edit.subsValue.cues.map { $0.text }, ["typed", "charlie delta"], "the typed text is a step of its own")
        model.close()
    }

    func testTypedTextThatMayShowABleepedWordBlocksTheSrt() async throws {
        let (model, store, project) = try await makeEditor()
        defer { store.delete(project.id) }
        let session = SubsSession(projectID: project.id)
        let start = twoLines()
        session.apply(model, "start") { $0 = start }
        XCTAssertFalse(ExportSrt.blocked(model.edit))
        // The bleeped word is typed away: the mask can no longer tell what it hides.
        let field = typing("delta", into: 2, session, model)
        defer { PendingTextEdits.shared.remove(field) }
        PendingTextEdits.shared.flush()
        XCTAssertTrue(ExportSrt.blocked(model.edit))
        model.close()
    }

    func testAPairOfButtonsSitsSideBySideOnlyWhereBothNamesFit() {
        let side = PanelPairLayout.frames(ideals: [100, 90], width: 300, spacing: 8, rtl: false) { _, _ in 48 }
        XCTAssertEqual(side, [CGRect(x: 0, y: 0, width: 146, height: 48), CGRect(x: 154, y: 0, width: 146, height: 48)])
        let rtl = PanelPairLayout.frames(ideals: [100, 90], width: 300, spacing: 8, rtl: true) { _, _ in 48 }
        XCTAssertEqual(rtl.first?.minX, 154)
        let stacked = PanelPairLayout.frames(ideals: [200, 90], width: 300, spacing: 8, rtl: true) { _, _ in 48 }
        XCTAssertEqual(stacked, [CGRect(x: 0, y: 0, width: 300, height: 48), CGRect(x: 0, y: 56, width: 300, height: 48)])
    }

    private func subsTemplate(model: String? = nil, language: String? = nil) -> Template {
        var t = Template(id: "t", name: "t")
        var p = TemplateSubs()
        p.create = true
        p.model = model
        p.language = language
        t.subs = p
        return t
    }

    /// The editor's base (from the project) and the batch's (neutral).
    private func bases() -> (editor: TemplateSettings, batch: TemplateSettings) {
        let current = TemplateApply.current(of: EditModel(), export: ExportPrefs(), hebrewUI: true, ready: { _ in true })
        return (TemplateSession.speechBase(current, hebrewUI: true), TemplateSettings.neutral(hebrewUI: true))
    }

    func testALanguageWithoutAModelDoesNotBecomeHebrew() async throws {
        try await keepingDefaults {
            UserDefaults.standard.removeObject(forKey: "subs.lang")
            let current = TemplateApply.current(of: EditModel(), export: ExportPrefs(), hebrewUI: true, ready: { _ in true })
            XCTAssertEqual(current.speechModel, "HEBREW")
            let both = try models(installed: ["speech-he", "speech-any"])
            let onlyHebrew = try models(installed: ["speech-he"])
            for code in ["ar", "fa"] {
                let t = subsTemplate(language: code)
                for store in [both, onlyHebrew] {
                    for base in [current, bases().editor, bases().batch] {
                        let choice = SubsTemplateSpeech.of(TemplateSettings.apply(t, to: base), store: store)
                        XCTAssertEqual(choice, .init(family: .multilingual, lang: code))
                    }
                }
            }
            let named = TemplateSettings.apply(subsTemplate(model: "HEBREW", language: "ar"), to: current)
            XCTAssertEqual(SubsTemplateSpeech.of(named, store: onlyHebrew), .init(family: .multilingual, lang: "ar"))
            // A template that names neither: the same in the editor and in a batch.
            for store in [both, onlyHebrew, try models(installed: ["speech-any"])] {
                XCTAssertEqual(SubsTemplateSpeech.of(TemplateSettings.apply(subsTemplate(), to: bases().editor), store: store),
                               SubsTemplateSpeech.of(TemplateSettings.apply(subsTemplate(), to: bases().batch), store: store))
            }
        }
    }

    func testTheTranslationIsFromTheLanguageTheRunUsed() throws {
        let store = try models(installed: ["speech-he", "speech-any"])
        let s = TemplateSettings.apply(subsTemplate(model: "MULTILINGUAL"), to: bases().batch)
        let choice = SubsTemplateSpeech.of(s, store: store)
        XCTAssertEqual(choice.lang, "auto")
        var subs = twoLines()
        subs.language = "ar"
        XCTAssertNil(TemplateRunner.spokenLanguage(choice.lang))
        XCTAssertEqual(TemplateTranslate.source(language: TemplateRunner.spokenLanguage(choice.lang), subs: subs), "ar")
        XCTAssertEqual(TemplateTranslate.source(language: TemplateRunner.spokenLanguage("he"), subs: subs), "he")
    }

    // MARK: line splitting

    func testATemplatesLineSplittingIsAppliedAndKeepsTheBleep() async throws {
        let (model, store, project) = try await makeEditor()
        defer { store.delete(project.id) }
        let session = SubsSessions.shared.session(for: project.id)
        session.recognition = {
            let w = [SubsWord(text: "alpha", start: 0.1, end: 0.4), SubsWord(text: "bravo", start: 0.45, end: 0.8)]
            return SubsRunResult(words: w, cues: Subs.wordsToCues(w, duration: 1, firstID: 1), language: "en")
        }
        var settings = TemplateSettings.neutral(hebrewUI: true)
        settings.blurOff = true
        settings.createSubs = true
        _ = await TemplateRunner(model: model, settings: settings, interactive: false).run()
        XCTAssertEqual(model.edit.subsValue.cues.count, 1)
        model.mutate("bleep") { e in
            var s = e.subsValue
            s.bleeped = [1]
            s.style.maskBleeped = true
            e.subs = s
        }
        settings.splitWords = 1
        _ = await TemplateRunner(model: model, settings: settings, interactive: false).run()
        let subs = model.edit.subsValue
        XCTAssertEqual(subs.cues.count, 2)
        XCTAssertEqual(subs.bleeped, [1])
        XCTAssertFalse(shown(subs).contains("bravo"), shown(subs))
        XCTAssertEqual(subs.splitWords, 1)
        XCTAssertEqual(TemplateApply.current(of: model.edit, export: ExportPrefs(), hebrewUI: true, ready: { _ in true }).splitWords, 1)
        model.close()
    }

    // MARK: the dialog and a translation-only line

    func testAFieldThatWasNotTouchedIsNotWritten() {
        XCTAssertNil(SubsCueDialog.edited("old ", since: "old"))
        XCTAssertEqual(SubsCueDialog.edited("new", since: "old"), "new")
        var s = twoLines()
        s.cues[0].tr = "made meanwhile"
        s.cues[0].trm = "alpha bravo"
        XCTAssertTrue(SubsOps.setTexts(&s, cue: 1, text: "alpha bravo!", translation: nil))
        XCTAssertEqual(s.cues[0].tr, "made meanwhile")
        XCTAssertEqual(s.cues[0].trm, "alpha bravo")
    }

    func testATranslationOfALineWithNoTextIsHiddenWhileWordsAreBleeped() {
        var s = twoLines()
        s.cues[1].text = ""
        s.cues[1].wi = nil
        s.cues[1].tr = "charlie"
        XCTAssertFalse(SubsTranslate.trVisible(s.cues[1], masked: ""))
        XCTAssertTrue(SubsTranslate.trVisible(s.cues[1], masked: "", bleeps: false))
        for show in [SubsShow.tr, .both] {
            let out = SubsExported.cues(s, cutRanges: [], show: show)
            XCTAssertFalse(out.contains { $0.text.contains("charlie") || ($0.tr ?? "").contains("charlie") })
        }
        XCTAssertFalse(SubsExported.srtFiles(s, cutRanges: []).contains { $0.text.contains("charlie") })
    }
}
