import XCTest
@testable import ONIT

/// Subtitles' translation: the web's pure helpers (fixtures/subs_translate.json, from ios/scripts/make_fixtures_subs_speak_translate.mjs)
/// and the PRIVACY rule with a fake translator: it never receives a bleeped word, and a translation not made from the masked text the
/// line shows now is hidden (preview, video and SRT files).
final class SubsTranslateTests: XCTestCase {

    private func fixture() throws -> [String: Any] { try TestResources.json("subs_translate") as! [String: Any] }

    /// Records every text it is asked to translate and answers "<to>:" + text.
    private final class Spy: SubsTranslating {
        var received: [[String]] = []
        var pairs: [String] = []
        func translate(_ texts: [String], from: String, to: String, progress: @escaping (SubsTranslateStage, Double) -> Void) async throws -> [String] {
            received.append(texts)
            pairs.append("\(from)>\(to)")
            progress(.download, 1)
            progress(.translate, 1)
            return texts.map { "\(to):" + $0 }
        }
        var all: [String] { received.flatMap { $0 } }
    }

    private func sample(bleeped: [Int] = [1], text: String = "hello Danny") -> SubsEdit {
        var s = SubsEdit()
        let t = ["hello", "Danny", "my", "friend"]
        s.words = t.enumerated().map { SubsWord(text: $0.element, start: Double($0.offset) * 0.5, end: Double($0.offset) * 0.5 + 0.45) }
        s.cues = [SubsCue(id: 1, start: 0, end: 1, text: text, wi: [0, 1]), SubsCue(id: 2, start: 1, end: 2, text: "my friend", wi: [2, 3])]
        s.bleeped = bleeped
        s.language = "en"
        s.reserveIDs()
        return s
    }

    // MARK: the web's helpers

    func testGuessLangAndAutoTargetMatchTheWeb() throws {
        let f = try fixture()
        for c in f["guess"] as! [[String: Any]] {
            XCTAssertEqual(SubsTranslate.guessLang(c["text"] as! String), c["lang"] as! String, c["text"] as! String)
        }
        for c in f["auto"] as! [[String: Any]] {
            XCTAssertEqual(SubsTranslate.autoTarget(c["from"] as! String), c["to"] as! String)
        }
    }

    func testShownTextAndTrVisibleMatchTheWeb() throws {
        let cases = try fixture()["shown"] as! [[String: Any]]
        XCTAssertGreaterThan(cases.count, 200)
        for c in cases {
            let o = c["cue"] as! [String: Any]
            var cue = SubsCue(id: 1, start: 0, end: 1, text: o["text"] as! String)
            cue.tr = o["tr"] as? String
            cue.trm = o["trm"] as? String
            let masked = c["masked"] as! String
            let show: SubsShow? = (c["show"] as? String).flatMap { SubsShow(rawValue: $0) }
            let maskOn = c["maskOn"] as! Bool
            let what = "\(o) masked \(masked) show \(String(describing: show)) mask \(maskOn)"
            XCTAssertEqual(SubsTranslate.shownText(cue, text: masked, show: show, maskOn: maskOn), c["shown"] as! String, what)
            XCTAssertEqual(SubsTranslate.trVisible(cue, masked: masked), c["visible"] as! Bool, what)
        }
    }

    func testMergingKeepsTheTranslationSourcesLikeTheWeb() throws {
        for c in try fixture()["merge"] as! [[String: Any]] {
            func cue(_ any: Any?) -> SubsCue {
                let o = any as! [String: Any]
                var x = SubsCue(id: Fixture.i(o["id"]), start: Fixture.d(o["start"]), end: Fixture.d(o["end"]), text: o["text"] as! String,
                                wi: (o["wi"] as? [NSNumber])?.map { $0.intValue })
                x.tr = o["tr"] as? String
                x.trm = o["trm"] as? String
                return x
            }
            let m = SubsAlign.mergeCues(cue(c["a"]), cue(c["b"]))
            let want = c["merged"] as! [String: Any]
            XCTAssertEqual(m.text, want["text"] as? String)
            XCTAssertEqual(m.tr, want["tr"] as? String)
            XCTAssertEqual(m.trm, want["trm"] as? String)
            XCTAssertEqual(m.end, Fixture.d(want["end"]))
        }
    }

