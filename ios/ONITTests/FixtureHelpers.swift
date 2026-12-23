import XCTest
@testable import ONIT

/// Reading the JSON fixtures that ios/scripts/make_fixtures.mjs writes from the web's TypeScript.
enum Fixture {
    static func d(_ any: Any?) -> Double { return (any as! NSNumber).doubleValue }
    static func f(_ any: Any?) -> Float { return (any as! NSNumber).floatValue }
    static func i(_ any: Any?) -> Int { return (any as! NSNumber).intValue }
    static func doubles(_ any: Any?) -> [Double] { return (any as! [NSNumber]).map { $0.doubleValue } }
    static func floats(_ any: Any?) -> [Float] { return (any as! [NSNumber]).map { $0.floatValue } }

    /// A list of {cx, cy, w, h, score, verify} objects.
    static func dets(_ any: Any?) -> [Det] {
        return (any as! [[String: Any]]).map { o in
            Det(cx: f(o["cx"]), cy: f(o["cy"]), w: f(o["w"]), h: f(o["h"]), score: f(o["score"]), verify: o["verify"] == nil ? 0 : f(o["verify"]))
        }
    }

    /// A list of {id, first, best, boxes} objects.
    static func tracks(_ any: Any?) -> [Track] {
        return (any as! [[String: Any]]).map { o in
            Track(id: i(o["id"]), first: i(o["first"]), boxes: floats(o["boxes"]), best: i(o["best"]))
        }
    }

    /// {frame: [[cx, cy, w, h, score, verify], ...]}
    static func detMap(_ any: Any?) -> [Int: [Det]] {
        var out: [Int: [Det]] = [:]
        for (k, v) in any as! [String: Any] { out[Int(k)!] = (v as! [[NSNumber]]).map { Det($0.map { $0.doubleValue }) } }
        return out
    }

    static func assertSame(_ a: [Det], _ b: [Det], _ what: String, tol: Float = 1e-5, verify: Bool = true,
                           file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertEqual(a.count, b.count, what, file: file, line: line)
        for (x, y) in zip(a, b) {
            XCTAssertEqual(x.cx, y.cx, accuracy: tol, what, file: file, line: line)
            XCTAssertEqual(x.cy, y.cy, accuracy: tol, what, file: file, line: line)
            XCTAssertEqual(x.w, y.w, accuracy: tol, what, file: file, line: line)
            XCTAssertEqual(x.h, y.h, accuracy: tol, what, file: file, line: line)
            XCTAssertEqual(x.score, y.score, accuracy: tol, what, file: file, line: line)
            if verify { XCTAssertEqual(x.verify, y.verify, accuracy: tol, what, file: file, line: line) }
        }
    }

    static func assertSame(_ a: [Track], _ b: [Track], _ what: String, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertEqual(a.count, b.count, "\(what): number of tracks", file: file, line: line)
        for (x, y) in zip(a, b) {
            XCTAssertEqual(x.id, y.id, what, file: file, line: line)
            XCTAssertEqual(x.first, y.first, "\(what): first of \(y.id)", file: file, line: line)
            XCTAssertEqual(x.boxes.count, y.boxes.count, "\(what): boxes of \(y.id)", file: file, line: line)
            var worst: Float = 0
            for k in 0..<min(x.boxes.count, y.boxes.count) { worst = max(worst, abs(x.boxes[k] - y.boxes[k])) }
            XCTAssertLessThan(worst, 1e-4, "\(what): boxes of \(y.id)", file: file, line: line)
        }
    }
}
