import SwiftUI
import AVFoundation

/// The player with the blur outlines drawn over it; taps and drags on it select, add and move blurs.
struct VideoStage: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var player: PlayerController
    @EnvironmentObject private var settings: AppSettings

    @State private var dragID: Int?
    @State private var dragStarted = false
    @State private var moving = false

    private func fitRect(container: CGSize) -> CGRect {
        let vw = model.size.width, vh = model.size.height
        guard vw > 0, vh > 0, container.width > 0, container.height > 0 else {
            return CGRect(origin: .zero, size: container)
        }
        let s = min(container.width / vw, container.height / vh)
        let w = vw * s, h = vh * s
        return CGRect(x: (container.width - w) / 2, y: (container.height - h) / 2, width: w, height: h)
    }

    /// Pixel rect (in the stage's coordinates) of a track's ellipse at `frame`.
    private func ellipseRect(_ t: Track, frame: Int, rect: CGRect) -> CGRect? {
        guard let b = t.box(at: frame) else { return nil }
        let e = FaceBlurRenderer.ellipse(box: b, width: rect.width, height: rect.height,
                                         padding: model.look.padding, scale: t.scale)
        return CGRect(x: rect.minX + e.cx - e.rx, y: rect.minY + e.cy - e.ry, width: 2 * e.rx, height: 2 * e.ry)
    }

    private func hit(_ p: CGPoint, frame: Int, rect: CGRect) -> Int? {
        var best: Int?
        var bestArea = CGFloat.greatestFiniteMagnitude
        for t in model.tracks {
            guard let r = ellipseRect(t, frame: frame, rect: rect) else { continue }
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
        GeometryReader { geo in
            let rect = fitRect(container: geo.size)
            ZStack {
                Color.black
                PlayerView(player: player.player)
                outlines(rect: rect)
                    .allowsHitTesting(false)
                Color.clear
                    .contentShape(Rectangle())
                    .gesture(dragGesture(rect: rect))
                if model.addMode {
                    VStack {
                        Text(settings.t(.tapToBlur))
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
            .clipped()
        }
        .environment(\.layoutDirection, .leftToRight)
    }

    private func outlines(rect: CGRect) -> some View {
        Canvas { ctx, _ in
            let frame = Analysis.frameAt(model.times, player.time)
            for t in model.tracks {
                let selected = t.id == model.selectedID
                if !model.showOutlines && !selected { continue }
                guard let r = ellipseRect(t, frame: frame, rect: rect) else { continue }
                let path = Path(ellipseIn: r)
                let color: Color = selected ? Pal.amber : (t.off ? Color.white.opacity(0.55) : Pal.primary)
                let style = StrokeStyle(lineWidth: selected ? 3 : 2, dash: t.off ? [6, 4] : [])
                ctx.stroke(path, with: .color(color), style: style)
            }
        }
    }

    private func dragGesture(rect: CGRect) -> some Gesture {
        DragGesture(minimumDistance: 0)
            .onChanged { v in
                if !dragStarted {
                    dragStarted = true
                    moving = false
                    dragID = model.addMode ? nil : hit(v.startLocation, frame: model.currentFrame, rect: rect)
                }
                guard let id = dragID, rect.width > 0, rect.height > 0 else { return }
                let dist = hypot(v.translation.width, v.translation.height)
                if !moving && dist > 6 {
                    moving = true
                    model.select(id)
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
                    if model.addMode {
                        if rect.contains(v.location), rect.width > 0, rect.height > 0 {
                            model.addManual(atFractionX: (v.location.x - rect.minX) / rect.width,
                                            y: (v.location.y - rect.minY) / rect.height)
                        }
                    } else {
                        model.select(hit(v.location, frame: model.currentFrame, rect: rect))
                    }
                }
                dragStarted = false
                moving = false
                dragID = nil
            }
    }
}
