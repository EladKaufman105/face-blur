// The timeline: a ruler (tap or drag to scrub) and the lanes the features register (Features.lanes), under a
// playhead. It runs left to right in any language. Time on it is OUTPUT time: lane items come in SOURCE time and
// are mapped through the TimeMap, so a cut part of the video has no bars.
import SwiftUI

private struct PlacedItem: Identifiable {
    var item: LaneItem
    var x: CGFloat
    var w: CGFloat
    var id: String { item.id }
}

struct TimelineView: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var player: PlayerController
    /// The 48 pt timeline of an open tool sheet (docs/parity.md "Timeline densities", mini): a scrubber with thin marks.
    var mini = false

    private let rowH: CGFloat = 16
    private let gap: CGFloat = 5
    private let rulerH: CGFloat = 26
    private let maxRows = 5

    private func laneHeight(_ lane: TimelineLane) -> CGFloat {
        CGFloat(max(1, lane.rows)) * (rowH + gap) + gap
    }

    var body: some View {
        if mini {
            miniBody
        } else {
            fullBody
        }
    }

    static let miniHeight: CGFloat = 48

    /// A scrubber with the lanes drawn as thin marks (one thin row per lane row, at most 5 rows), under the playhead.
    private var miniBody: some View {
        let lanes = Features.lanes(model: model)
        let duration = max(0.001, model.timeMap.outputDuration)
        return GeometryReader { geo in
            let width = geo.size.width
            let playX = CGFloat(min(max(0, player.time), duration) / duration) * width
            ZStack(alignment: .topLeading) {
                Rectangle().fill(Pal.surface3)
                miniMarks(lanes: lanes, width: width, duration: duration)
                Rectangle()
                    .fill(Pal.text)
                    .frame(width: 2, height: geo.size.height)
                    .offset(x: min(max(0, playX - 1), max(0, width - 2)))
            }
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { v in
                        let t = Double(min(max(0, v.location.x), width) / max(1, width)) * duration
                        player.pause()
                        model.seek(output: t)
                    }
            )
        }
        .frame(height: TimelineView.miniHeight)
        .background(Pal.surface, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
        .environment(\.layoutDirection, .leftToRight)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("timeline")
    }

    private func miniMarks(lanes: [TimelineLane], width: CGFloat, duration: Double) -> some View {
        var marks: [(id: String, x: CGFloat, w: CGFloat, y: CGFloat, color: Color)] = []
        var rowBase = 0
        for lane in lanes {
            for item in lane.items() {
                guard let span = model.timeMap.outputSpan(forSourceStart: item.start, end: item.end) else { continue }
                let row = rowBase + max(0, item.row)
                if row >= 5 { continue }
                let x0 = CGFloat(span.start / duration) * width
                let w = item.end <= item.start ? 3 : max(3, CGFloat(span.length / duration) * width)
                let color = item.style == .dimmed ? Pal.outline : lane.group.color
                marks.append((lane.id + "/" + item.id, min(x0, max(0, width - 3)), min(w, max(3, width - x0)), 8 + CGFloat(row) * 7, color))
            }
            rowBase += max(1, lane.rows)
        }
        return ZStack(alignment: .topLeading) {
            Color.clear
            ForEach(marks.indices, id: \.self) { i in
                RoundedRectangle(cornerRadius: 2, style: .continuous)
                    .fill(marks[i].color)
                    .frame(width: marks[i].w, height: 4)
                    .offset(x: marks[i].x, y: marks[i].y)
            }
        }
        .allowsHitTesting(false)
    }

    @ViewBuilder
    private var fullBody: some View {
        let lanes = Features.lanes(model: model)
        let total = lanes.reduce(CGFloat(0)) { $0 + laneHeight($1) }
        let visible = min(total, CGFloat(maxRows) * (rowH + gap) + gap)
        let duration = max(0.001, model.timeMap.outputDuration)
        GeometryReader { geo in
            let width = geo.size.width
            let playX = CGFloat(min(max(0, player.time), duration) / duration) * width
            ZStack(alignment: .topLeading) {
                VStack(spacing: 0) {
                    ruler(width: width, duration: duration)
                    if !lanes.isEmpty {
                        ScrollView(.vertical, showsIndicators: false) {
                            VStack(spacing: 0) {
                                ForEach(lanes.indices, id: \.self) { i in
                                    LaneView(lane: lanes[i], model: model, width: width, duration: duration)
                                        .frame(height: laneHeight(lanes[i]))
                                }
                            }
                        }
                        .frame(height: visible)
                    }
                }
                Rectangle()
                    .fill(Pal.text)
                    .frame(width: 2, height: rulerH + visible)
                    .offset(x: min(max(0, playX - 1), max(0, width - 2)))
                    .allowsHitTesting(false)
            }
        }
        .frame(height: rulerH + visible)
        .background(Pal.surface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .environment(\.layoutDirection, .leftToRight)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("timeline")
    }

    private func tickStep(width: CGFloat, duration: Double) -> Double {
        for s in [0.5, 1, 2, 5, 10, 15, 30, 60, 120, 300, 600, 1800] {
            if CGFloat(s / duration) * width >= 56 { return s }
        }
        return 3600
    }

    private func ruler(width: CGFloat, duration: Double) -> some View {
        let step = tickStep(width: width, duration: duration)
        var ticks: [Double] = []
        var t = 0.0
        while t <= duration && ticks.count < 60 {
            ticks.append(t)
            t += step
        }
        // The last label sits against the right edge: a label that would run into it (or into any one before it) is dropped.
        let labelW: CGFloat = 36
        var labels: [(v: Double, x: CGFloat)] = []
        for v in ticks {
            let x = min(CGFloat(v / duration) * width + 3, max(0, width - 34))
            while let last = labels.last, x < last.x + labelW {
                if v == ticks.last { labels.removeLast() } else { break }
            }
            if let last = labels.last, x < last.x + labelW { continue }
            labels.append((v, x))
        }
        return ZStack(alignment: .topLeading) {
            Rectangle().fill(Pal.surface3)
            ForEach(labels.indices, id: \.self) { i in
                Text(clockString(labels[i].v))
                    .font(.allo(10))
                    .monospacedDigit()
                    .foregroundColor(Pal.muted)
                    .fixedSize()
                    .offset(x: labels[i].x, y: 6)
            }
        }
        .frame(height: rulerH)
        .contentShape(Rectangle())
        .gesture(
            DragGesture(minimumDistance: 0)
                .onChanged { v in
                    let t = Double(min(max(0, v.location.x), width) / max(1, width)) * duration
                    player.pause()
                    model.seek(output: t)
                }
        )
    }
}

