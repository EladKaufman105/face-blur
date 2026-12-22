import XCTest
@testable import ONIT

/// The Picture group's pure functions against the web's output (ios/scripts/make_fixtures_picture.mjs writes
/// Fixtures/picture_cases.json from web/src/lib/camera.ts, exportopts.ts, seg.ts, watermark.ts, substyle.ts, safezone.ts).
final class PicturePureTests: XCTestCase {
    private func cases() throws -> [String: Any] {
        guard let o = try TestResources.json("picture_cases") as? [String: Any] else { throw XCTSkip("no picture_cases.json") }
        return o
    }

    private func list(_ c: [String: Any], _ key: String) -> [[String: Any]] { c[key] as! [[String: Any]] }

    private func nums(_ any: Any?) -> [Double] {
        (any as! [Any]).map { ($0 as? NSNumber)?.doubleValue ?? Double.nan }
    }

    // MARK: Frame format

    func testCropFractionAndOutputSize() throws {
        let c = try cases()
        for k in list(c, "crop") {
            let e = nums(k["expected"])
            let got = PictureGeometry.cropFraction(w: Fixture.d(k["w"]), h: Fixture.d(k["h"]), ratio: Fixture.d(k["ratio"]))
            XCTAssertEqual(got.0, e[0], accuracy: 1e-12)
            XCTAssertEqual(got.1, e[1], accuracy: 1e-12)
        }
        for k in list(c, "outputSize") {
            let e = nums(k["expected"])
            let a = PictureAspect(rawValue: k["aspect"] as! String)!
            let got = PictureGeometry.outputSize(w: Fixture.d(k["w"]), h: Fixture.d(k["h"]), aspect: a)
            XCTAssertEqual(got.0, e[0], "\(k)")
            XCTAssertEqual(got.1, e[1], "\(k)")
        }
    }

    func testViewRect() throws {
        for k in list(try cases(), "view") {
            let crop = nums(k["crop"]), center = nums(k["center"]), e = nums(k["expected"])
            let r = PictureGeometry.viewRect(w: Fixture.d(k["w"]), h: Fixture.d(k["h"]), crop: (crop[0], crop[1]), center: (center[0], center[1]),
                                             sx: Fixture.d(k["sx"]), sy: Fixture.d(k["sy"]), zoom: Fixture.d(k["zoom"]))
            XCTAssertEqual(r.x, e[0], accuracy: 1e-9)
            XCTAssertEqual(r.y, e[1], accuracy: 1e-9)
            XCTAssertEqual(r.w, e[2], accuracy: 1e-9)
            XCTAssertEqual(r.h, e[3], accuracy: 1e-9)
        }
    }

    func testReframePathMatchesTheWeb() throws {
        for (n, k) in list(try cases(), "reframe").enumerated() {
            let tracks = Fixture.tracks(k["tracks"])
            let cuts = (k["cuts"] as! [NSNumber]).map { $0.intValue }
            let p = PictureGeometry.reframePath(n: Fixture.i(k["n"]), tracks: tracks, cuts: cuts, fps: Fixture.d(k["fps"]),
                                                cropW: Fixture.d(k["cropW"]), cropH: Fixture.d(k["cropH"]))
            let ex = nums(k["x"]), ey = nums(k["y"])
            XCTAssertEqual(p.x.count, ex.count)
            for i in 0..<min(p.x.count, ex.count) {
                XCTAssertEqual(Double(p.x[i]), ex[i], accuracy: 1e-5, "case \(n) x[\(i)]")
                XCTAssertEqual(Double(p.y[i]), ey[i], accuracy: 1e-5, "case \(n) y[\(i)]")
            }
        }
    }

