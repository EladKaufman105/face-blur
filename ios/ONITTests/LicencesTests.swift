import XCTest
@testable import ONIT

/// The open-source licences screen: every model and font the app bundles has an entry, and every entry's licence text is in the app
/// bundle (the folder references of project.yml). Licence attribution (CC-BY-4.0, MIT, Apache-2.0, OFL) must not be dropped silently.
final class LicencesTests: XCTestCase {
    private let bundle = LicenceCatalog.appBundle
    private lazy var items: [LicenceItem] = LicenceCatalog.load(bundle)

    /// project.yml's .mlpackage name -> the registry file it is converted from (ios/scripts/convert_models.py).
    private let modelSource: [String: String] = [
        "FaceRetina": "retinaface_mv2.onnx",
        "FaceYuNet": "face_detection_yunet_2023mar.onnx",
        "FaceYuNetFull": "face_detection_yunet_2023mar.onnx",
        "FaceBlaze": "blaze_face_full_range.tflite",
        "FaceSFace": "face_recognition_sface_2021dec.onnx",
        "PeopleSeg": "human_segmentation_pphumanseg_2023mar.onnx",
        "SpeakerEmbed": "speaker-wespeaker-r34lm-fp16.onnx",
    ]

    /// project.yml (readable when the tests run from the repository; the hard-coded lists below cover the rest).
    private func projectYML() -> String {
        let url = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent().appendingPathComponent("project.yml")
        return (try? String(contentsOf: url, encoding: .utf8)) ?? ""
    }

    private func matches(_ pattern: String, in text: String) -> [String] {
        guard let re = try? NSRegularExpression(pattern: pattern) else { return [] }
        let ns = text as NSString
        return re.matches(in: text, range: NSRange(location: 0, length: ns.length)).map { ns.substring(with: $0.range(at: 1)) }
    }

    func testEveryBundledModelHasAnEntry() {
        var names = Set(modelSource.keys)
        for n in matches("ONIT/Models/(\\w+)\\.mlpackage", in: projectYML()) {
            XCTAssertNotNil(modelSource[n], "project.yml bundles \(n).mlpackage: add its source model to LicencesTests and the licences screen")
            names.insert(n)
        }
        let covered = Set(items.filter { $0.kind == .model }.flatMap { $0.files })
        for n in names {
            guard let src = modelSource[n] else { continue }
            XCTAssertTrue(covered.contains(src), "no licence entry for \(n) (\(src))")
        }
        // The speech models the app downloads (SubsVariant.all) too.
        for v in SubsVariant.all {
            XCTAssertTrue(covered.contains(v.fileName), "no licence entry for the speech model \(v.fileName)")
        }
    }

    func testEveryBundledFontHasAnEntry() {
        var files = Set(["rubik", "heebo", "assistant", "secular_one", "suez_one", "varela_round", "fredoka", "karantina", "amatic_sc", "allo_hebrew"])
        files.formUnion(matches("assets/fonts/(\\w+)\\.ttf", in: projectYML()))
        let ids = Set(items.filter { $0.kind == .font }.map { $0.id })
        for f in files {
            let id = "font-" + f.replacingOccurrences(of: "_", with: "")
            XCTAssertTrue(ids.contains(id), "no licence entry for the font \(f)")
        }
    }

    func testLibrariesAndSoundsAreListed() {
        let ids = Set(items.map { $0.id })
        XCTAssertTrue(ids.contains("whispercpp"))
        XCTAssertTrue(ids.contains("coreml"))
        XCTAssertTrue(ids.contains("material-icons"))
        XCTAssertTrue(ids.contains("sfx"))
        XCTAssertNotNil(LicenceCatalog.soundCredits(bundle), "sfx/CREDITS.txt is not in the bundle")
    }

    func testEntriesCarryTheirNotice() {
        for e in items where e.kind != .sound && e.id != "coreml" {
            XCTAssertFalse(e.title.isEmpty)
            XCTAssertFalse(e.licence.isEmpty, "\(e.title) has no licence name")
            XCTAssertFalse(e.copyright.isEmpty, "\(e.title) has no copyright line")
        }
        let speaker = items.first { $0.files.contains("speaker-wespeaker-r34lm-fp16.onnx") }
        XCTAssertEqual(speaker?.licence, "CC-BY-4.0")
        XCTAssertTrue(speaker?.copyright.contains("WeSpeaker") ?? false)
    }

    func testEveryLicenceTextResolvesFromTheBundle() {
        for e in items where !e.licenceFile.isEmpty {
            let text = LicenceCatalog.licenceText(e.licenceFile, bundle)
            XCTAssertNotNil(text, "the text \(e.licenceFile) of \(e.title) is not in the app bundle")
            XCTAssertGreaterThan(text?.count ?? 0, 200, "the text \(e.licenceFile) looks empty")
        }
        for e in items where e.kind == .model || e.kind == .font {
            XCTAssertFalse(e.licenceFile.isEmpty, "\(e.title) has no licence file")
        }
        XCTAssertNil(LicenceCatalog.licenceText("licences/Nope.txt", bundle))
    }
}
