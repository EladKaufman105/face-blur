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

    /// A short solid-colour clip with a GPS location, make and model written into it.
    private func makeTaggedClip() async throws -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("tagged-\(UUID().uuidString).mov")
        try? FileManager.default.removeItem(at: url)
        let writer = try AVAssetWriter(outputURL: url, fileType: .mov)
        writer.metadata = [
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
        let plan = ExportPlan.make(sourceURL: src, name: "test", edit: edit, prefs: ExportPrefs(),
                                   uprightSize: CGSize(width: width, height: height), sourceDuration: 1)
        XCTAssertTrue(plan.blockers.isEmpty)
        let (session, out) = try ExportModel.makeSession(plan: plan)
        defer { try? FileManager.default.removeItem(at: out) }

        await withCheckedContinuation { (cont: CheckedContinuation<Void, Never>) in
            session.exportAsynchronously { cont.resume() }
        }
        XCTAssertEqual(session.status, .completed, "\(String(describing: session.error))")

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
