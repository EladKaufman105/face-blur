import XCTest
@testable import ONIT

/// Templates, ported from web/src/lib/template.ts: the JSON is the SAME on every platform. Fixtures/template_cases.json is
/// made from the web's code (ios/scripts/make_fixtures_template.mjs): built-ins, crafted inputs through
/// templateFromJson -> templateToJson, applyTemplate over two bases, templateOf, the color helpers.
final class TemplateTests: XCTestCase {

    private func fixture() throws -> [String: TemplateJSON] {
        let data = try TestResources.data("template_cases", "json")
        guard let j = TemplateJSON.parse(data), let o = j.object else {
            XCTFail("template_cases.json does not parse")
            return [:]
        }
        return o
    }

    static func base(_ name: String) -> TemplateSettings {
        var s = TemplateSettings.neutral(hebrewUI: true)
        if name == "custom" {
            s.blurOff = true
            s.blurMode = .pixelate
            s.blurStrength = 0.9
            s.blurPadding = 2
            s.fast = true
            s.sensitivity = 0.4
            s.createSubs = true
            s.language = "english"
            s.translate = true
            s.splitWords = 4
            s.splitChars = 20
            s.burn = .both
            s.saveSrt = false
            s.voice = .robot
            s.denoise = 2
            s.enhance = true
            s.loud = true
            s.cutSilences = true
            s.minPauseMs = 1200
            s.cutFillers = true
            var bg = TemplateBackground()
            bg.key = .person
            bg.fill = .color
            bg.color = "#00b140"
            bg.tolerance = 0.3
            s.background = bg
            s.stabilize = 2
            s.aspect = .vertical
            s.shortSide = 1080
            s.fps = 30
            s.quality = .high
            s.codec = .hevc
            var w = TemplateWatermark()
            w.text = "ONIT"
            w.position = .tr
            w.size = 1.5
            w.opacity = 0.5
            w.color = "#ff0000"
            w.look = .box
            w.font = "heebo"
            w.weight = 700
            s.watermark = w
        }
        return s
    }

    func testBaseSettingsJsonShape() throws {
        let f = try fixture()
        let bases = f["bases"]?.object ?? [:]
        for name in ["neutral", "custom"] {
            let mine = TemplateTests.base(name).json()
            XCTAssertEqual(mine, bases[name], "base \(name)")
        }
    }

    func testBuiltInsAreTheWebs() throws {
        let f = try fixture()
        let list = f["builtIns"]?.arrayValue ?? []
        XCTAssertEqual(list.count, TemplateBuiltIn.all.count)
        for item in list {
            let id = item.object?["id"]?.stringValue ?? ""
            let json = item.object?["json"] ?? .null
            guard let mine = TemplateBuiltIn.byID(id) else { XCTFail("no built-in \(id)"); continue }
            XCTAssertEqual(TemplateCodec.toJSON(mine), json, id)
            // decode the web's JSON and write it again: the same canonical JSON
            guard let back = TemplateCodec.fromJSON(json) else { XCTFail("does not decode: \(id)"); continue }
            XCTAssertEqual(TemplateCodec.toJSON(back), json, "round trip \(id)")
            XCTAssertEqual(TemplateCodec.decode(TemplateCodec.encode(mine)).map { TemplateCodec.toJSON($0) }, json, "text \(id)")
        }
    }

    func testBlankTemplate() throws {
        let f = try fixture()
        let mine = TemplateSettings.blank(id: "blank", name: "blank")
        XCTAssertEqual(TemplateCodec.toJSON(mine), f["blank"])
    }

    func testFromJsonMatchesTheWeb() throws {
        let f = try fixture()
        for c in f["fromJson"]?.arrayValue ?? [] {
            let input = c.object?["input"] ?? .null
            let want = c.object?["output"] ?? .null
            let got = TemplateCodec.fromJSON(input)
            if case .null = want {
                XCTAssertNil(got, "should not be a template: \(input.serialized())")
            } else if let g = got {
                XCTAssertEqual(TemplateCodec.toJSON(g), want, input.serialized())
            } else {
                XCTFail("should be a template: \(input.serialized())")
            }
        }
    }

    func testApplyTemplateMatchesTheWeb() throws {
        let f = try fixture()
        var n = 0
        for c in f["apply"]?.arrayValue ?? [] {
            let tj = c.object?["template"] ?? .null
            let name = c.object?["base"]?.stringValue ?? "neutral"
            guard let t = TemplateCodec.fromJSON(tj) else { XCTFail("template does not decode"); continue }
            let got = TemplateSettings.apply(t, to: TemplateTests.base(name)).json()
            XCTAssertEqual(got, c.object?["result"], "\(t.id) over \(name)")
            n += 1
        }
        XCTAssertGreaterThan(n, 20)
    }