    func testTheTextsTheCardSendsMatchTheWeb() throws {
        for c in try fixture()["sent"] as! [[String: Any]] {
            let name = c["name"] as! String
            var s = SubsEdit()
            s.words = SubsRepo.words(c["words"])
            s.cues = (c["cues"] as! [[String: Any]]).map { SubsRepo.cue($0, id: Fixture.i($0["id"])) }
            s.bleeped = (c["bleeped"] as! [NSNumber]).map { $0.intValue }
            XCTAssertEqual(SubsAlign.orphansOf(s.cues, s.bleepedSet), (c["orphans"] as! [NSNumber]).map { $0.intValue }, name)
            XCTAssertEqual(SubsTranslate.webInputs(s, maskOn: true), c["maskedOn"] as! [String], name)
            XCTAssertEqual(SubsTranslate.webInputs(s, maskOn: false), c["maskedOff"] as! [String], name)
            // The app sends the masked text whatever the switch says, in the web's order; a line the mask cannot vouch for is left out.
            let (items, skipped) = SubsTranslate.inputs(s, cutRanges: [])
            let order = (c["order"] as! [NSNumber]).map { $0.intValue }
            let warned = SubsDerived.of(s, cutRanges: []).warned
            XCTAssertEqual(items.map { $0.id } + skipped, order.filter { !warned.contains($0) } + order.filter { warned.contains($0) }, name)
            let masked = c["maskedOn"] as! [String]
            for it in items { XCTAssertEqual(it.text, masked[order.firstIndex(of: it.id)!], name) }
        }
    }

    func testLanguageChoiceAndRouting() {
        XCTAssertEqual(SubsTranslate.target(from: "he", pick: nil), "en")
        XCTAssertEqual(SubsTranslate.target(from: "en", pick: nil), "he")
        XCTAssertEqual(SubsTranslate.target(from: "he", pick: "ar"), "ar")
        XCTAssertEqual(SubsTranslate.target(from: "he", pick: "he"), "en", "the source itself is automatic")
        XCTAssertEqual(SubsTranslate.target(from: "he", pick: "xx"), "en")
        var s = SubsEdit()
        s.cues = [SubsCue(id: 1, start: 0, end: 1, text: "שלום")]
        XCTAssertEqual(SubsTranslate.sourceLanguage(s), "he")
        s.language = "fa"
        XCTAssertEqual(SubsTranslate.sourceLanguage(s), "fa")
        // A pair the device translates directly, one through English, one it cannot (Persian may be missing on iOS).
        let direct: (String, String) -> SubsPairStatus = { _, _ in .supported }
        XCTAssertEqual(SubsTranslate.route(from: "he", to: "ar", status: direct)?.count, 1)
        XCTAssertEqual(SubsTranslate.route(from: "he", to: "he", status: direct)?.count, 0)
        let viaEnglish: (String, String) -> SubsPairStatus = { a, b in (a == "en" || b == "en") ? .installed : .unsupported }
        let two = SubsTranslate.route(from: "he", to: "ar", status: viaEnglish)
        XCTAssertEqual(two?.map { "\($0.0)>\($0.1)" }, ["he>en", "en>ar"])
        let noPersian: (String, String) -> SubsPairStatus = { a, b in (a == "fa" || b == "fa") ? .unsupported : .supported }
        XCTAssertNil(SubsTranslate.route(from: "he", to: "fa", status: noPersian))
        XCTAssertNil(SubsTranslate.route(from: "fa", to: "en", status: noPersian))
        XCTAssertNotNil(SubsTranslate.route(from: "he", to: "en", status: { _, _ in .unknown }), "unknown is tried")
    }

    // MARK: PRIVACY: what the translator receives

    func testTheTranslatorNeverReceivesABleepedWord() async throws {
        for maskOn in [true, false] {
            var s = sample()
            s.style.maskBleeped = maskOn
            let (items, skipped) = SubsTranslate.inputs(s, cutRanges: [])
            XCTAssertTrue(skipped.isEmpty)
            let spy = Spy()
            let out = try await SubsTranslate.translate(items, steps: [("en", "he")], translator: spy) { _, _ in }
            XCTAssertEqual(spy.all, ["hello ****", "my friend"], "mask \(maskOn)")
            XCTAssertFalse(spy.all.contains { $0.contains("Danny") })
            XCTAssertEqual(out[0].source, "hello ****")
            XCTAssertEqual(out[0].tr, "he:hello ****")
        }
    }

    func testThroughEnglishNothingBleepedReachesAnyStep() async throws {
        let s = sample()
        let spy = Spy()
        _ = try await SubsTranslate.translate(SubsTranslate.inputs(s, cutRanges: []).items, steps: [("he", "en"), ("en", "ar")], translator: spy) { _, _ in }
        XCTAssertEqual(spy.pairs, ["he>en", "en>ar"])
        XCTAssertFalse(spy.all.contains { $0.contains("Danny") })
    }

