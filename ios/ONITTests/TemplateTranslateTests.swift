import XCTest
@testable import ONIT

/// A template's translation (TemplateTranslate): the languages (web `translateCues`, fixtures/subs_translate.json), when it
/// runs or is skipped, the PRIVACY rule with a fake translator, what is kept, and the request queue's decisions.
final class TemplateTranslateTests: XCTestCase {

    private final class Spy: SubsTranslating {
        var received: [String] = []
        var pairs: [String] = []
        var failure: Error? = nil
        func translate(_ texts: [String], from: String, to: String, progress: @escaping (SubsTranslateStage, Double) -> Void) async throws -> [String] {
            if let f = failure { throw f }
            received += texts
            pairs.append("\(from)>\(to)")
            return texts.map { "\(to):" + $0 }
        }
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

    private func run(_ s: SubsEdit, _ spy: Spy, interactive: Bool = true, supported: Bool = true,
                     pair: SubsPairStatus = .installed) async throws -> TemplateTranslate.Output {
        return try await TemplateTranslate.run(subs: s, cutRanges: [], language: "english", interactive: interactive,
                                               platformSupported: supported, translator: spy, status: { _, _ in pair },
                                               progress: { _, _ in })
    }

    func testTheLanguagesMatchTheWeb() throws {
        let f = try TestResources.json("subs_translate") as! [String: Any]
        for c in f["template"] as! [[String: Any]] {
            var s = SubsEdit()
            s.cues = [SubsCue(id: 1, start: 0, end: 1, text: c["text"] as! String)]
            let from = TemplateTranslate.source(language: c["spoken"] as? String, subs: s)
            XCTAssertEqual(from, c["from"] as! String)
            XCTAssertEqual(SubsTranslate.autoTarget(from), c["to"] as! String)
        }
    }

    func testTheTranslatorNeverReceivesABleepedWord() async throws {
        for maskOn in [true, false] {
            var s = sample()
            s.style.maskBleeped = maskOn
            let spy = Spy()
            let out = try await run(s, spy)
            XCTAssertNil(out.skip)
            XCTAssertEqual(spy.received, ["hello ****", "my friend"])
            XCTAssertEqual(spy.pairs, ["en>he"])
            XCTAssertEqual(out.results[1]?.source, "hello ****")
        }
    }

    func testALineTheMaskCannotVouchForIsLeftOut() async throws {
        let spy = Spy()
        let out = try await run(sample(bleeped: [0], text: "Danny"), spy)
        XCTAssertEqual(out.skipped, [1])
        XCTAssertNil(out.results[1])
        XCTAssertEqual(spy.received, ["my friend"])
    }

    func testWhenTheStepIsSkipped() async throws {
        let spy = Spy()
        let old = try await run(sample(), spy, supported: false)
        XCTAssertEqual(old.skip, .needsNewerOS)
        let none = try await run(sample(), spy, pair: .unsupported)
        XCTAssertEqual(none.skip, .unavailable)
        let batch = try await run(sample(), spy, interactive: false, pair: .supported)
        XCTAssertEqual(batch.skip, .notDownloaded)
        let slow = try await run(sample(), spy, interactive: false, pair: .unknown)
        XCTAssertEqual(slow.skip, .failed)
        XCTAssertTrue(spy.received.isEmpty, "nothing is sent when the step is skipped")
        // In the editor the system can ask to download the pack.
        let editor = try await run(sample(), spy, pair: .supported)
        XCTAssertNil(editor.skip)
        spy.failure = SubsTranslateError.failed("x")
        let failed = try await run(sample(), spy)
        XCTAssertEqual(failed.skip, .failed)
        XCTAssertTrue(failed.results.isEmpty)
    }

    /// A translator that never answers must not hold a batch.
    func testABatchGivesUpOnATranslationThatReportsNoProgress() async throws {
        final class Hung: SubsTranslating {
            func translate(_ texts: [String], from: String, to: String, progress: @escaping (SubsTranslateStage, Double) -> Void) async throws -> [String] {
                try await Task.sleep(nanoseconds: 600_000_000_000)
                return texts
            }
        }
        let out = try await TemplateTranslate.run(subs: sample(), cutRanges: [], language: "english", interactive: false,
                                                  platformSupported: true, translator: Hung(), status: { _, _ in .installed },
                                                  progress: { _, _ in }, stallLimit: 3, stallTick: 10_000_000, app: AppFront())
        XCTAssertEqual(out.skip, .failed)
        XCTAssertTrue(out.results.isEmpty)
    }