    func testPixelRectIsInsideTheFrameAndTheOutputSize() {
        for aspect in [PictureAspect.vertical, .square, .portrait] {
            for (w, h) in [(1920.0, 1080.0), (1080.0, 1920.0), (1079.0, 1919.0), (640.0, 360.0)] {
                let (ow, oh) = PictureGeometry.outputSize(w: w, h: h, aspect: aspect)
                let crop = PictureGeometry.cropFraction(w: w, h: h, ratio: aspect.ratio)
                for cx in [0.0, 0.3, 0.5, 1.0] {
                    let r = PictureGeometry.pixelRect(w: w, h: h, outW: ow, outH: oh, crop: crop, center: (cx, 0.5))
                    XCTAssertEqual(Double(r.width), ow)
                    XCTAssertEqual(Double(r.height), oh)
                    XCTAssertGreaterThanOrEqual(r.minX, 0)
                    XCTAssertGreaterThanOrEqual(r.minY, 0)
                    XCTAssertLessThanOrEqual(Double(r.maxX), max(w, ow))
                    XCTAssertLessThanOrEqual(Double(r.maxY), max(h, oh))
                }
            }
        }
    }

    // MARK: People masks

    func testTileWeights() throws {
        for k in list(try cases(), "tileWeights") {
            let got = PicturePeopleMath.tileWeights(side: Fixture.i(k["side"]), tiles: Fixture.i(k["tiles"]))
            let e = k["expected"] as! [[NSNumber]]
            XCTAssertEqual(got.count, e.count)
            for (a, b) in zip(got, e) {
                XCTAssertEqual(a.count, b.count)
                for (x, y) in zip(a, b) { XCTAssertEqual(Double(x), y.doubleValue, accuracy: 1e-6) }
            }
        }
    }

    /// The web's stand-in for the model (make_fixtures_picture.mjs).
    private func standIn(w: Double, h: Double) -> (Double, Double, Double) -> [Float] {
        return { x, y, side in
            var p = [Float](repeating: 0, count: 192 * 192)
            for j in 0..<192 {
                for i in 0..<192 {
                    let u = (x + (Double(i) + 0.5) / 192 * side) / w
                    let v = (y + (Double(j) + 0.5) / 192 * side) / h
                    p[j * 192 + i] = Float(0.5 + 0.5 * sin(7 * u + 3 * v) * cos(5 * v - 2 * u))
                }
            }
            return p
        }
    }

    func testPeopleTilingMatchesTheWeb() throws {
        for (n, k) in list(try cases(), "people").enumerated() {
            let w = Fixture.d(k["w"]), h = Fixture.d(k["h"]), mw = Fixture.i(k["mw"]), mh = Fixture.i(k["mh"])
            let got = PicturePeopleMath.people(w: w, h: h, mw: mw, mh: mh, infer: standIn(w: w, h: h))
            let e = nums(k["expected"])
            XCTAssertEqual(got.count, e.count)
            var worst = 0.0
            for i in 0..<min(got.count, e.count) { worst = max(worst, abs(Double(got[i]) - e[i])) }
            XCTAssertLessThan(worst, 2e-5, "case \(n)")
        }
    }

    func testTilePlaces() throws {
        for k in list(try cases(), "tilePlaces") {
            let w = Fixture.d(k["w"]), h = Fixture.d(k["h"])
            var asked: [[Double]] = []
            let base = standIn(w: w, h: h)
            _ = PicturePeopleMath.people(w: w, h: h, mw: 32, mh: 18) { x, y, s in
                asked.append([x, y, s])
                return base(x, y, s)
            }
            let e = (k["places"] as! [[NSNumber]]).map { $0.map { $0.doubleValue } }
            XCTAssertEqual(asked.count, e.count)
            for (a, b) in zip(asked, e) { for i in 0..<3 { XCTAssertEqual(a[i], b[i], accuracy: 1e-9) } }
        }
    }

    func testMaskSmootherMatchesTheWeb() throws {
        for k in list(try cases(), "smoother") {
            let n = Fixture.i(k["n"])
            var got: [(Int, [UInt8])] = []
            let sm = PictureMaskSmoother(n: n) { i, m in got.append((i, m)) }
            for f in k["frames"] as! [[String: Any]] {
                sm.add(index: Fixture.i(f["index"]), mask: Fixture.floats(f["mask"]), gray: Fixture.floats(f["gray"]), newShot: f["newShot"] as! Bool)
            }
            sm.flush()
            let e = k["expected"] as! [[String: Any]]
            XCTAssertEqual(got.count, e.count)
            for (a, b) in zip(got, e) {
                XCTAssertEqual(a.0, Fixture.i(b["index"]))
                let m = (b["mask"] as! [NSNumber]).map { $0.intValue }
                XCTAssertEqual(a.1.count, m.count)
                for i in 0..<min(a.1.count, m.count) {
                    // The web stores float32, so a value on a rounding edge may come out one level apart.
                    XCTAssertLessThanOrEqual(abs(Int(a.1[i]) - m[i]), 1, "frame \(a.0) pixel \(i)")
                }
            }
        }
    }

