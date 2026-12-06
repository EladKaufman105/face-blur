import XCTest
import Foundation
@testable import ONIT

/// Finds fixtures and media in the test bundle, whether the files were flattened into its root or kept in folders.
enum TestResources {
    private final class Anchor {}

    static func url(_ name: String, _ ext: String) -> URL? {
        let b = Bundle(for: Anchor.self)
        if let u = b.url(forResource: name, withExtension: ext) { return u }
        for dir in ["Fixtures", "Media", "Resources/Fixtures", "Resources/Media"] {
            if let u = b.url(forResource: name, withExtension: ext, subdirectory: dir) { return u }
        }
        return nil
    }

    static func data(_ name: String, _ ext: String) throws -> Data {
        guard let u = url(name, ext) else {
            throw NSError(domain: "ONITTests", code: 1, userInfo: [NSLocalizedDescriptionKey: "missing test resource \(name).\(ext)"])
        }
        return try Data(contentsOf: u)
    }

    static func json(_ name: String) throws -> Any {
        return try JSONSerialization.jsonObject(with: try data(name, "json"))
    }
}

extension Det {
    init(_ a: [Double]) {
        self.init(cx: Float(a[0]), cy: Float(a[1]), w: Float(a[2]), h: Float(a[3]), score: Float(a[4]), verify: a.count > 5 ? Float(a[5]) : 0)
    }
}