    func testTemplateOfMatchesTheWeb() throws {
        let f = try fixture()
        for c in f["templateOf"]?.arrayValue ?? [] {
            let name = c.object?["base"]?.stringValue ?? "neutral"
            let keep = Set((c.object?["keep"]?.arrayValue ?? []).compactMap { $0.stringValue }.compactMap { TemplateCategory(rawValue: $0) })
            let t = TemplateTests.base(name).template(id: "id-" + name, name: "Name " + name, keep: keep)
            XCTAssertEqual(TemplateCodec.toJSON(t), c.object?["template"], "\(name) \(keep)")
        }
    }

    func testColorHelpers() throws {
        let f = try fixture()
        for c in f["colors"]?.arrayValue ?? [] {
            let hex = c.object?["hex"]?.stringValue ?? ""
            let want = Int(c.object?["int"]?.numberValue ?? 0)
            XCTAssertEqual(TemplateCodec.colorToInt(hex), want, hex)
        }
        for c in f["ints"]?.arrayValue ?? [] {
            let n = c.object?["int"]?.numberValue ?? 0
            XCTAssertEqual(TemplateCodec.intToColor(n), c.object?["hex"]?.stringValue, "\(n)")
        }
    }

    func testSensitivityRoundsUpToFivePercent() {
        XCTAssertEqual(TemplateCodec.roundUpSensitivity(0.42), 0.45, accuracy: 1e-9)
        XCTAssertEqual(TemplateCodec.roundUpSensitivity(0.4), 0.4, accuracy: 1e-9)
        XCTAssertEqual(TemplateCodec.roundUpSensitivity(0.0), 0.0, accuracy: 1e-9)
        XCTAssertEqual(TemplateCodec.roundUpSensitivity(1.0), 1.0, accuracy: 1e-9)
        // never less sensitive than the file says
        for i in 0...100 {
            let v = Double(i) / 100
            XCTAssertGreaterThanOrEqual(TemplateCodec.roundUpSensitivity(v), v - 1e-9)
        }
    }

    func testJsonPrintsLikeJavaScript() {
        let j = TemplateJSON.obj([("a", .num(1)), ("b", .number(0.5)), ("c", .string("x\"y")), ("d", .bool(true)), ("e", .null)])
        XCTAssertEqual(j.serialized(), "{\"a\":1,\"b\":0.5,\"c\":\"x\\\"y\",\"d\":true,\"e\":null}")
        // key order does not matter for equality
        let k = TemplateJSON.obj([("e", .null), ("d", .bool(true)), ("c", .string("x\"y")), ("b", .number(0.5)), ("a", .num(1))])
        XCTAssertEqual(j, k)
    }

    // MARK: Files

    func testImportedFileGetsANewID() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("tpl-" + UUID().uuidString, isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let store = TemplateStore(root: dir)
        let src = TemplateBuiltIn.all[0]
        let data = Data(TemplateCodec.encode(src).utf8)
        let a = store.importFile(data)
        XCTAssertNotNil(a)
        XCTAssertNotEqual(a?.id, src.id)
        XCTAssertEqual(store.user.count, 1)
        // an own template is saved, listed, renamed and deleted
        if let id = a?.id {
            store.rename(id, to: "Mine")
            XCTAssertEqual(store.find(id)?.name, "Mine")
            store.delete(id)
            XCTAssertNil(store.find(id))
        }
        XCTAssertNil(store.importFile(Data("not a template".utf8)))
    }

    func testEditedBuiltInCanBeRestored() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("tpl-" + UUID().uuidString, isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let store = TemplateStore(root: dir)
        var t = store.looks[0]
        t.blur?.strength = 0.99
        store.save(t)
        XCTAssertTrue(store.isEdited(t.id))
        XCTAssertEqual(store.find(t.id)?.blur?.strength, 0.99)
        // a new store over the same folder sees the edit
        let again = TemplateStore(root: dir)
        XCTAssertEqual(again.find(t.id)?.blur?.strength, 0.99)
        again.restore(t.id)
        XCTAssertFalse(again.isEdited(t.id))
        XCTAssertEqual(again.find(t.id)?.blur?.strength, TemplateBuiltIn.all[0].blur?.strength)
    }
}
