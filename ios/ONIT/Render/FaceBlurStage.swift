import CoreImage

/// Face blur as a render stage: FaceBlurRenderer (unchanged) drawing the project's blurs on the SOURCE frame.
/// Blur is drawn only when it is on AND the faces are known (`FacesEdit.blurActive`); a pending project is never
/// exported (ExportPlan.blockers), and in the editor its picture is simply not blurred (the alert strip says so).
struct FaceBlurStage: FrameEffect {
    func apply(_ image: CIImage, context: FrameContext) -> CIImage {
        let faces = context.edit.faces
        guard !context.outlinesOnly, faces.blurActive, let analysis = faces.analysis else { return image }
        return FaceBlurRenderer.render(source: image, tracks: analysis.tracks, frame: context.frameIndex, look: faces.look)
    }
}
