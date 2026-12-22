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

    /// Pixel rect (in the stage's coordinates) of a track's ellipse at `frame`.
    private func ellipseRect(_ t: Track, frame: Int) -> CGRect? {
        guard let b = t.box(at: frame) else { return nil }
        let e = FaceBlurRenderer.ellipse(box: b, width: rect.width, height: rect.height,
                                         padding: model.edit.faces.look.padding, scale: t.scale)
        return CGRect(x: rect.minX + e.cx - e.rx, y: rect.minY + e.cy - e.ry, width: 2 * e.rx, height: 2 * e.ry)
    }

    private func hit(_ p: CGPoint, frame: Int) -> Int? {
        var best: Int?
        var bestArea = CGFloat.greatestFiniteMagnitude
        for t in model.tracks {
            guard let r = ellipseRect(t, frame: frame) else { continue }
            let rx = r.width / 2, ry = r.height / 2
            let dx = (p.x - r.midX) / rx
            let dy = (p.y - r.midY) / ry
            if dx * dx + dy * dy <= 1 {
                let area = rx * ry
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
            }
            if faces.addMode {
                VStack {
                    Text(L.s("הקש על הסרטון במקום שצריך לטשטש"))
                        .font(.allo(13, .medium))
                        .foregroundColor(Pal.onPrimary)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .background(Pal.primary, in: Capsule())
                        .padding(.top, 10)
                    Spacer()
                }
                .allowsHitTesting(false)
            }
        }
    }

    private var outlines: some View {
        Canvas { ctx, _ in
            let frame = model.currentFrame
            for t in model.tracks {
                let selected = t.id == model.selectedTrackID
                if !model.showOutlines && !selected { continue }
                guard let r = ellipseRect(t, frame: frame) else { continue }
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
                    dragID = faces.addMode ? nil : hit(v.startLocation, frame: model.currentFrame)
                }
                guard let id = dragID, rect.width > 0, rect.height > 0 else { return }
                let dist = hypot(v.translation.width, v.translation.height)
                if !moving && dist > 6 {
                    moving = true
                    model.selectTrack(id)
                    model.beginMove(id)
                }
                if moving {
                    model.move(id, dx: Float(v.translation.width / rect.width), dy: Float(v.translation.height / rect.height))
                }
            }
            .onEnded { v in
                let dist = hypot(v.translation.width, v.translation.height)
                if moving {
                    model.endMove()
                } else if dist < 8 {
                    if faces.addMode {
                        if rect.contains(v.location), rect.width > 0, rect.height > 0 {
                            model.addManual(atFractionX: (v.location.x - rect.minX) / rect.width,
                                            y: (v.location.y - rect.minY) / rect.height)
                        }
                    } else {
                        model.selectTrack(hit(v.location, frame: model.currentFrame))
                    }
                }
                dragStarted = false
                moving = false
                dragID = nil
            }
    }
}