    func testARunThatReturnedNothingIsMadeAgain() {
        var q = SubsTranslateQueue()
        let (host, a) = (UUID(), UUID())
        q.hostAppeared(host)
        q.add(a)
        let first = q.trigger(for: host)!
        XCTAssertFalse(q.requeue(first), "not taken")
        XCTAssertTrue(q.take(host: host, key: first))
        XCTAssertTrue(q.requeue(first))
        let again = q.trigger(for: host)!
        XCTAssertEqual(again.ticket, a)
        XCTAssertNotEqual(again, first)
        XCTAssertTrue(q.take(host: host, key: again))
        XCTAssertFalse(q.requeue(first), "an old run changes nothing")
        XCTAssertTrue(q.complete(again))
    }

    func testEverySkipHasANote() {
        let skips: [TemplateTranslate.Skip] = [.needsNewerOS, .unavailable, .notDownloaded, .nothingToTranslate, .failed]
        for s in skips { XCTAssertFalse(TemplateTranslate.note(s).isEmpty) }
        let was = L.current
        L.current = .en
        defer { L.current = was }
        for note in skips.map({ TemplateTranslate.note($0) }) + [TemplateTranslate.skippedNote(1), TemplateTranslate.skippedNote(2)] {
            XCTAssertFalse(note.isEmpty)
            XCTAssertNil(note.range(of: "[\u{0590}-\u{05FF}]", options: .regularExpression), "no English: \(note)")
        }
    }

    /// The coordinator: a request that failed after a visit to the background is made again, and then answered.
    @MainActor
    func testARequestThatFailedAfterTheBackgroundIsTriedAgain() async throws {
        let c = SubsTranslateCoordinator()
        let host = UUID()
        c.hostAppeared(host)
        @MainActor func taken() async -> SubsTranslateQueue.Key? {
            var n = 0
            while c.queue.trigger(for: host) == nil && n < 500 {
                try? await Task.sleep(nanoseconds: 10_000_000)
                n += 1
            }
            guard let key = c.queue.trigger(for: host), c.take(host: host, key: key) != nil else { return nil }
            return key
        }
        let job = Task { try await c.translate(["a"], from: "he", to: "en", progress: { _, _ in }) }
        let found = await taken()
        let first = try XCTUnwrap(found)
        AppFront.shared.set(background: true)
        AppFront.shared.set(background: false)
        c.complete(first, .failure(SubsTranslateError.failed("x")))
        let next = await taken()
        let second = try XCTUnwrap(next)
        XCTAssertNotEqual(second.ticket, first.ticket)
        c.complete(second, .success(["A"]))
        let out = try await job.value
        XCTAssertEqual(out, ["A"])
    }

    func testApplyFollowsTheBurnedInLanguageAndKeepsWhatWasTyped() async throws {
        let out = try await run(sample(), Spy())
        for (burn, show) in [(TemplateBurn.original, SubsShow.src), (.translated, .tr), (.both, .both)] {
            var s = sample()
            TemplateTranslate.apply(out.results, burn: burn, cutRanges: [], to: &s)
            XCTAssertEqual(s.style.show, show)
            XCTAssertEqual(s.cues[0].trm, "hello ****")
        }
        var typed = sample()
        typed.cues[1].tr = "typed"
        typed.cues[0].text = "hi Danny"
        TemplateTranslate.apply(out.results, burn: .both, cutRanges: [], to: &typed)
        XCTAssertEqual(typed.cues[1].tr, "typed")
        XCTAssertNil(typed.cues[0].tr, "the text changed since it was sent")
        // Bleeped since it was sent: what is kept must not show.
        var more = sample(bleeped: [1, 3])
        TemplateTranslate.apply(out.results, burn: .both, cutRanges: [], to: &more)
        XCTAssertNil(more.cues[1].tr)
    }

