// The timeline, as the Android app's (A/ui/EditorScreen.kt `Timeline` and `timelineGestures`): a ruler, the
// filmstrip, the subtitles' and the sounds' lanes, the rows of blurs, the cut stretches shaded over all of them,
// under a playhead fixed in the middle. It runs left to right in any language, on SOURCE time.
//
// Drag to scrub (with a fling) or to scroll the blur rows, drag a selected piece's edge to trim it (a selected sound
// effect moves), pinch to zoom, tap to select. What a tap or a drag does to a piece is the feature's lane
// (Features.lanes); what is drawn comes from `TimelineContent`.
import SwiftUI

/// How far the timeline is zoomed (points per second): kept by the editor, changed by a pinch or the transport's buttons.
final class TimelineZoom: ObservableObject {
    static let min: CGFloat = 8
    static let max: CGFloat = 900

    @Published var pxPerSec: CGFloat = 56
    /// Zoomed once to fit a short video; after that, the zoom is the user's.
    var fitted = false

    func set(_ v: CGFloat) {
        pxPerSec = Swift.min(TimelineZoom.max, Swift.max(TimelineZoom.min, v))
    }

    func fit(width: CGFloat, duration: Double) {
        guard !fitted, width > 1, duration > 0 else { return }
        fitted = true
        let fit = width * 0.45 / CGFloat(duration)
        if fit > pxPerSec { pxPerSec = Swift.min(fit, 300) }
    }
}

/// Where things are on the timeline right now.
private struct TimelineGeo {
    static let handle: CGFloat = 14
    /// A handle is grabbed anywhere within a finger's width of it.
    static let grab: CGFloat = 48

    var width: CGFloat
    var pps: CGFloat
    /// The source time under the playhead.
    var now: Double
    var lanes: TimelineLanes
    var content: TimelineContent
    var rows: [[TimelineClip]]
    var rowScroll: CGFloat
    var selection: EditorSelection?

    var cx: CGFloat { return width / 2 }
    func x(_ t: Double) -> CGFloat { return cx + CGFloat(t - now) * pps }
    func time(_ px: CGFloat) -> Double { return now + Double((px - cx) / pps) }
    func rowY(_ r: Int) -> CGFloat { return lanes.rowsTop + CGFloat(r) * TimelineLanes.rowPitch - rowScroll }

    func soundX1(_ c: TimelineClip) -> CGFloat { return Swift.max(x(c.end), x(c.start) + TimelineLanes.sfxH * 1.6) }

    func soundAt(_ p: CGPoint) -> TimelineClip? {
        guard let top = lanes.sfxTop, p.y >= top, p.y <= top + TimelineLanes.sfxH else { return nil }
        return content.sounds.last { p.x >= x($0.start) && p.x <= soundX1($0) }
    }

    func cueAt(_ p: CGPoint) -> TimelineClip? {
        guard let top = lanes.subsTop, p.y >= top, p.y <= top + TimelineLanes.subsH else { return nil }
        return content.cues.first { p.x >= x($0.start) && p.x <= x($0.end) }
    }

    func clipAt(_ p: CGPoint) -> TimelineClip? {
        guard p.y >= lanes.rowsTop - 6 else { return nil }
        for (r, row) in rows.enumerated() {
            let y = rowY(r)
            if p.y >= y && p.y <= y + TimelineLanes.rowH { return row.first { p.x >= x($0.start) && p.x <= x($0.end) } }
        }
        return nil
    }

    private func edge(_ p: CGPoint, _ c: TimelineClip) -> LaneDragEdge? {
        let x0 = x(c.start), x1 = x(c.end), h = TimelineGeo.handle / 2, g = TimelineGeo.grab / 2
        let s = abs(p.x - (x0 - h)) <= g, e = abs(p.x - (x1 + h)) <= g
        // On a short piece the two areas overlap: the nearer edge wins.
        if s && e { return abs(p.x - x0) <= abs(p.x - x1) ? .start : .end }
        return s ? .start : (e ? .end : nil)
    }

    private func selected(_ lane: String) -> String? {
        return selection?.lane == lane ? selection?.id : nil
    }

