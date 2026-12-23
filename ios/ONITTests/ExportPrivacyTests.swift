import XCTest
import AVFoundation
import CoreVideo
@testable import ONIT

/// The exported video must carry none of the source's location or device details.
final class ExportPrivacyTests: XCTestCase {
    private let frameCount = 10
    private let width = 320
    private let height = 240

    private func metadataItem(_ id: AVMetadataIdentifier, _ value: String) -> AVMutableMetadataItem {
        let item = AVMutableMetadataItem()
        item.identifier = id
        item.value = value as NSString
        item.dataType = kCMMetadataBaseDataType_UTF8 as String
        return item
    }

    /// QuickTime user data (udta) and Android's manufacturer key.
    private func userDataItems() -> [AVMutableMetadataItem] {
        let manufacturer = AVMutableMetadataItem()
        manufacturer.keySpace = .quickTimeMetadata
        manufacturer.key = "com.android.manufacturer" as NSString
        manufacturer.value = "Google" as NSString
        manufacturer.dataType = kCMMetadataBaseDataType_UTF8 as String
        return [
            metadataItem(.quickTimeUserDataLocationISO6709, "+31.7683+035.2137/"),
            metadataItem(.quickTimeUserDataMake, "Apple"),
            metadataItem(.quickTimeUserDataModel, "iPhone 15"),
            metadataItem(.quickTimeUserDataSoftware, "18.0"),
            manufacturer,
        ]
    }