private struct LaneView: View {
    let lane: TimelineLane
    let model: EditorModel
    let width: CGFloat
    let duration: Double

    private let rowH: CGFloat = 16
    private let gap: CGFloat = 5

    @State private var dragItem: LaneItem?
    @State private var dragEdge: LaneDragEdge = .move

    private func placed() -> [PlacedItem] {
        var list: [PlacedItem] = []
        for item in lane.items() {
            guard let span = model.timeMap.outputSpan(forSourceStart: item.start, end: item.end) else { continue }
            let x0 = CGFloat(span.start / duration) * width
            let isMarker = item.end <= item.start
            let w = isMarker ? 3 : max(10, CGFloat(span.length / duration) * width)
            list.append(PlacedItem(item: item, x: min(x0, max(0, width - 3)), w: min(w, max(3, width - x0))))
        }
        return list
    }

    private func sourceTime(atX x: CGFloat) -> Double {
        let out = Double(min(max(0, x), width) / max(1, width)) * duration
        return model.timeMap.sourceTime(forOutput: out)
    }

    private func hit(_ p: CGPoint, in list: [PlacedItem]) -> PlacedItem? {
        let row = Int(((p.y - gap) / (rowH + gap)).rounded(.down))
        return list.first { $0.item.row == row && p.x >= $0.x - 6 && p.x <= $0.x + $0.w + 6 }
    }

    private func color(_ item: LaneItem) -> (fill: Color, border: Color) {
        switch item.style {
        case .dimmed: return (Pal.surface2, Pal.outline)
        default: return (lane.group.color.opacity(0.34), lane.group.color)
        }
    }

    var body: some View {
        let list = placed()
        ZStack(alignment: .topLeading) {
            Color.clear
            ForEach(list) { p in
                let c = color(p.item)
                RoundedRectangle(cornerRadius: 6, style: .continuous)
                    .fill(c.fill)
                    .overlay(
                        RoundedRectangle(cornerRadius: 6, style: .continuous)
                            .strokeBorder(c.border, style: StrokeStyle(lineWidth: 1, dash: p.item.style == .dashed ? [4, 3] : []))
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 6, style: .continuous)
                            .stroke(p.item.selected ? Pal.text : Color.clear, lineWidth: 2)
                    )
                    .frame(width: p.w, height: rowH)
                    .offset(x: p.x, y: gap + CGFloat(p.item.row) * (rowH + gap))
            }
        }
        .frame(width: width)
        .contentShape(Rectangle())
        .gesture(
            SpatialTapGesture().onEnded { v in
                lane.tap(item: hit(v.location, in: list)?.item, time: sourceTime(atX: v.location.x), model: model)
            }
        )
        .simultaneousGesture(laneDrag(list), including: lane.supportsDrag ? .all : .subviews)
    }

    private func laneDrag(_ list: [PlacedItem]) -> some Gesture {
        DragGesture(minimumDistance: 8)
            .onChanged { v in
                if dragItem == nil {
                    guard let p = hit(v.startLocation, in: list) else { return }
                    dragItem = p.item
                    if abs(v.startLocation.x - p.x) < 12 { dragEdge = .start }
                    else if abs(v.startLocation.x - (p.x + p.w)) < 12 { dragEdge = .end }
                    else { dragEdge = .move }
                    lane.drag(item: p.item, edge: dragEdge, time: sourceTime(atX: v.location.x), phase: .began, model: model)
                }
                if let item = dragItem {
                    lane.drag(item: item, edge: dragEdge, time: sourceTime(atX: v.location.x), phase: .changed, model: model)
                }
            }
            .onEnded { v in
                if let item = dragItem {
                    lane.drag(item: item, edge: dragEdge, time: sourceTime(atX: v.location.x), phase: .ended, model: model)
                }
                dragItem = nil
            }
    }
}
