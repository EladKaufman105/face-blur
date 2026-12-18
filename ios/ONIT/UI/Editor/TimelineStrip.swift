import SwiftUI

/// One row per blur as a capsule over its frames, under a playhead. The top bar scrubs; a tap on a row selects it.
struct TimelineStrip: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var player: PlayerController
    @EnvironmentObject private var settings: AppSettings

    private let rowH: CGFloat = 16
    private let gap: CGFloat = 5
    private let rulerH: CGFloat = 26
    private let maxRows = 5

    private var rowsHeight: CGFloat {
        let n = max(1, min(model.tracks.count, maxRows))
        return CGFloat(n) * (rowH + gap) + gap
    }

    var body: some View {
        GeometryReader { geo in
            let width = geo.size.width
            let total = max(1, model.times.count)
            let playX = CGFloat(Analysis.frameAt(model.times, player.time)) / CGFloat(total) * width
            ZStack(alignment: .topLeading) {
                VStack(spacing: 0) {
                    ruler(width: width, total: total)
                    ScrollView(.vertical, showsIndicators: false) {
                        VStack(spacing: gap) {
                            ForEach(model.tracks) { t in
                                row(t, width: width, total: total)
                            }
                        }
                        .padding(.vertical, gap)
                    }
                    .frame(height: rowsHeight)
                }
                Rectangle()
                    .fill(Pal.text)
                    .frame(width: 2, height: rulerH + rowsHeight)
                    .offset(x: min(max(0, playX - 1), max(0, width - 2)))
                    .allowsHitTesting(false)
            }
        }
        .frame(height: rulerH + rowsHeight)
        .background(Pal.surface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .environment(\.layoutDirection, .leftToRight)
    }

    private func ruler(width: CGFloat, total: Int) -> some View {
        Rectangle()
            .fill(Pal.surface3)
            .frame(height: rulerH)
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { v in
                        let f = Int((v.location.x / max(1, width) * CGFloat(total)).rounded(.down))
                        model.player.pause()
                        model.seek(toFrame: f)
                    }
            )
    }

    private func row(_ t: Track, width: CGFloat, total: Int) -> some View {
        let x0 = CGFloat(t.first) / CGFloat(total) * width
        let w = max(10, CGFloat(t.count) / CGFloat(total) * width)
        let selected = t.id == model.selectedID
        return ZStack(alignment: .leading) {
            Color.clear
            Capsule()
                .fill(t.off ? Pal.outline : (t.manual ? Pal.amber : Pal.primary))
                .overlay(Capsule().stroke(selected ? Pal.text : Color.clear, lineWidth: 2))
                .frame(width: min(w, max(10, width - x0)), height: rowH)
                .offset(x: min(x0, max(0, width - 10)))
        }
        .frame(height: rowH)
        .contentShape(Rectangle())
        .gesture(
            SpatialTapGesture().onEnded { v in
                model.select(t.id)
                let f = Int((v.location.x / max(1, width) * CGFloat(total)).rounded(.down))
                let clamped = min(max(f, t.first), t.last)
                model.player.pause()
                model.seek(toFrame: clamped)
            }
        )
    }
}