    /// The selected subtitle's handle under `p`.
    func cueHandle(_ p: CGPoint) -> (TimelineClip, LaneDragEdge)? {
        guard let top = lanes.subsTop, let id = selected(SubsLane.laneID), let c = content.cues.first(where: { $0.id == id }),
              p.y >= top - TimelineLanes.subsH * 0.4, p.y <= top + TimelineLanes.subsH * 1.4, let e = edge(p, c) else { return nil }
        return (c, e)
    }

    /// The selected blur's handle under `p`.
    func clipHandle(_ p: CGPoint) -> (TimelineClip, LaneDragEdge)? {
        guard let id = selected(EditorModel.facesLane) else { return nil }
        for (r, row) in rows.enumerated() {
            guard let c = row.first(where: { $0.id == id }) else { continue }
            let y = rowY(r)
            guard p.y >= y - TimelineLanes.rowH * 0.4, p.y <= y + TimelineLanes.rowH * 1.4, let e = edge(p, c) else { return nil }
            return (c, e)
        }
        return nil
    }

    private func cutX(_ c: TimeSpan) -> (CGFloat, CGFloat) {
        let x0 = x(c.start)
        return (x0, Swift.max(x(c.end), x0 + TimelineGeo.grab))
    }

    /// The cut stretch under `p` (the shade over every lane, at least a finger's width).
    func cutAt(_ p: CGPoint) -> TimeSpan? {
        guard p.y >= lanes.stripTop else { return nil }
        return content.cuts.first { c in
            let (x0, x1) = cutX(c)
            return p.x >= x0 && p.x <= x1
        }
    }

    /// The cut whose edge (a handle's width) is under `p`: its bar opens there even over a piece.
    func cutEdgeAt(_ p: CGPoint) -> TimeSpan? {
        guard p.y >= lanes.stripTop else { return nil }
        return content.cuts.first { c in
            let (x0, x1) = cutX(c)
            return abs(p.x - x0) <= TimelineGeo.handle / 2 || abs(p.x - x1) <= TimelineGeo.handle / 2
        }
    }
}

/// One finger on the timeline.
private struct TimelineTouch {
    enum Mode { case undecided, scrub, rows, trim, zoom, move }
    var mode = Mode.undecided
    var geo: TimelineGeo
    /// Where the finger went down.
    var start: CGPoint
    var last = CGSize.zero
    var time: Double
    /// The lane as it was when the drag began (a trim is made from the piece as it was then).
    var lane: TimelineLane?
    var item: LaneItem?
    var edge = LaneDragEdge.move
    /// The player's place before a trim showed the edge's frame.
    var output = 0.0
    var rowScroll: CGFloat = 0
    var dragTime = 0.0
}

