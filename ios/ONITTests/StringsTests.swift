import XCTest
@testable import ONIT

/// The string tables: every feature table is complete, and every `L.s("...")` in the app's sources has its English.
final class StringsTests: XCTestCase {

    private func placeholders(_ s: String) -> [String] {
        var found: [String] = []
        let chars = Array(s)
        var i = 0
        while i < chars.count {
            if chars[i] == "%", i + 1 < chars.count {
                let next = chars[i + 1]
                if next == "%" { i += 2; continue }
                found.append(String(next))
                i += 2
                continue
            }
            i += 1
        }
        return found
    }

    func testTablesAreNotEmptyAndConsistent() {
        XCTAssertFalse(L.tables.isEmpty)
        var seen: [String: String] = [:]
        for table in L.tables {
            XCTAssertFalse(table.isEmpty, "a registered string table is empty")
            for (he, en) in table {
                XCTAssertFalse(he.isEmpty)
                XCTAssertFalse(en.trimmingCharacters(in: .whitespaces).isEmpty, "no English for \(he)")
                XCTAssertEqual(placeholders(he), placeholders(en), "the placeholders of \(he) and its English differ")
                if let other = seen[he] {
                    XCTAssertEqual(other, en, "two tables give \(he) different English")
                }
                seen[he] = en
            }
        }
    }

    func testLookup() {
        XCTAssertEqual(L.s("פנים", in: .he), "פנים")
        XCTAssertEqual(L.s("פנים", in: .en), "Faces")
        // The enum's pairs are found too.
        XCTAssertEqual(L.s("ביטול", in: .en), "Cancel")
        // An unknown key falls back to itself.
        XCTAssertEqual(L.s("מפתח שלא קיים", in: .en), "מפתח שלא קיים")
    }

    /// Scans the Swift sources for `L.s("...")` literals (the tests run on a Mac with the repository, so the
    /// sources are there; elsewhere the test is skipped).
    func testEveryKeyUsedInSourcesHasEnglish() throws {
        let here = URL(fileURLWithPath: #filePath)
        let sources = here.deletingLastPathComponent().deletingLastPathComponent().appendingPathComponent("ONIT")
        guard let walker = FileManager.default.enumerator(at: sources, includingPropertiesForKeys: nil) else {
            throw XCTSkip("the sources are not readable from the test run")
        }
        let regex = try NSRegularExpression(pattern: "L\\.s\\(\"((?:[^\"\\\\]|\\\\.)*)\"")
        var checked = 0
        var missing: [String] = []
        for case let url as URL in walker where url.pathExtension == "swift" {
            guard let text = try? String(contentsOf: url, encoding: .utf8) else { continue }
            let ns = text as NSString
            for m in regex.matches(in: text, range: NSRange(location: 0, length: ns.length)) {
                let key = ns.substring(with: m.range(at: 1))
                if key.contains("\\") { continue }
                checked += 1
                if L.english[key] == nil { missing.append("\(url.lastPathComponent): \(key)") }
            }
        }
        if checked == 0 { throw XCTSkip("no sources found") }
        XCTAssertEqual(missing, [], "Hebrew keys used with L.s that no string table translates")
    }
}