    func testALineTheMaskCannotVouchForIsNotTranslated() async throws {
        // The bleeped word ("hello") was edited away and another typed: the mask cannot tell what it hides (the export is blocked too).
        let s = sample(bleeped: [0], text: "Danny")
        XCTAssertTrue(SubsDerived.of(s, cutRanges: []).warned.contains(1))
        let (items, skipped) = SubsTranslate.inputs(s, cutRanges: [])
        XCTAssertEqual(skipped, [1])
        XCTAssertEqual(items.map { $0.id }, [2])
        let spy = Spy()
        _ = try await SubsTranslate.translate(items, steps: [("en", "he")], translator: spy) { _, _ in }
        XCTAssertEqual(spy.all, ["my friend"])
    }

    func testBlankLinesAreNotSentAndStayBlank() async throws {
        var s = sample(bleeped: [])
        s.cues[0].text = "  "
        let spy = Spy()
        let out = try await SubsTranslate.translate(SubsTranslate.inputs(s, cutRanges: []).items, steps: [("en", "he")], translator: spy) { _, _ in }
        XCTAssertEqual(spy.all, ["my friend"])
        XCTAssertEqual(out[0].tr, "")
        XCTAssertEqual(out[1].tr, "he:my friend")
    }

    func testAShortAnswerFails() async {
        struct Short: SubsTranslating {
            func translate(_ texts: [String], from: String, to: String, progress: @escaping (SubsTranslateStage, Double) -> Void) async throws -> [String] { [] }
        }
        do {
            _ = try await SubsTranslate.translate(SubsTranslate.inputs(sample(), cutRanges: []).items, steps: [("en", "he")], translator: Short()) { _, _ in }
            XCTFail("a translator that loses lines must fail")
        } catch {
            XCTAssertEqual(error as? SubsTranslateError, .failed("count"))
        }
    }

    func testProgressRunsThroughTheSteps() async throws {
        var seen: [Double] = []
        _ = try await SubsTranslate.translate(SubsTranslate.inputs(sample(), cutRanges: []).items, steps: [("he", "en"), ("en", "ar")], translator: Spy()) { st, p in
            if st == .translate { seen.append(p) }
        }
        XCTAssertEqual(seen, [0.5, 1])
    }

    // MARK: PRIVACY: what shows

    private func translated(_ s: SubsEdit) async throws -> SubsEdit {
        var out = s
        let items = SubsTranslate.inputs(s, cutRanges: []).items
        let res = try await SubsTranslate.translate(items, steps: [("en", "he")], translator: Spy()) { _, _ in }
        var by: [Int: SubsTranslation] = [:]
        for (k, it) in items.enumerated() { by[it.id] = res[k] }
        SubsTranslate.apply(by, to: &out)
        return out
    }

    func testATranslationMadeFromTheMaskedTextShows() async throws {
        let s = try await translated(sample())
        XCTAssertEqual(s.style.show, .both, "the first translation shows beside the text")
        XCTAssertEqual(s.cues[0].trm, "hello ****")
        XCTAssertFalse(SubsTranslate.hidden(s, s.cues[0], cutRanges: []))
        let shown = SubsExported.cues(s, cutRanges: [])
        XCTAssertEqual(shown[0].text, "hello ****")
        XCTAssertEqual(shown[0].tr, "he:hello ****")
        var only = s
        only.style.show = .tr
        XCTAssertEqual(SubsExported.cues(only, cutRanges: [])[0].text, "he:hello ****")
    }

    func testAStaleTranslationIsHiddenEverywhere() async throws {
        var s = try await translated(sample())
        // The text was edited after translating: what the line shows now is not what the translation was made from.
        s.cues[0].text = "hi Danny"
        XCTAssertNotEqual(SubsDerived.of(s, cutRanges: []).masked[1], "hello ****")
        XCTAssertTrue(SubsTranslate.hidden(s, s.cues[0], cutRanges: []))
        for mode in [SubsShow.both, .tr] {
            s.style.show = mode
            let first = SubsExported.cues(s, cutRanges: []).first!
            XCTAssertNil(first.tr, "mode \(mode)")
            XCTAssertFalse(first.text.hasPrefix("he:"), "the translation is not drawn in \(mode)")
        }
        // The SRT files carry no translation file for it either.
        let files = SubsExported.srtFiles(s, cutRanges: [])
        XCTAssertFalse(files.contains { $0.text.contains("he:hello") }, "hidden in the SRT")
        XCTAssertTrue(files.contains { $0.text.contains("he:my friend") }, "the other line's translation is still in a file")
    }

