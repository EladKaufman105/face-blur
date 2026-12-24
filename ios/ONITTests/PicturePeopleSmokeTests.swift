import XCTest
import AVFoundation
import CoreGraphics
@testable import ONIT

/// PeopleSeg (Core ML) on a real frame: the mask must not be trivial.
final class PicturePeopleSmokeTests: XCTestCase {
    private func frame(_ url: URL, at seconds: Double) async throws -> PicturePixels {
        let gen = AVAssetImageGenerator(asset: AVURLAsset(url: url))
        gen.appliesPreferredTrackTransform = true
        gen.maximumSize = CGSize(width: 576, height: 576)
        let (cg, _) = try await gen.image(at: CMTime(seconds: seconds, preferredTimescale: 600))
        let w = cg.width, h = cg.height
        var bgra = [UInt8](repeating: 0, count: w * h * 4)
        let ok = bgra.withUnsafeMutableBytes { raw -> Bool in
            guard let ctx = CGContext(data: raw.baseAddress, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4,
                                      space: CGColorSpaceCreateDeviceRGB(),
                                      bitmapInfo: CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue) else { return false }
            ctx.draw(cg, in: CGRect(x: 0, y: 0, width: w, height: h))
            return true
        }
        XCTAssertTrue(ok)
        return PicturePixels(width: w, height: h, bgra: bgra)
    }

    func testPeopleMaskOfAClassroomFrameIsNotTrivial() async throws {
        guard let url = TestResources.url("classroom", "mp4") ?? TestResources.url("walk", "mp4") else {
            throw XCTSkip("no test video in the test bundle")
        }
        let finder: PicturePeopleFinder
        do { finder = try PicturePeopleFinder() } catch PicturePeopleError.modelMissing { throw XCTSkip("PeopleSeg is not in the app bundle") }
        let px = try await frame(url, at: 1.0)
        let mw = 128, mh = max(8, Int((Double(mw) * Double(px.height) / Double(px.width)).rounded()))
        let mask = try finder.people(px, mw: mw, mh: mh)
        XCTAssertEqual(mask.count, mw * mh)
        let inside = mask.filter { $0 > 0.5 }.count
        let outside = mask.filter { $0 < 0.5 }.count
        XCTAssertGreaterThan(inside, mask.count / 200, "no person found")
        XCTAssertGreaterThan(outside, mask.count / 200, "everything is person")
        XCTAssertTrue(mask.allSatisfy { $0 >= -0.001 && $0 <= 1.001 }, "not probabilities")
    }
}
