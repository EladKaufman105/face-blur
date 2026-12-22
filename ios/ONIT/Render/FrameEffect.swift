// The render chain: an ordered list of stages, each turning a CIImage into a CIImage. The preview (AVPlayer)
// and the export (AVAssetExportSession) both run the SAME chain through ONE AVVideoComposition
// (VideoCompositionFactory), so what you see is what you save.
//
// Adding a feature's stage: write a struct that conforms to FrameEffect (stateless: it is called from
// AVFoundation's render threads, so it may only read `context`), and add one line to FrameEffectChain.standard().
import CoreImage
import CoreGraphics

/// What a stage knows about the frame it is drawing.
struct FrameContext {
    /// Output time in seconds: the player's and the export's clock (after cuts).
    var time: Double
    /// The same moment in the SOURCE video's clock (TimeMap.sourceTime(forOutput:)). Anything that was
    /// measured on the source (detections, subtitle timings) is looked up by this.
    var sourceTime: Double
    /// The frame's index in the SOURCE video (`Analysis.times`); about `sourceTime * 30` when the video has no
    /// analysis. Face blur looks its boxes up by this, never by output time.
    var frameIndex: Int
    /// The source frame, upright, in pixels (what the first stage receives).
    var uprightSize: CGSize
    /// The size of the final picture, in pixels (the format and the export's resolution applied).
    var renderSize: CGSize
    /// A snapshot of the edit (a value: safe to read from any thread).
    var edit: EditModel
    /// The editor's "outlines" view: stages that hide something (face blur) leave the picture alone, the editor
    /// draws outlines over it. Never true in an export.
    var outlinesOnly: Bool
    /// The masks and the stabilizer's path of this render (an export's are pinned when it starts), and where a stage
    /// reports a failure (an export then fails closed). The project's id is `resources.projectKey`.
    var resources: RenderResources = RenderResources.detached
}

protocol FrameEffect {
    /// `image` has its origin at (0, 0). Return an image with its origin at (0, 0) too; a stage that changes the
    /// picture's size (the frame format) returns the new size, and later stages see it.
    func apply(_ image: CIImage, context: FrameContext) -> CIImage
}

enum FrameEffectChain {
    /// The stages in order. Source-space stages come first: the background and the face blur work on the whole
    /// source frame, with source coordinates and the source frame index, so they stay right when the frame
    /// format crops the picture afterwards (and a face the crop cuts through is still blurred). The stages that
    /// work on the final picture come last.
    static func standard() -> [FrameEffect] {
        [
            PictureBackgroundStage(),   // Picture: background replacement, on the source frame, before the face blur (the blur is drawn over the new background)
            FaceBlurStage(),         // Faces: privacy first, on the uncropped source frame
            SteadyStage(),           // Cut: the stabilizer moves the already blurred picture (so every blur moves with its face)
            PictureFrameFormatStage(),  // Picture: 9:16, 1:1, 4:5 (changes the size; RenderPipeline.outputSize agrees)
            PictureWatermarkStage(),    // Picture: the watermark, on the final picture
            SubsStage(),             // Subtitles: burn-in, on the final picture (by context.sourceTime), LAST
        ]
    }
}
