import XCTest
@testable import ONIT

/// The projects list's grouping and texts, and the mobile-data rule (the same decisions as Android's NetworkPolicy).
final class HomeSettingsTests: XCTestCase {
    private func project(_ t: Double, batch: ProjectBatch? = nil) -> Project {
        var p = Project(id: UUID(), name: "p\(Int(t))", created: Date(timeIntervalSince1970: t), modified: Date(timeIntervalSince1970: t),
                        videoFile: "v.mov", duration: 1, width: 2, height: 2, edit: EditModel(), export: ExportPrefs())
        p.batch = batch
        return p
    }

    func testABatchIsOneFolderOrderedByItsNewestProject() {
        let b = ProjectBatch(id: UUID(), name: "", at: Date(timeIntervalSince1970: 100))
        let entries = ProjectGroups.group([project(50, batch: b), project(20), project(10, batch: b), project(30)])
        XCTAssertEqual(entries.count, 3)
        guard case .folder(let id, let items) = entries[0] else { return XCTFail("the folder first") }
        XCTAssertEqual(id, b.id)
        XCTAssertEqual(items.map { $0.name }, ["p10", "p50"])
    }

    func testFolderNameIsTheGivenOneElseTheDayAndTime() {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(identifier: "UTC")!
        let at = Date(timeIntervalSince1970: 1_797_863_280)   // 2026-12-21 14:28 UTC
        let b = ProjectBatch(id: UUID(), name: "", at: at)
        XCTAssertEqual(ProjectGroups.folderName([project(1, batch: b)], now: at, language: .he, calendar: cal), "עיבוד 21.12 · 14:28")
        let named = ProjectBatch(id: UUID(), name: "טיול", at: at)
        XCTAssertEqual(ProjectGroups.folderName([project(1, batch: named)], now: at, language: .he, calendar: cal), "טיול")
    }

    func testDurationsAndSizes() {
        XCTAssertEqual(ProjectGroups.durationText(65.4), "1:05")
        XCTAssertEqual(ProjectGroups.durationText(3601), "1:00:01")
        XCTAssertEqual(ProjectGroups.projectSize(5 * 1024 * 1024), "\u{2066}5.0 MB\u{2069}")
        XCTAssertEqual(ModelsText.size(574_041_195), "\u{2066}574 MB\u{2069}")
        XCTAssertEqual(ModelsText.size(19_200_000), "\u{2066}19.2 MB\u{2069}")
    }

    func testTheMobileDataRule() {
        let rule = SubsNetworkRule()
        let big: Int64 = 574_000_000
        XCTAssertEqual(SubsNetPolicy.decide(rule, .none, bytes: big, mobileOk: true, asking: true), .waitNetwork)
        XCTAssertEqual(SubsNetPolicy.decide(rule, .unmetered, bytes: big, mobileOk: false, asking: true), .start)
        XCTAssertEqual(SubsNetPolicy.decide(rule, .metered, bytes: big, mobileOk: false, asking: true), .ask)
        XCTAssertEqual(SubsNetPolicy.decide(rule, .metered, bytes: big, mobileOk: false, asking: false), .waitWifi)
        XCTAssertEqual(SubsNetPolicy.decide(rule, .metered, bytes: big, mobileOk: true, asking: true), .start)
        XCTAssertEqual(SubsNetPolicy.decide(rule, .metered, bytes: 40_000_000, mobileOk: false, asking: true), .start)
        XCTAssertEqual(SubsNetPolicy.decide(SubsNetworkRule(wifiOnly: true), .metered, bytes: 1, mobileOk: false, asking: true), .waitWifi)
        XCTAssertFalse(SubsNetPolicy.mayUseMobile(rule, bytes: big, mobileOk: false))
        XCTAssertFalse(SubsNetPolicy.mayUseMobile(SubsNetworkRule(wifiOnly: false, askOverMb: 0), bytes: 1, mobileOk: false))
    }

