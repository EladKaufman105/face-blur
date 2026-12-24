// Faces on the video stage: the blurs' outlines (all of them in the outlines view, the selected one always) and the
// touches that select, add and move a blur. The touches work only while the Faces group is open, so another group's
// own stage gestures never fight with them.
import SwiftUI

struct FacesStageOverlay: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var faces: FacesSession
    /// Observed so the outlines follow the playhead.
    @ObservedObject var player: PlayerController
    /// Where the picture is inside the stage.
    let rect: CGRect

    @State private var dragID: Int?
    @State private var dragStarted = false
    @State private var moving = false
    /// A pinch (two fingers) resizes the selected blur; the touch that was a pinch is no tap and no move.
    @State private var pinchID: Int?
    @State private var pinchBase: Float = 1
    @State private var pinched = false

    /// The source frame <-> stage mapping of the frame on screen: the same transform the render chain applies (the frame
    /// format's crop window and the stabilizer's move), so an outline sits on the face the picture shows and a tap or drag
    /// lands on the face it touches, not on the same fraction of the whole uncropped source.
    private func stageMap() -> StageMap {
        let up = model.uprightSize
        let out = RenderPipeline.outputSize(edit: model.edit, upright: up)
        let toOut = RenderPipeline.sourceToOutput(edit: model.edit, upright: up, frame: model.currentFrame, sourceTime: model.sourceTime,
                                                  outlinesOnly: model.showOutlines, resources: model.renderState.resources)
        return StageMap(toStage: RenderPipeline.sourceToStage(toOut, output: out, rect: rect), source: up)
    }

    /// A track's ellipse in SOURCE pixels at `frame`.
    private func sourceEllipse(_ t: Track, frame: Int) -> FaceEllipse? {
        guard let b = t.box(at: frame) else { return nil }
        let up = model.uprightSize
        return FaceBlurRenderer.ellipse(box: b, width: up.width, height: up.height, padding: model.edit.faces.look.padding, scale: t.scale)
    }

    /// Pixel rect (in the stage's coordinates) of a track's ellipse at `frame`.
    private func ellipseRect(_ t: Track, frame: Int, map: StageMap) -> CGRect? {
        guard let e = sourceEllipse(t, frame: frame) else { return nil }
        return map.stageEllipse(cx: e.cx, cy: e.cy, rx: e.rx, ry: e.ry)
    }

    private func hit(_ p: CGPoint, frame: Int, map: StageMap) -> Int? {
        // Only the picture itself takes a touch; the point is looked up in source pixels.
        guard rect.contains(p), let sp = map.sourcePixels(ofStage: p) else { return nil }
        var best: Int?
        var bestArea = CGFloat.greatestFiniteMagnitude
        for t in model.tracks {
            guard let e = sourceEllipse(t, frame: frame) else { continue }
            let dx = (sp.x - e.cx) / e.rx
            let dy = (sp.y - e.cy) / e.ry
            if dx * dx + dy * dy <= 1 {
                let area = e.rx * e.ry
                if area < bestArea {
                    bestArea = area
                    best = t.id
                }
            }
        }
        return best
    }

    var body: some View {
        ZStack {
            if model.edit.faces.blurActive {
                outlines
                    .allowsHitTesting(false)
            }
            if model.group == .faces && model.edit.faces.blurActive {
                Color.clear
                    .contentShape(Rectangle())
                    .gesture(dragGesture)
                    .simultaneousGesture(pinchGesture)
            }
            // (Never in the outlines view, which shows the video without its blur on purpose.)
            if faces.awaitingBlurredFrame && model.edit.faces.blurOn && !model.showOutlines {
                FacesPreparingCover()
                    .frame(width: rect.width, height: rect.height)
                    .position(x: rect.midX, y: rect.midY)
            }
            notices
                .allowsHitTesting(false)
        }
    }

    /// The preview's label and the add hint, in one column so neither covers the other. The label of a first search
    /// goes to the foot when the subtitles sit at the top (web `subsAtTop`).
    private var notices: some View {
        let notice = FacesPreviewNotice.of(edit: model.edit.faces, running: faces.isRunning,
                                           awaitingBlurredFrame: faces.awaitingBlurredFrame,
                                           outlinesOnly: model.showOutlines)
        let atFoot = FacesPreviewNotice.atFoot(model.edit.subs)
        return VStack(spacing: 6) {
            if notice == .original { FacesOriginalBadge() }
            if notice == .notYetBlurred && !atFoot { FacesNotYetLabel() }
            if faces.addMode {
                Text(L.s("הקש על הפנים שצריך לטשטש"))
                    .font(.allo(13, .medium))
                    .foregroundColor(Pal.onPrimary)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .background(Pal.primary, in: Capsule())
            }
            Spacer(minLength: 0)
            if notice == .notYetBlurred && atFoot { FacesNotYetLabel() }
        }
        .padding(8)
    }

    private var outlines: some View {
        Canvas { ctx, _ in
            let frame = model.currentFrame
            let map = stageMap()
            // A blur partly outside the picture (the crop window) is drawn clipped to it.
            ctx.clip(to: Path(rect))
            for t in model.tracks {
                let selected = t.id == model.selectedTrackID
                if !model.showOutlines && !selected { continue }
                guard let r = ellipseRect(t, frame: frame, map: map) else { continue }
                let path = Path(ellipseIn: r)
                let color: Color = selected ? Pal.amber : (t.off ? Color.white.opacity(0.55) : Pal.primary)
                let style = StrokeStyle(lineWidth: selected ? 3 : 2, dash: t.off ? [6, 4] : [])
                ctx.stroke(path, with: .color(color), style: style)
            }
        }
    }

    private var dragGesture: some Gesture {
        DragGesture(minimumDistance: 0)
            .onChanged { v in
                if !dragStarted {
                    dragStarted = true
                    moving = false
                    dragID = faces.addMode ? nil : hit(v.startLocation, frame: model.currentFrame, map: stageMap())
                }
                guard pinchID == nil, !pinched, let id = dragID, rect.width > 0, rect.height > 0 else { return }
                let dist = hypot(v.translation.width, v.translation.height)
                // A blur that is being followed is not moved (its boxes are about to be replaced).
                if !moving && dist > 6 && !faces.isFollowingTrack(id) {
                    moving = true
                    model.selectTrack(id)
                    model.beginMove(id)
                }
                if moving, let d = stageMap().sourceDelta(ofStage: v.translation) {
                    model.move(id, dx: Float(d.width), dy: Float(d.height))
                }
            }
            .onEnded { v in
                let dist = hypot(v.translation.width, v.translation.height)
                if pinched {
                    // The touch was a pinch: nothing else happens.
                } else if moving {
                    model.endMove()
                } else if dist < 8 {
                    if faces.addMode {
                        // The tap is mapped back through the picture's crop and move to a SOURCE point; one that is not on
                        // the source frame puts nothing.
                        if rect.contains(v.location), rect.width > 0, rect.height > 0,
                           let f = stageMap().sourceFraction(ofStage: v.location) {
                            model.addManual(atFractionX: f.x, y: f.y)
                        }
                    } else {
                        model.selectTrack(hit(v.location, frame: model.currentFrame, map: stageMap()))
                    }
                }
                dragStarted = false
                moving = false
                dragID = nil
                pinched = false
            }
    }

    /// "Faces: resize blur on video": two fingers on the video resize the selected blur (the slider in its card does the same).
    /// The whole pinch is ONE undo step.
    private var pinchGesture: some Gesture {
        MagnificationGesture()
            .onChanged { m in
                guard !faces.addMode, !faces.isFollowing, let t = model.selectedTrack,
                      t.box(at: model.currentFrame) != nil else { return }
                if pinchID == nil {
                    if moving {
                        model.endMove()
                        moving = false
                    }
                    dragID = nil
                    pinched = true
                    pinchID = t.id
                    pinchBase = t.scale
                    model.beginGesture(L.s("גודל"))
                }
                if let id = pinchID {
                    model.setScaleLive(id, pinchBase * Float(m))
                }
            }
            .onEnded { _ in
                if pinchID != nil {
                    model.endGesture()
                    pinchID = nil
                }
            }
    }
}
