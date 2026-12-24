import XCTest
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
        func choose(_ model: String?, _ code: String, he: Bool, any: Bool, app: Bool = true) -> SubsTemplateSpeech.Choice {
            SubsTemplateSpeech.choose(model: model, code: code, appIsHebrew: app, hebrewReady: he, multilingualReady: any)
        }
        XCTAssertEqual(choose(nil, "auto", he: true, any: true), .init(family: .hebrew, lang: "he"))
        XCTAssertEqual(choose(nil, "auto", he: true, any: false), .init(family: .hebrew, lang: "he"))
        XCTAssertEqual(choose(nil, "auto", he: false, any: true), .init(family: .multilingual, lang: "auto"))
        XCTAssertEqual(choose(nil, "auto", he: true, any: true, app: false), .init(family: .multilingual, lang: "auto"))
        XCTAssertEqual(choose(nil, "ar", he: true, any: false), .init(family: .multilingual, lang: "ar"))
        XCTAssertEqual(choose("HEBREW", "auto", he: false, any: true), .init(family: .multilingual, lang: "he"))
        XCTAssertEqual(choose("MULTILINGUAL", "he", he: true, any: false), .init(family: .hebrew, lang: "he"))
        XCTAssertEqual(choose(nil, "en", he: true, any: false), .init(family: .hebrew, lang: "en"))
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
}