    /// The runner makes no undo step when nothing fits (the person undid "create subtitles" while the translation ran).
    func testNothingFitsOnceTheLinesAreGoneOrChanged() async throws {
        let out = try await run(sample(), Spy())
        XCTAssertEqual(TemplateTranslate.fitting(out.results, cutRanges: [], in: sample()).count, 2)
        XCTAssertTrue(TemplateTranslate.fitting(out.results, cutRanges: [], in: SubsEdit()).isEmpty)
        var changed = sample()
        changed.cues[0].text = "hi Danny"
        changed.cues[1].tr = "typed"
        XCTAssertTrue(TemplateTranslate.fitting(out.results, cutRanges: [], in: changed).isEmpty)
    }

    func testTheSwitchLeavesTheTranslationOutOfOneRun() {
        var t = Template(id: "t", name: "t")
        t.subs = TemplateSubs()
        t.subs?.create = true
        t.subs?.translate = true
        XCTAssertTrue(t.translates)
        XCTAssertEqual(t.translating(true), t)
        XCTAssertEqual(t.translating(false).subs?.translate, false)
        t.subs?.create = false
        XCTAssertFalse(t.translates)
    }

    // MARK: the request queue

    func testTheHostThatAppearedLastRunsOneRequestAtATime() {
        var q = SubsTranslateQueue()
        let (root, cover, a, b) = (UUID(), UUID(), UUID(), UUID())
        q.add(a)
        q.add(b)
        XCTAssertNil(q.trigger(for: root), "no host yet")
        q.hostAppeared(root)
        q.hostAppeared(cover)
        XCTAssertNil(q.trigger(for: root))
        let key = q.trigger(for: cover)!
        XCTAssertEqual(key.ticket, a)
        XCTAssertTrue(q.take(host: cover, key: key))
        XCTAssertNil(q.trigger(for: cover), "one at a time")
        XCTAssertTrue(q.complete(key))
        XCTAssertEqual(q.trigger(for: cover)?.ticket, b)
    }

    func testAHostThatGoesAwayDoesNotDropTheRequest() {
        var q = SubsTranslateQueue()
        let (root, cover, a) = (UUID(), UUID(), UUID())
        q.hostAppeared(root)
        q.hostAppeared(cover)
        q.add(a)
        let first = q.trigger(for: cover)!
        XCTAssertTrue(q.take(host: cover, key: first))
        q.hostGone(cover)
        let again = q.trigger(for: root)!
        XCTAssertEqual(again.ticket, a)
        XCTAssertNotEqual(again, first)
        XCTAssertFalse(q.complete(first), "the old run's answer is ignored")
        XCTAssertTrue(q.take(host: root, key: again))
        XCTAssertTrue(q.complete(again))
    }

    func testInTheBackgroundNothingStartsAndARunIsMadeAgain() {
        var q = SubsTranslateQueue()
        let (host, a) = (UUID(), UUID())
        q.hostAppeared(host)
        q.add(a)
        let first = q.trigger(for: host)!
        XCTAssertTrue(q.take(host: host, key: first))
        q.suspend()
        XCTAssertNil(q.trigger(for: host))
        XCTAssertFalse(q.complete(first))
        q.resume()
        let again = q.trigger(for: host)!
        XCTAssertEqual(again.ticket, a)
        XCTAssertNotEqual(again, first)
        q.remove(a)
        XCTAssertNil(q.trigger(for: host))
    }

    /// A recognition that failed or was cancelled leaves the project's older subtitles alone: they are not translated.
    func testOlderSubtitlesAreNotTranslatedAfterARecognitionThatDidNotFinish() {
        XCTAssertTrue(TemplateTranslate.runsAfter(translate: true, recognized: true, cues: 3))
        XCTAssertFalse(TemplateTranslate.runsAfter(translate: true, recognized: false, cues: 3))
        XCTAssertFalse(TemplateTranslate.runsAfter(translate: true, recognized: true, cues: 0))
        XCTAssertFalse(TemplateTranslate.runsAfter(translate: false, recognized: true, cues: 3))
    }
}
