import SwiftUI
import AVFoundation

/// The player, with each feature's overlay on top (StageOverlays).
struct VideoStage: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var player: PlayerController

    /// Where the picture is inside the stage (aspect fit). Today the picture has the source's shape; the Picture
    /// feature's frame format will change `RenderPipeline.outputSize`, and this follows it.
    private func fitRect(container: CGSize) -> CGRect {
        let size = RenderPipeline.outputSize(edit: model.edit, upright: model.uprightSize)
        let vw = size.width, vh = size.height
        guard vw > 0, vh > 0, container.width > 0, container.height > 0 else {
            return CGRect(origin: .zero, size: container)
        }
        let s = min(container.width / vw, container.height / vh)
        let w = vw * s, h = vh * s
        return CGRect(x: (container.width - w) / 2, y: (container.height - h) / 2, width: w, height: h)
    }

    var body: some View {
        GeometryReader { geo in
            let rect = fitRect(container: geo.size)
            ZStack {
                Color.black
                // (One picture of a player shows at a time: gone while the full screen has it, made again after.)
                if !model.fullPreview { PlayerView(player: player.player) }
                StageOverlays(model: model, rect: rect)
            }
            .clipped()
        }
        .environment(\.layoutDirection, .leftToRight)
    }
}

/// Each feature's overlay on the stage: one line per feature. `rect` is where the picture is inside the stage; a
/// feature that draws in source coordinates maps them with it. An overlay takes touches only while its group is
/// open (`model.group`).
struct StageOverlays: View {
    @ObservedObject var model: EditorModel
    let rect: CGRect

    var body: some View {
        ZStack {
            SubsCueStage(model: model, rect: rect)   // Subtitles: a tap on the subtitle opens its dialog (under the faces)
            FacesStageOverlay(model: model, faces: model.faces, player: model.player, rect: rect)
            PictureSafeZoneOverlay(model: model, rect: rect)   // Picture: the safe-zone guides (a view aid, never exported)
        }
    }
}