    // MARK: Watermark

    func testWatermarkLayoutMatchesTheWeb() throws {
        for k in list(try cases(), "watermark") {
            let width = Fixture.d(k["width"]), height = Fixture.d(k["height"])
            let position = PictureWmPosition(rawValue: k["position"] as! String)!
            let size = Fixture.d(k["size"])
            let calls = k["calls"] as! [[String: Any]]
            if (k["kind"] as! String) == "logo" {
                let logo = k["logo"] as! [String: Any]
                let r = PictureWatermarkLayout.logoRect(width: width, height: height, position: position, size: size,
                                                        logoWidth: Fixture.d(logo["width"]), logoHeight: Fixture.d(logo["height"]))
                let img = calls.first { ($0["op"] as! String) == "image" }!
                XCTAssertEqual(Double(r.minX), Fixture.d(img["x"]), accuracy: 1e-9)
                XCTAssertEqual(Double(r.minY), Fixture.d(img["y"]), accuracy: 1e-9)
                XCTAssertEqual(Double(r.width), Fixture.d(img["w"]), accuracy: 1e-9)
                XCTAssertEqual(Double(r.height), Fixture.d(img["h"]), accuracy: 1e-9)
            } else {
                let look = PictureWmLook(rawValue: k["look"] as! String)!
                let text = k["text"] as! String
                let fs = min(width, height) * 0.04 * size
                let tw = Double(text.utf16.count) * fs * 0.55
                let t = PictureWatermarkLayout.text(width: width, height: height, position: position, size: size, look: look,
                                                    tw: tw, asc: fs * 0.8, desc: fs * 0.25)
                let draw = calls.first { ($0["op"] as! String) == "text" }!
                // The web lays the text out from its left edge whatever its direction (right-aligned text is drawn at x + tw).
                let left = (draw["align"] as! String) == "right" ? Fixture.d(draw["x"]) - tw : Fixture.d(draw["x"])
                XCTAssertEqual(t.x, left, accuracy: 1e-6, "\(k["position"] ?? "")")
                XCTAssertEqual(t.baseline, Fixture.d(draw["y"]), accuracy: 1e-6)
                XCTAssertEqual(t.fontSize, fs, accuracy: 1e-9)
                if look == .box {
                    let box = calls.first { ($0["op"] as! String) == "box" }!
                    XCTAssertEqual(Double(t.box!.minX), Fixture.d(box["x"]), accuracy: 1e-6)
                    XCTAssertEqual(Double(t.box!.minY), Fixture.d(box["y"]), accuracy: 1e-6)
                    XCTAssertEqual(Double(t.box!.width), Fixture.d(box["w"]), accuracy: 1e-6)
                    XCTAssertEqual(Double(t.box!.height), Fixture.d(box["h"]), accuracy: 1e-6)
                    XCTAssertEqual(t.radius, Fixture.d(box["r"]), accuracy: 1e-6)
                } else {
                    XCTAssertNil(t.box)
                }
            }
        }
    }

    func testContrastColorMatchesTheWeb() throws {
        for k in list(try cases(), "luminance") {
            XCTAssertEqual(PictureWatermarkLayout.contrastIsBlack(k["color"] as! String), k["black"] as! Bool, "\(k["color"] ?? "")")
        }
    }

    func testFontWeightMatchesTheWeb() throws {
        for k in list(try cases(), "fontWeight") {
            XCTAssertEqual(PictureFonts.effectiveWeight(id: k["font"] as! String, weight: Fixture.i(k["weight"])), Fixture.i(k["expected"]), "\(k)")
        }
        XCTAssertEqual(PictureFonts.all.count, 11)
    }

    // MARK: Safe zone

