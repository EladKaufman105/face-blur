import XCTest
@testable import ONIT

final class FusionTests: XCTestCase {
    private func dets(_ any: Any) -> [Det] {
        return (any as! [[String: Any]]).map { d in
            Det(cx: (d["cx"] as! NSNumber).floatValue, cy: (d["cy"] as! NSNumber).floatValue,
                w: (d["w"] as! NSNumber).floatValue, h: (d["h"] as! NSNumber).floatValue,
                score: (d["score"] as! NSNumber).floatValue, verify: 0)
        }
    }

    private func assertSame(_ a: [Det], _ b: [Det], _ what: String, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertEqual(a.count, b.count, what, file: file, line: line)
        for (x, y) in zip(a, b) {
            XCTAssertEqual(x.cx, y.cx, accuracy: 1e-5, what, file: file, line: line)
            XCTAssertEqual(x.cy, y.cy, accuracy: 1e-5, what, file: file, line: line)
            XCTAssertEqual(x.w, y.w, accuracy: 1e-5, what, file: file, line: line)
            XCTAssertEqual(x.h, y.h, accuracy: 1e-5, what, file: file, line: line)
            XCTAssertEqual(x.score, y.score, accuracy: 1e-5, what, file: file, line: line)
        }
    }

    func testFuseMatchesTheWeb() throws {
        let root = try TestResources.json("fusion_cases") as! [String: Any]
        let cases = root["fuse"] as! [[String: Any]]
        XCTAssertEqual(cases.count, 200)
        for (i, c) in cases.enumerated() {
            let got = Fusion.fuse(dets(c["rf"]!), dets(c["yn"]!))
            assertSame(got, dets(c["out"]!), "fuse case \(i)")
        }
    }

    func testNmsMatchesTheWeb() throws {
        let root = try TestResources.json("fusion_cases") as! [String: Any]
        let cases = root["nms"] as! [[String: Any]]
        XCTAssertFalse(cases.isEmpty)
        for (i, c) in cases.enumerated() {
            let thr = (c["thr"] as! NSNumber).doubleValue
            assertSame(Fusion.nmsIou(dets(c["dets"]!), thr), dets(c["out"]!), "nms case \(i)")
        }
    }

    func testIou() {
        let a = Det(cx: 0.5, cy: 0.5, w: 0.2, h: 0.2, score: 1)
        XCTAssertEqual(Fusion.iou(a, a), 1, accuracy: 1e-9)
        let far = Det(cx: 0.9, cy: 0.9, w: 0.1, h: 0.1, score: 1)
        XCTAssertEqual(Fusion.iou(a, far), 0)
    }

    func testDecodeYunetMatchesTheWeb() throws {
        let c = try TestResources.json("yunet_case") as! [String: Any]
        let side = c["side"] as! Int
        var levels = Fusion.YunetLevels(cls: [], obj: [], bbox: [])
        for s in Fusion.strides {
            let n = (side / s) * (side / s)
            levels.cls.append([Float](repeating: 0, count: n))
            levels.obj.append([Float](repeating: 0, count: n))
            levels.bbox.append([Float](repeating: 0, count: n * 4))
        }
        for cell in c["cells"] as! [[String: Any]] {
            let level = cell["level"] as! Int, i = cell["i"] as! Int
            levels.cls[level][i] = (cell["cls"] as! NSNumber).floatValue
            levels.obj[level][i] = (cell["obj"] as! NSNumber).floatValue
            let bb = (cell["bbox"] as! [NSNumber]).map { $0.floatValue }
            for k in 0..<4 { levels.bbox[level][i * 4 + k] = bb[k] }
        }
        let got = Fusion.decodeYunet(levels, w: c["w"] as! Int, h: c["h"] as! Int,
                                     threshold: (c["threshold"] as! NSNumber).floatValue, side: side)
        assertSame(got, dets(c["out"]!), "yunet decode")
        XCTAssertFalse(got.isEmpty)
    }
}