    func testExportTextsAndSizeChoices() {
        XCTAssertNil(ExportText.size(0))
        XCTAssertEqual(ExportText.size(2_000), "\u{2066}2 KB\u{2069}")
        XCTAssertEqual(ExportText.size(1_500_000), "\u{2066}1.5 MB\u{2069}")
        XCTAssertEqual(ExportText.clock(65), "1:05")
        XCTAssertEqual(ExportText.clock(3661), "1:01:01")
        XCTAssertEqual(ExportResolution.choices(short: 1080), [.p720, .p480])
        XCTAssertEqual(ExportResolution.choices(short: 2160), [.p1440, .p1080, .p720, .p480])
    }

    @MainActor
    func testSubtitleFontsAndOutline() throws {
        XCTAssertEqual(SubsStyleView.nearestOutline(0.14), 0.16)
        XCTAssertEqual(SubsStyleView.nearestOutline(0), 0)
        XCTAssertEqual(SubsStyleView.nearestOutline(0.4), 0.24)
        XCTAssertEqual(SubsFontStore.kind(Data([0x4F, 0x54, 0x54, 0x4F, 1])), "otf")
        XCTAssertEqual(SubsFontStore.kind(Data([0, 1, 0, 0])), "ttf")
        XCTAssertNil(SubsFontStore.kind(Data("PK".utf8)))
        XCTAssertEqual(SubsFontStore.label("My Font.ttf"), "My Font")
        var style = SubsStyle()
        style.customFont = "x.ttf"
        let back = try JSONDecoder().decode(SubsStyle.self, from: JSONEncoder().encode(style))
        XCTAssertEqual(back.customFont, "x.ttf")
        XCTAssertNil(SubsFontStore.descriptor("../../etc/passwd"))
    }

    func testLongVideoLimitsAsOnAndroid() {
        XCTAssertEqual(SubsLongVideo.check(audioSec: 60, speed: 0.6), .go)
        // 0.6 * 1.03 + 0.02 = 0.638 s of work a second: ten minutes of work from about 941 s of sound.
        XCTAssertEqual(SubsLongVideo.check(audioSec: 1000, speed: 0.6), .warn(audioSec: 1000, estimateSec: 638))
        XCTAssertEqual(SubsLongVideo.check(audioSec: 4 * 3600 + 1, speed: 0.1), .tooLong(audioSec: 14401, limitSec: 14400))
        XCTAssertTrue(SubsLongVideo.check(audioSec: 4 * 3600, speed: 2).isRefused)
        XCTAssertEqual(SubsLongVideo.minutes(10), 1)
    }

    func testTheModelThePanelStartsOn() {
        XCTAssertEqual(SubsHebrewOffer.defaultFamily(hebrewReady: false, multilingualReady: false, remembered: nil, hebrewSpeech: false), .hebrew)
        XCTAssertEqual(SubsHebrewOffer.defaultFamily(hebrewReady: true, multilingualReady: true, remembered: .multilingual, hebrewSpeech: false), .multilingual)
        XCTAssertEqual(SubsHebrewOffer.defaultFamily(hebrewReady: true, multilingualReady: true, remembered: .multilingual, hebrewSpeech: true), .hebrew)
        XCTAssertEqual(SubsHebrewOffer.defaultFamily(hebrewReady: false, multilingualReady: true, remembered: nil, hebrewSpeech: true), .multilingual)
        XCTAssertTrue(SubsHebrewOffer.needsMultilingual(SubsLang.arabic))
        XCTAssertTrue(SubsHebrewOffer.needsMultilingual(SubsLang.persian))
        XCTAssertFalse(SubsHebrewOffer.needsMultilingual(SubsLang.auto))
        XCTAssertFalse(SubsHebrewOffer.needsMultilingual(SubsLang.hebrew))
        XCTAssertFalse(SubsHebrewOffer.needsMultilingual(SubsLang.english))
        XCTAssertTrue(SubsHebrewOffer.shouldShow(hebrewSpeech: true, hebrewReady: false, hebrewSelected: false, inProgress: false, snoozedUntil: 0, now: 1))
        XCTAssertFalse(SubsHebrewOffer.shouldShow(hebrewSpeech: true, hebrewReady: false, hebrewSelected: false, inProgress: false, snoozedUntil: 2, now: 1))
    }
}