    func testSafeZonesMatchTheWeb() throws {
        let z = try cases()["zones"] as! [String: [String: Any]]
        for p in PictureSafePlatform.allCases {
            let e = z[p.rawValue]!
            let got = PictureSafeZones.zone(p)
            XCTAssertEqual(got.top, Fixture.d(e["top"]), accuracy: 1e-12)
            XCTAssertEqual(got.bottom, Fixture.d(e["bottom"]), accuracy: 1e-12)
            XCTAssertEqual(got.left, Fixture.d(e["left"]), accuracy: 1e-12)
            XCTAssertEqual(got.right, Fixture.d(e["right"]), accuracy: 1e-12)
        }
        for k in list(try cases(), "applies") {
            let a = PictureAspect(rawValue: k["aspect"] as! String)!
            XCTAssertEqual(PictureSafeZones.appliesTo(a, sourceWidth: Fixture.d(k["w"]), sourceHeight: Fixture.d(k["h"])), k["expected"] as! Bool, "\(k)")
        }
    }

    // MARK: The people background's export gate (A/edit/MaskPolicy.kt)

    func testMaskPolicy() {
        var bg = PictureBackground()
        XCTAssertFalse(PictureMaskPolicy.needsMasks(bg))                       // fill none: not active
        bg.fill = .blur
        XCTAssertTrue(PictureMaskPolicy.needsMasks(bg))
        XCTAssertTrue(PictureMaskPolicy.exportBlocked(bg, masksReady: false))
        XCTAssertFalse(PictureMaskPolicy.exportBlocked(bg, masksReady: true))
        bg.key = .green
        XCTAssertFalse(PictureMaskPolicy.needsMasks(bg))                       // a screen needs no masks
        XCTAssertFalse(PictureMaskPolicy.exportBlocked(bg, masksReady: false))
        bg.key = .person; bg.fill = .none
        XCTAssertFalse(PictureMaskPolicy.exportBlocked(bg, masksReady: false))
        XCTAssertTrue(PictureMaskPolicy.keepMasks(oldTimes: [1, 2, 3], newTimes: [1, 2, 3]))
        XCTAssertFalse(PictureMaskPolicy.keepMasks(oldTimes: [1, 2, 3], newTimes: [1, 2, 4]))
        bg.fill = .color
        XCTAssertTrue(PictureMaskPolicy.rerunPeople(bg, masksKept: false))
        XCTAssertFalse(PictureMaskPolicy.rerunPeople(bg, masksKept: true))
    }

    // MARK: The edit

    func testPictureEditRoundTripAndOldJSON() throws {
        var p = PictureEdit()
        p.aspect = .portrait
        p.background.key = .blue
        p.background.fill = .image
        p.background.image = "a.jpg"
        p.background.tolerance = 0.25
        p.watermark.text = "@onit"
        p.watermark.position = .tl
        p.watermark.look = .box
        p.watermark.weight = 600
        p.maskKey = "K"
        p.safe.on = true
        p.safe.platform = .shorts
        p.safe.mirrored = true
        var e = EditModel()
        e.picture = p
        let data = try JSONEncoder().encode(e)
        XCTAssertEqual(try JSONDecoder().decode(EditModel.self, from: data).picture, p)
        // A project from before the Picture group: no key, and an empty one: every default.
        XCTAssertNil(try JSONDecoder().decode(EditModel.self, from: Data("{\"faces\":{}}".utf8)).picture)
        XCTAssertEqual(try JSONDecoder().decode(PictureEdit.self, from: Data("{}".utf8)), PictureEdit())
        // Some keys only, unknown keys, and a value this version does not know.
        let part = try JSONDecoder().decode(PictureEdit.self, from: Data("{\"aspect\":\"9:16\",\"future\":1,\"background\":{\"fill\":\"nope\",\"tolerance\":0.9}}".utf8))
        XCTAssertEqual(part.aspect, .vertical)
        XCTAssertEqual(part.background.fill, .none)
        XCTAssertEqual(part.background.tolerance, 0.9)
        XCTAssertEqual(part.watermark, PictureWatermark())
    }

    func testAspectsMatchTheWebsNames() {
        XCTAssertEqual(PictureAspect.allCases.map { $0.rawValue }, ["original", "9:16", "1:1", "4:5"])
    }
}