struct TimelineView: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var player: PlayerController
    @ObservedObject var zoom: TimelineZoom
    @ObservedObject var thumbs: TimelineThumbnails
    @ObservedObject private var cut = CutSession.shared
    var density = TimelineDensity.full
    var open = TimelineOpenLane.blur
    /// The phone: only as many rows of blurs as there are.
    var fitRows = true
    /// A tap on the mini timeline that hit no cut (the phone: the sheet opens at half).
    var onMiniTap: (() -> Void)?

    @State private var touch: TimelineTouch?
    @State private var pinchBase: CGFloat?
    @State private var scrubTime: Double?
    @State private var rowScroll: CGFloat = 0
    @State private var fling: Task<Void, Never>?
    @GestureState private var touching = false
    @GestureState private var pinching = false

    private static let shade = Color(.sRGB, red: 5 / 255, green: 6 / 255, blue: 12 / 255, opacity: 0.8)
    private static let mark = Color(.sRGB, red: 1, green: 77 / 255, blue: 109 / 255, opacity: 1)

    var body: some View {
        let content = TimelineContent.make(edit: model.edit)
        let lanes = TimelineLanes.make(density: density, open: open, hasSubs: !content.cues.isEmpty,
                                       hasSfx: !content.sounds.isEmpty, rows: content.rows.count, fitRows: fitRows)
        GeometryReader { geo in
            let g = geometry(width: geo.size.width, content: content, lanes: lanes)
            let loaded = thumbs.version
            Canvas { context, size in
                _ = loaded
                draw(&context, size, g)
            }
            .contentShape(Rectangle())
            .gesture(drag(g))
            .simultaneousGesture(pinch)
            .onAppear { zoom.fit(width: geo.size.width, duration: model.sourceDuration) }
            .onChange(of: model.selection) { _ in reveal(g) }
        }
        .background(Pal.surface2)
        .environment(\.layoutDirection, .leftToRight)
        .onChange(of: touching) { down in
            // A gesture the system took away never ends: it is ended here, after onEnded had its turn.
            if !down { DispatchQueue.main.async { if touch != nil { finish(nil) } } }
        }
        .onChange(of: pinching) { down in if !down { pinchBase = nil } }
        .onChange(of: player.isPlaying) { playing in
            guard playing else { return }
            stopFling()
            if model.selection?.lane == CutFeature.laneID { model.selection = nil }
        }
        .onDisappear {
            stopFling()
            if touch != nil { finish(nil) }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityValue(clockString(model.sourceTime))
        .accessibilityAdjustableAction { direction in
            switch direction {
            case .increment: model.step(1)
            case .decrement: model.step(-1)
            @unknown default: break
            }
        }
        .accessibilityIdentifier("timeline")
    }

    private func geometry(width: CGFloat, content: TimelineContent, lanes: TimelineLanes) -> TimelineGeo {
        let rows = lanes.showRows ? content.rows : []
        let most = maxScroll(rows: rows.count, lanes: lanes)
        return TimelineGeo(width: width, pps: zoom.pxPerSec, now: scrubTime ?? model.sourceTime, lanes: lanes,
                           content: content, rows: rows, rowScroll: min(rowScroll, most), selection: model.selection)
    }

    private func maxScroll(rows: Int, lanes: TimelineLanes) -> CGFloat {
        return max(0, CGFloat(rows - max(1, lanes.visibleRows)) * TimelineLanes.rowPitch)
    }

    /// The selected blur's row is brought into view.
    private func reveal(_ g: TimelineGeo) {
        guard let s = model.selection, s.lane == EditorModel.facesLane,
              let r = g.rows.firstIndex(where: { row in row.contains { $0.id == s.id } }) else { return }
        let top = CGFloat(r) * TimelineLanes.rowPitch
        let room = CGFloat(max(1, g.lanes.visibleRows)) * TimelineLanes.rowPitch
        if top < rowScroll { rowScroll = top }
        if top + TimelineLanes.rowPitch > rowScroll + room { rowScroll = top + TimelineLanes.rowPitch - room }
    }

    // MARK: Gestures

    private var pinch: some Gesture {
        MagnifyGesture()
            .updating($pinching) { _, down, _ in down = true }
            .onChanged { v in
                if pinchBase == nil {
                    pinchBase = zoom.pxPerSec
                    zoom.fitted = true
                    endPieceDrag()
                    touch?.mode = .zoom
                }
                zoom.set((pinchBase ?? zoom.pxPerSec) * v.magnification)
            }
            .onEnded { _ in pinchBase = nil }
    }

    private func drag(_ g: TimelineGeo) -> some Gesture {
        DragGesture(minimumDistance: 0)
            .updating($touching) { _, down, _ in down = true }
            .onChanged { v in move(v, g) }
            .onEnded { v in finish(v) }
    }

    private func lane(_ id: String) -> TimelineLane? {
        return Features.lanes(model: model).first { $0.id == id }
    }

    private func move(_ v: DragGesture.Value, _ g: TimelineGeo) {
        if touch == nil {
            stopFling()
            player.pause()
            touch = TimelineTouch(geo: g, start: v.startLocation, time: g.now, rowScroll: g.rowScroll)
            if pinchBase != nil { touch?.mode = .zoom }
        }
        guard var t = touch, t.mode != .zoom else { return }
        let dx = v.translation.width - t.last.width, dy = v.translation.height - t.last.height
        t.last = v.translation
        if t.mode == .undecided && hypot(v.translation.width, v.translation.height) > 8 {
            begin(&t, v)
        }
        switch t.mode {
        case .scrub:
            t.time = min(max(0, t.time - Double(dx / zoom.pxPerSec)), model.sourceDuration)
            scrub(to: t.time)
        case .rows:
            t.rowScroll = min(max(0, t.rowScroll - dy), maxScroll(rows: t.geo.rows.count, lanes: t.geo.lanes))
            rowScroll = t.rowScroll
        case .trim, .move:
            if let item = t.item, let l = t.lane {
                // The finger's time on the timeline as it was when the drag began (the playhead shows the edge's frame).
                var time = min(max(0, t.geo.time(v.location.x)), model.sourceDuration)
                if t.mode == .trim && t.edge == .end && l.id == EditorModel.facesLane {
                    time = max(0, time - 1 / max(1, model.fps) + 0.001)
                }
                t.dragTime = time
                l.drag(item: item, edge: t.edge, time: time, phase: .changed, model: model)
                if t.mode == .trim {
                    model.seek(output: TimelineMath.keptOutput(model.timeMap, source: time))
                }
            }
        case .undecided, .zoom:
            break
        }
        touch = t
    }

    /// The finger has moved: what the drag is.
    private func begin(_ t: inout TimelineTouch, _ v: DragGesture.Value) {
        let g = t.geo, p = v.startLocation
        let across = abs(v.translation.width) >= abs(v.translation.height)
        var laneID: String?
        var clip: TimelineClip?
        if across, let s = g.soundAt(p), g.selection == EditorSelection(lane: SoundSession.laneID, id: s.id) {
            (laneID, clip, t.mode, t.edge) = (SoundSession.laneID, s, .move, .move)
        } else if case let (c, edge)? = g.cueHandle(p) {
            (laneID, clip, t.mode, t.edge) = (SubsLane.laneID, c, .trim, edge)
        } else if case let (c, edge)? = g.clipHandle(p), !model.faces.isFollowingTrack(Int(c.id) ?? -1) {
            (laneID, clip, t.mode, t.edge) = (EditorModel.facesLane, c, .trim, edge)
        } else {
            t.mode = across ? .scrub : .rows
            return
        }
        guard let id = laneID, let c = clip, let l = lane(id) else {
            t.mode = .scrub
            return
        }
        let item = LaneItem(id: c.id, start: c.start, end: c.end)
        t.lane = l
        t.item = item
        t.output = player.time
        // The trimmed timeline stays put under the finger.
        scrubTime = g.now
        t.dragTime = g.time(p.x)
        l.drag(item: item, edge: t.edge, time: t.dragTime, phase: .began, model: model)
    }

    /// Ends a trim or a move (one undo step).
    private func endPieceDrag() {
        guard var t = touch, t.mode == .trim || t.mode == .move, let item = t.item, let l = t.lane else { return }
        l.drag(item: item, edge: t.edge, time: t.dragTime, phase: .ended, model: model)
        if t.mode == .trim { model.seek(output: t.output) }
        scrubTime = nil
        t.item = nil
        t.mode = .zoom
        touch = t
    }

    /// The finger is up (`v` nil: the gesture was taken away).
    private func finish(_ v: DragGesture.Value?) {
        guard let t = touch else { return }
        switch t.mode {
        case .undecided:
            scrubTime = nil
            if v != nil { tap(t) }
        case .scrub:
            let speed = v?.velocity.width ?? 0
            if abs(speed) > 150 { startFling(from: t.time, speed: -Double(speed / zoom.pxPerSec)) } else { scrubTime = nil }
        case .trim, .move:
            endPieceDrag()
        case .rows, .zoom:
            scrubTime = nil
        }
        touch = nil
    }

    private func tap(_ t: TimelineTouch) {
        let g = t.geo, p = t.start
        // Any touch on the timeline closes a cut's bar; a tap on a cut opens it again.
        if model.selection?.lane == CutFeature.laneID { model.selection = nil }
        if density != .mini && p.y < g.lanes.stripTop {
            scrub(to: min(max(0, g.time(p.x)), model.sourceDuration))
            scrubTime = nil
            return
        }
        // What is under the finger wins: a sound, a subtitle or a blur, also inside a cut. The cut's bar opens on the
        // filmstrip, an empty lane, or at a cut's edge.
        let sound = g.soundAt(p)
        let cue = sound == nil ? g.cueAt(p) : nil
        let clip = sound == nil && cue == nil ? g.clipAt(p) : nil
        let onPiece = sound != nil || cue != nil || clip != nil
        if let c = onPiece ? g.cutEdgeAt(p) : g.cutAt(p) {
            model.selection = EditorSelection(lane: CutFeature.laneID, id: CutFeature.itemID(c))
        } else if density == .mini, let mini = onMiniTap {
            mini()
        } else if let piece = sound ?? cue ?? clip {
            let id = sound != nil ? SoundSession.laneID : (cue != nil ? SubsLane.laneID : EditorModel.facesLane)
            lane(id)?.tap(item: LaneItem(id: piece.id, start: piece.start, end: piece.end), time: g.time(p.x), model: model)
        } else if p.y > g.lanes.rowsTop - 4 {
            model.selection = nil
        }
    }

    // MARK: Scrubbing

    /// Shows source time `t` on the timeline and its frame (inside a cut: the next kept one) in the player.
    private func scrub(to t: Double) {
        scrubTime = t
        model.seek(output: TimelineMath.keptOutput(model.timeMap, source: t))
    }

    private func startFling(from start: Double, speed: Double) {
        stopFling()
        let duration = model.sourceDuration
        fling = Task { @MainActor in
            var t = start
            var v = speed
            while !Task.isCancelled && abs(v) * Double(zoom.pxPerSec) > 20 && t >= 0 && t <= duration {
                try? await Task.sleep(nanoseconds: 16_000_000)
                if Task.isCancelled { return }
                t += v * 0.016
                v *= exp(-0.016 * 4.2)
                scrub(to: min(max(0, t), duration))
                if t <= 0 || t >= duration { break }
            }
            if !Task.isCancelled { scrubTime = nil }
        }
    }

    private func stopFling() {
        fling?.cancel()
        fling = nil
        scrubTime = nil
    }

    // MARK: Drawing

    private func draw(_ context: inout GraphicsContext, _ size: CGSize, _ g: TimelineGeo) {
        let lanes = g.lanes
        let duration = max(0.001, model.sourceDuration)
        let vx0 = g.x(0), vx1 = g.x(duration)
        let mini = density == .mini

        if !mini { drawRuler(&context, size, g, duration) }

        // Filmstrip.
        let strip = CGRect(x: vx0, y: lanes.stripTop, width: max(0, vx1 - vx0), height: lanes.stripH)
        context.fill(Path(roundedRect: strip, cornerRadius: 6), with: .color(Pal.surface3))
        var film = context
        film.clip(to: Path(strip))
        let cell = lanes.stripH
        for tile in TimelineMath.tiles(width: size.width, originX: vx0, pxPerSec: g.pps, cell: cell, duration: duration,
                                       step: thumbs.step, count: thumbs.count) {
            guard let image = thumbs.near(tile.index) else { continue }
            film.draw(Image(decorative: image, scale: 1), in: CGRect(x: tile.x, y: lanes.stripTop, width: cell + 1, height: cell))
        }

        if mini { drawMarks(&context, size, g) }
        if let top = lanes.subsTop { drawSubs(&context, size, g, top) }
        if let top = lanes.sfxTop { drawSounds(&context, size, g, top) }
        if lanes.showRows { drawRows(&context, size, g) }
        drawCuts(&context, size, g)
        drawLaneIcons(&context, size, g)

        // Playhead.
        context.fill(Path(CGRect(x: g.cx - 1, y: 0, width: 2, height: size.height)), with: .color(Pal.text))
        context.fill(Path(ellipseIn: CGRect(x: g.cx - 4, y: -1, width: 8, height: 8)), with: .color(Pal.text))
    }

    private func drawRuler(_ context: inout GraphicsContext, _ size: CGSize, _ g: TimelineGeo, _ duration: Double) {
        let h = g.lanes.rulerH
        let major = TimelineMath.rulerStep(pxPerSec: g.pps)
        var s = max(0, (g.time(0) / major).rounded(.down) * major)
        while s <= duration && g.x(s) <= size.width + 40 {
            let x = g.x(s)
            context.fill(Path(CGRect(x: x - 0.5, y: h - 5, width: 1, height: 5)), with: .color(Pal.outline))
            let half = g.x(s + major / 2)
            if half < g.x(duration) {
                context.fill(Path(ellipseIn: CGRect(x: half - 1.2, y: h - 3.2, width: 2.4, height: 2.4)), with: .color(Pal.outline))
            }
            context.draw(Text(TimelineMath.rulerLabel(s)).font(.allo(10, .bold)).foregroundColor(Pal.muted),
                         at: CGPoint(x: x + 3, y: h - 4), anchor: .bottomLeading)
            s += major
        }
    }

    /// The mini timeline's thin marks over the bottom of the filmstrip.
    private func drawMarks(_ context: inout GraphicsContext, _ size: CGSize, _ g: TimelineGeo) {
        let mark: CGFloat = 3
        let y0 = g.lanes.stripTop + g.lanes.stripH - mark - 1
        func bar(_ c: TimelineClip, _ y: CGFloat, _ color: Color) {
            let x0 = g.x(c.start), x1 = max(g.x(c.end), x0 + 2)
            if x1 < 0 || x0 > size.width { return }
            context.fill(Path(CGRect(x: x0, y: y, width: x1 - x0, height: mark)), with: .color(color))
        }
        for c in g.content.rows.joined() { bar(c, y0, EditorGroup.faces.color.opacity(c.off ? 0.3 : 1)) }
        for c in g.content.cues { bar(c, y0 - mark - 1, EditorGroup.subs.color) }
        for c in g.content.sounds { bar(c, y0 - 2 * (mark + 1), EditorGroup.sound.color) }
    }

    /// A piece: a tint of its group's colour with an edge of it; a blur added by hand has a dashed edge.
    private func box(_ context: inout GraphicsContext, _ rect: CGRect, _ color: Color, corner: CGFloat,
                     alpha: Double = 1, dashed: Bool = false) {
        context.fill(Path(roundedRect: rect, cornerRadius: corner), with: .color(color.opacity(0.34 * alpha)))
        context.stroke(Path(roundedRect: rect.insetBy(dx: 0.5, dy: 0.5), cornerRadius: corner), with: .color(color.opacity(alpha)),
                       style: StrokeStyle(lineWidth: 1, dash: dashed ? [4, 3] : []))
    }

    private func handles(_ context: inout GraphicsContext, _ rect: CGRect) {
        context.stroke(Path(roundedRect: rect, cornerRadius: 5), with: .color(Pal.text), lineWidth: 2)
        for left in [true, false] {
            let x = left ? rect.minX - TimelineGeo.handle : rect.maxX
            let h = CGRect(x: x, y: rect.minY - 3, width: TimelineGeo.handle, height: rect.height + 6)
            context.fill(Path(roundedRect: h, cornerRadius: 3), with: .color(Pal.text))
            let grip = CGRect(x: h.midX - 0.75, y: rect.minY + rect.height * 0.3, width: 1.5, height: rect.height * 0.4)
            context.fill(Path(grip), with: .color(Pal.bg))
        }
    }

    /// A piece's text, clipped to it and in view while the piece is. A right-to-left line that does not fit keeps its
    /// beginning (its right end) in view.
    private func label(_ context: inout GraphicsContext, _ text: String, _ rect: CGRect, size: CGFloat, pad: CGFloat) {
        var clip = context
        clip.clip(to: Path(rect.insetBy(dx: pad - 2, dy: 0)))
        let line = text.replacingOccurrences(of: "\n", with: " ")
        let resolved = clip.resolve(Text("\u{2068}" + line + "\u{2069}").font(.allo(size, .bold)).foregroundColor(Pal.text))
        let w = resolved.measure(in: CGSize(width: 10_000, height: rect.height)).width
        let left = max(rect.minX, 0) + pad
        let rtl = line.unicodeScalars.first { CharacterSet.letters.contains($0) }.map { $0.value >= 0x590 && $0.value <= 0x8FF } ?? false
        if rtl && left + w > rect.maxX - pad {
            clip.draw(resolved, at: CGPoint(x: rect.maxX - pad, y: rect.midY), anchor: .trailing)
        } else {
            clip.draw(resolved, at: CGPoint(x: left, y: rect.midY), anchor: .leading)
        }
    }

    private func drawSubs(_ context: inout GraphicsContext, _ size: CGSize, _ g: TimelineGeo, _ top: CGFloat) {
        let style = model.edit.subs?.style
        for c in g.content.cues {
            let x0 = g.x(c.start), x1 = max(g.x(c.end), x0 + 3)
            if x1 < -TimelineGeo.handle || x0 > size.width + TimelineGeo.handle { continue }
            let rect = CGRect(x: x0, y: top, width: x1 - x0, height: TimelineLanes.subsH)
            box(&context, rect, EditorGroup.subs.color, corner: 5)
            // Who says it: a bar in the speaker's colour.
            if c.speaker > 0, let s = style {
                let hex = SubsSpeakColor.color(base: s.color, speaker: c.speaker, chosen: s.speakerColors)
                let bar = CGRect(x: x0, y: rect.maxY - 3, width: rect.width, height: 3)
                context.fill(Path(roundedRect: bar, cornerRadius: 1.5), with: .color(Color(cgColor: SubsDraw.color(hex))))
            }
            if rect.width > 20 && !c.label.isEmpty { label(&context, c.label, rect, size: 11, pad: 6) }
            if g.selection == EditorSelection(lane: SubsLane.laneID, id: c.id) { handles(&context, rect) }
        }
        for b in g.content.bleeps {
            let x0 = g.x(b.start), x1 = max(g.x(b.end), x0 + 2)
            if x1 < 0 || x0 > size.width { continue }
            context.fill(Path(CGRect(x: x0, y: top - 4, width: x1 - x0, height: 3)), with: .color(TimelineView.mark))
        }
    }

    private func drawSounds(_ context: inout GraphicsContext, _ size: CGSize, _ g: TimelineGeo, _ top: CGFloat) {
        for c in g.content.sounds {
            let x0 = g.x(c.start), x1 = g.soundX1(c)
            if x1 < 0 || x0 > size.width { continue }
            let rect = CGRect(x: x0, y: top, width: x1 - x0, height: TimelineLanes.sfxH)
            box(&context, rect, EditorGroup.sound.color, corner: 4, alpha: min(1, max(0.35, c.gain)))
            if rect.width > 18 { label(&context, "♪ " + soundName(c.label), rect, size: 10, pad: 5) }
            if g.selection == EditorSelection(lane: SoundSession.laneID, id: c.id) {
                context.stroke(Path(roundedRect: rect, cornerRadius: 4), with: .color(Pal.text), lineWidth: 2)
            }
        }
    }

    private func soundName(_ id: String) -> String {
        if let s = SoundLibrary.groups.flatMap({ $0.sounds }).first(where: { $0.id == id }) { return L.s(s.name) }
        return id.hasPrefix(SoundLibrary.userPrefix) ? String(id.dropFirst(SoundLibrary.userPrefix.count)) : id
    }

    private func drawRows(_ context: inout GraphicsContext, _ size: CGSize, _ g: TimelineGeo) {
        let top = g.lanes.rowsTop
        var rowsContext = context
        rowsContext.clip(to: Path(CGRect(x: 0, y: top - 6, width: size.width, height: max(0, size.height - top + 6))))
        for (r, row) in g.rows.enumerated() {
            let y = g.rowY(r)
            if y > size.height || y + TimelineLanes.rowH < top - TimelineLanes.rowH { continue }
            for c in row {
                let x0 = g.x(c.start), x1 = max(g.x(c.end), x0 + 3)
                if x1 < -TimelineGeo.handle || x0 > size.width + TimelineGeo.handle { continue }
                let rect = CGRect(x: x0, y: y, width: x1 - x0, height: TimelineLanes.rowH)
                box(&rowsContext, rect, EditorGroup.faces.color, corner: 5, alpha: c.off ? 0.3 : 1, dashed: c.manual)
                // The number stays in view while the piece is, and never past its end.
                let resolved = rowsContext.resolve(Text(c.label).font(.allo(11, .bold)).foregroundColor(Pal.text))
                let w = resolved.measure(in: rect.size).width
                let lx = min(max(x0, 0) + 6, x1 - 6 - w)
                if lx >= x0 + 5.5 { rowsContext.draw(resolved, at: CGPoint(x: lx, y: rect.midY), anchor: .leading) }
                if g.selection == EditorSelection(lane: EditorModel.facesLane, id: c.id) { handles(&rowsContext, rect) }
            }
        }
        if g.rows.isEmpty {
            rowsContext.draw(Text(L.s("אין טשטושים")).font(.allo(12, .bold)).foregroundColor(Pal.muted),
                             at: CGPoint(x: size.width / 2, y: top + TimelineLanes.rowH / 2), anchor: .center)
        }
        let most = maxScroll(rows: g.rows.count, lanes: g.lanes)
        if most > 0 {
            // Scroll hint: more rows.
            let track = CGFloat(g.lanes.visibleRows) * TimelineLanes.rowPitch - 8
            let bar = track * CGFloat(g.lanes.visibleRows) / CGFloat(g.rows.count)
            let y = top + (track - bar) * g.rowScroll / most
            context.fill(Path(roundedRect: CGRect(x: size.width - 4, y: y, width: 2.5, height: bar), cornerRadius: 2),
                         with: .color(Pal.outline))
        }
    }

    /// Stretches cut out of the video: shaded over every lane, with a line at each edge; and a cut begun and not ended.
    private func drawCuts(_ context: inout GraphicsContext, _ size: CGSize, _ g: TimelineGeo) {
        let top = g.lanes.stripTop, h = max(0, size.height - top)
        func line(_ x: CGFloat, _ w: CGFloat) {
            context.fill(Path(CGRect(x: x - w / 2, y: top, width: w, height: h)), with: .color(TimelineView.mark))
        }
        for c in g.content.cuts {
            let x0 = g.x(c.start), x1 = max(g.x(c.end), x0 + 2)
            if x1 < 0 || x0 > size.width { continue }
            let rect = CGRect(x: x0, y: top, width: x1 - x0, height: h)
            context.fill(Path(rect), with: .color(TimelineView.shade))
            var hatch = context
            hatch.clip(to: Path(rect))
            var path = Path()
            // Diagonal hatching, over the part in view.
            var hx = x0 - h
            if hx < -h { hx += ((-h - hx) / 7).rounded(.down) * 7 }
            while hx < min(x1, size.width) {
                path.move(to: CGPoint(x: hx, y: size.height))
                path.addLine(to: CGPoint(x: hx + h, y: top))
                hx += 7
            }
            hatch.stroke(path, with: .color(TimelineView.mark.opacity(0.4)), lineWidth: 1)
            line(x0, 1.5)
            line(x1, 1.5)
        }
        if let start = cut.pendingStart(for: model.projectID) {
            let x0 = g.x(start)
            line(x0, 2)
            context.fill(Path(CGRect(x: min(x0, g.cx), y: top, width: abs(g.cx - x0), height: h)),
                         with: .color(TimelineView.shade.opacity(0.35)))
        }
    }

    /// What each lane holds, at its start, over a fade so it reads over the pieces.
    private func drawLaneIcons(_ context: inout GraphicsContext, _ size: CGSize, _ g: TimelineGeo) {
        func icon(_ symbol: String, _ color: Color, _ top: CGFloat, _ h: CGFloat, _ span: CGFloat) {
            let fade = Gradient(colors: [Pal.bg, Pal.bg.opacity(0)])
            context.fill(Path(CGRect(x: 0, y: top, width: 32, height: span)),
                         with: .linearGradient(fade, startPoint: .zero, endPoint: CGPoint(x: 32, y: 0)))
            var image = context.resolve(Image(systemName: symbol))
            image.shading = .color(color)
            let s = image.size
            let k = 14 / max(1, max(s.width, s.height))
            context.draw(image, in: CGRect(x: 13 - s.width * k / 2, y: top + h / 2 - s.height * k / 2,
                                           width: s.width * k, height: s.height * k))
        }
        if let top = g.lanes.subsTop { icon("captions.bubble", EditorGroup.subs.color, top, TimelineLanes.subsH, TimelineLanes.subsH) }
        if let top = g.lanes.sfxTop { icon("music.note", EditorGroup.sound.color, top, TimelineLanes.sfxH, TimelineLanes.sfxH) }
        if !g.rows.isEmpty {
            icon("face.smiling", EditorGroup.faces.color, g.lanes.rowsTop, TimelineLanes.rowH,
                 CGFloat(g.lanes.visibleRows) * TimelineLanes.rowPitch)
        }
    }
}