    /// A short solid-colour clip with a GPS location, make and model written into it (`items`, or mdta ones).
    private func makeTaggedClip(_ items: [AVMutableMetadataItem]? = nil) async throws -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("tagged-\(UUID().uuidString).mov")
        try? FileManager.default.removeItem(at: url)
        let writer = try AVAssetWriter(outputURL: url, fileType: .mov)
        writer.metadata = items ?? [
            metadataItem(.quickTimeMetadataLocationISO6709, "+31.7683+035.2137/"),
            metadataItem(.quickTimeMetadataMake, "Apple"),
            metadataItem(.quickTimeMetadataModel, "iPhone 15"),
        ]
        let input = AVAssetWriterInput(mediaType: .video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264,
            AVVideoWidthKey: width,
            AVVideoHeightKey: height,
        ])
        input.expectsMediaDataInRealTime = false
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: width,
            kCVPixelBufferHeightKey as String: height,
        ])
        XCTAssertTrue(writer.canAdd(input))
        writer.add(input)
        XCTAssertTrue(writer.startWriting(), "\(String(describing: writer.error))")
        writer.startSession(atSourceTime: .zero)

        for i in 0..<frameCount {
            var pb: CVPixelBuffer?
            CVPixelBufferCreate(nil, width, height, kCVPixelFormatType_32BGRA, nil, &pb)
            let buffer = try XCTUnwrap(pb)
            CVPixelBufferLockBaseAddress(buffer, [])
            if let base = CVPixelBufferGetBaseAddress(buffer) {
                let rows = CVPixelBufferGetHeight(buffer)
                let stride = CVPixelBufferGetBytesPerRow(buffer)
                let shade = UInt8(40 + i * 20)
                memset(base, Int32(shade), rows * stride)
            }
            CVPixelBufferUnlockBaseAddress(buffer, [])
            while !input.isReadyForMoreMediaData { try await Task.sleep(nanoseconds: 5_000_000) }
            let t = CMTime(value: CMTimeValue(i), timescale: 10)
            XCTAssertTrue(adaptor.append(buffer, withPresentationTime: t))
        }
        input.markAsFinished()
        await writer.finishWriting()
        XCTAssertEqual(writer.status, .completed, "\(String(describing: writer.error))")
        return url
    }

    func testExportDropsLocationAndDeviceMetadata() async throws {
        let src = try await makeTaggedClip()
        try await checkExport(of: src, codec: .h264)
    }

    /// A finished export that is not kept leaves no file behind.
    func testARejectedExportIsDeleted() async throws {
        let failing = RenderResources(projectKey: "", isExport: true)
        failing.fail(.background)
        let clean = RenderResources(projectKey: "", isExport: true)
        let cases: [(Bool, AVAssetExportSession.Status, RenderResources, Bool)] = [
            (true, .completed, clean, false), (false, .cancelled, clean, false), (false, .failed, clean, false),
            (false, .completed, failing, false),
            (false, .completed, clean, true),   // the clip below carries a location
        ]
        for (i, c) in cases.enumerated() {
            let out = c.3 ? try await makeTaggedClip() : try await TestClip.make()
            let phase = await ExportModel.rejection(of: out, cancelled: c.0, status: c.1, error: nil, resources: c.2)
            XCTAssertNotNil(phase, "case \(i)")
            XCTAssertFalse(FileManager.default.fileExists(atPath: out.path), "case \(i): the file is left")
        }
        let good = try await TestClip.make()
        defer { try? FileManager.default.removeItem(at: good) }
        let phase = await ExportModel.rejection(of: good, cancelled: false, status: .completed, error: nil, resources: clean)
        XCTAssertNil(phase)
        XCTAssertTrue(FileManager.default.fileExists(atPath: good.path))
    }

    func testExportDropsUserDataAndManufacturer() async throws {
        for codec in [ExportCodec.h264, .hevc] {
            let src = try await makeTaggedClip(userDataItems())
            // Each of them is seen by the check itself.
            let seen = await ExportModel.privacyViolations(in: src)
            for id in [AVMetadataIdentifier.quickTimeUserDataLocationISO6709, .quickTimeUserDataMake,
                       .quickTimeUserDataModel, .quickTimeUserDataSoftware] {
                XCTAssertTrue(seen.contains(id.rawValue), "\(id.rawValue) is not found: \(seen)")
            }
            XCTAssertTrue(seen.contains { $0.contains("manufacturer") }, "\(seen)")
            try await checkScrub(of: src)
            try await checkExport(of: src, codec: codec)
        }
    }

    /// The scrub on a file that does carry user data (an export made from a composition has none to clear): the `udta`
    /// items are gone and the file still plays.
    private func checkScrub(of src: URL) async throws {
        let copy = FileManager.default.temporaryDirectory.appendingPathComponent("scrub-\(UUID().uuidString).mov")
        try FileManager.default.copyItem(at: src, to: copy)
        defer { try? FileManager.default.removeItem(at: copy) }
        let cleared = try ExportScrub.removeUserData(in: copy)
        XCTAssertGreaterThanOrEqual(cleared, 1)
        let left = await ExportModel.privacyViolations(in: copy)
        print("ONIT E2E export metadata: scrub cleared \(cleared), left \(left)")
        XCTAssertFalse(left.contains { $0.hasPrefix("udta") }, "\(left)")
        let gen = AVAssetImageGenerator(asset: AVURLAsset(url: copy))
        let (image, _) = try await gen.image(at: CMTime(value: 2, timescale: 10))
        XCTAssertGreaterThan(image.width, 0)
        // A second pass finds nothing, and a file that is not made of boxes is refused.
        XCTAssertEqual(try ExportScrub.removeUserData(in: copy), 0)
        let junk = FileManager.default.temporaryDirectory.appendingPathComponent("junk-\(UUID().uuidString).mov")
        try Data([0, 0, 0, 4, 0x6d, 0x6f, 0x6f, 0x76, 1, 2, 3]).write(to: junk)
        defer { try? FileManager.default.removeItem(at: junk) }
        XCTAssertThrowsError(try ExportScrub.removeUserData(in: junk))
    }

    /// Exports the tagged clip `src` (and deletes it): nothing of the tags is left.
    private func checkExport(of src: URL, codec: ExportCodec) async throws {
        defer { try? FileManager.default.removeItem(at: src) }

        // The source really has them (otherwise the test proves nothing).
        let before = await ExportModel.privacyViolations(in: src)
        XCTAssertFalse(before.isEmpty, "the test clip should carry location/make/model")

        let boxes: [Float] = (0..<frameCount).flatMap { _ in [Float(0.5), 0.5, 0.3, 0.3] }
        let track = Track(id: 1, first: 0, boxes: boxes, best: 0)
        let times = (0..<frameCount).map { Double($0) / 10.0 }
        var edit = EditModel()
        let analysis = Analysis(times: times, width: width, height: height, fps: 10, tracks: [track])
        edit.faces = FacesEdit(blurOn: true, analysis: analysis, look: Look.default)
        var prefs = ExportPrefs()
        prefs.codec = codec
        let plan = ExportPlan.make(sourceURL: src, name: "test", edit: edit, prefs: prefs,
                                   uprightSize: CGSize(width: width, height: height), sourceDuration: 1)
        XCTAssertTrue(plan.blockers.isEmpty)
        let (session, out) = try ExportModel.makeSession(plan: plan)
        defer { try? FileManager.default.removeItem(at: out) }

        await withCheckedContinuation { (cont: CheckedContinuation<Void, Never>) in
            session.exportAsynchronously { cont.resume() }
        }
        XCTAssertEqual(session.status, .completed, "\(String(describing: session.error))")
        // What the export session leaves in the user data, and after the scrub every export goes through
        // (`ExportModel.rejection`): nothing.
        let raw = await ExportModel.privacyViolations(in: out)
        print("ONIT E2E export metadata (\(codec)): before the scrub \(raw)")
        let cleared = try ExportScrub.removeUserData(in: out)
        print("ONIT E2E export metadata (\(codec)): udta boxes cleared \(cleared)")

        let after = await ExportModel.privacyViolations(in: out)
        XCTAssertEqual(after, [], "the export still carries: \(after)")

        // And it is a real video.
        let asset = AVURLAsset(url: out)
        let gen = AVAssetImageGenerator(asset: asset)
        gen.appliesPreferredTrackTransform = true
        let (image, _) = try await gen.image(at: CMTime(value: 2, timescale: 10))
        XCTAssertGreaterThan(image.width, 0)
    }
}