    func testMoreBleepsAfterTranslatingHideTheTranslation() async throws {
        var s = try await translated(sample(bleeped: []))
        XCTAssertEqual(s.cues[0].trm, "hello Danny")
        XCTAssertFalse(SubsTranslate.hidden(s, s.cues[0], cutRanges: []))
        XCTAssertNotNil(SubsExported.cues(s, cutRanges: [])[0].tr)
        // "Danny" is bleeped afterwards: the translation (made from the unmasked text) may carry him.
        s.bleeped = [1]
        XCTAssertTrue(SubsTranslate.hidden(s, s.cues[0], cutRanges: []))
        XCTAssertNil(SubsExported.cues(s, cutRanges: [])[0].tr)
        XCTAssertTrue(SubsExported.srtFiles(s, cutRanges: []).allSatisfy { !$0.text.contains("he:hello Danny") })
        // The other line is untouched.
        XCTAssertNotNil(SubsExported.cues(s, cutRanges: [])[1].tr)
    }

    func testATranslationTypedByHandIsHiddenOverBleepedWordsOnly() {
        var s = sample()
        SubsOps.addEmptyTranslations(&s)
        XCTAssertTrue(SubsTranslate.has(s))
        SubsOps.setTranslation(&s, cue: 1, text: "שלום דני")
        SubsOps.setTranslation(&s, cue: 2, text: "החבר שלי")
        s.style.show = .both
        XCTAssertTrue(SubsTranslate.hidden(s, s.cues[0], cutRanges: []), "typed by hand over a bleeped word: hidden")
        XCTAssertFalse(SubsTranslate.hidden(s, s.cues[1], cutRanges: []))
        let shown = SubsExported.cues(s, cutRanges: [])
        XCTAssertNil(shown[0].tr)
        XCTAssertEqual(shown[1].tr, "החבר שלי", "a line with no bleeped word shows what was typed")
        // With the mask switched off the video shows the words as said, and so the translation.
        s.style.maskBleeped = false
        XCTAssertEqual(SubsExported.cues(s, cutRanges: [])[0].tr, "שלום דני")
    }

    func testAPartlyCutLineLosesItsTranslation() async throws {
        let s = try await translated(sample(bleeped: []))
        let out = SubsExported.cues(s, cutRanges: [TimeSpan(start: 0.5, end: 0.95)])
        XCTAssertEqual(out[0].text, "hello")
        XCTAssertNil(out[0].tr)
    }

    // MARK: SRT files

    func testTheSrtFilesAreOnePerLanguage() async throws {
        let s = try await translated(sample(bleeped: []))
        let files = SubsExported.srtFiles(s, cutRanges: [])
        XCTAssertEqual(files.count, 2)
        XCTAssertEqual(files[0].tag, "en")
        XCTAssertTrue(files[0].text.contains("hello Danny"))
        XCTAssertFalse(files[0].text.contains("he:"))
        XCTAssertTrue(files[1].text.contains("he:hello Danny"))
        XCTAssertEqual(files[1].tag, "en2", "two files of one script get distinct names (the stub's translation is Latin letters)")
        // Without a translation: one file.
        var plain = s
        SubsOps.deleteTranslations(&plain)
        XCTAssertEqual(SubsExported.srtFiles(plain, cutRanges: []).count, 1)
        XCTAssertEqual(plain.style.show, .src)
        XCTAssertFalse(SubsTranslate.has(plain))
        XCTAssertNil(plain.cues[0].trm)
    }

    func testTheUnmaskedCopyHasEveryWordAndEveryTranslation() async throws {
        let s = try await translated(sample())
        let files = SubsExported.srtFilesUnmasked(s)
        XCTAssertEqual(files.count, 2)
        XCTAssertTrue(files[0].text.contains("Danny"))
        XCTAssertTrue(files[1].text.contains("he:hello ****"))
    }

    // MARK: the edit

    func testTranslationFieldsRoundTripAndAnOldProjectLoads() throws {
        var s = sample()
        s.cues[0].tr = "שלום"
        s.cues[0].trm = "hello ****"
        s.style.show = .both
        var e = EditModel()
        e.subs = s
        let back = try JSONDecoder().decode(EditModel.self, from: JSONEncoder().encode(e))
        XCTAssertEqual(back, e)
        XCTAssertEqual(back.subs?.cues[0].trm, "hello ****")
        let old = try JSONDecoder().decode(SubsEdit.self, from: Data(#"{"cues":[{"id":1,"start":0,"end":1,"text":"a","tr":"b"}]}"#.utf8))
        XCTAssertEqual(old.cues[0].tr, "b")
        XCTAssertNil(old.cues[0].trm)
    }

    func testOnOldIOSTheJobSaysTranslationNeedsIOS18() {
        if #available(iOS 18.0, *) {
            XCTAssertTrue(SubsTranslateJob.platformSupported)
        } else {
            XCTAssertFalse(SubsTranslateJob.platformSupported)
        }
        XCTAssertEqual(L.s("תרגום זמין מ-iOS 18", in: .en), "Translation needs iOS 18")
    }
}
