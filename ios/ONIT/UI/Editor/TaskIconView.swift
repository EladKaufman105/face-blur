// The icon of a background task: a small looping drawing that says what the task is doing, in the colour of its
// feature. The shapes (on a 24 x 24 box) and the keyframes are the app's (A/ui/TaskIcon.kt, web ui/TaskIcon.tsx).
// With reduced motion it stands still, whole.
import SwiftUI

/// The SVG path commands the drawings use (M L H V C S A Z, both cases; arcs are circular).
enum SVGPath {
    static func path(_ d: String) -> Path {
        var p = Path()
        let chars = Array(d)
        var i = 0
        var cmd: Character = "M"
        var cur = CGPoint.zero
        var start = CGPoint.zero
        var lastC2: CGPoint? = nil

        func skip() {
            while i < chars.count && (chars[i] == " " || chars[i] == ",") { i += 1 }
        }
        func number() -> CGFloat? {
            skip()
            var s = ""
            var dot = false
            if i < chars.count && (chars[i] == "-" || chars[i] == "+") { s.append(chars[i]); i += 1 }
            while i < chars.count {
                let c = chars[i]
                if c.isASCII && c.isNumber { s.append(c) }
                else if c == "." && !dot { dot = true; s.append(c) }
                else { break }
                i += 1
            }
            guard let v = Double(s) else { return nil }
            return CGFloat(v)
        }

        while true {
            skip()
            if i >= chars.count { break }
            if chars[i].isLetter {
                cmd = chars[i]
                i += 1
            }
            let rel = cmd.isLowercase
            let up = Character(cmd.uppercased())
            func point() -> CGPoint? {
                guard let x = number(), let y = number() else { return nil }
                return rel ? CGPoint(x: cur.x + x, y: cur.y + y) : CGPoint(x: x, y: y)
            }
            var c2: CGPoint? = nil
            switch up {
            case "M":
                guard let q = point() else { return p }
                p.move(to: q)
                cur = q
                start = q
                // More pairs after a move are lines.
                cmd = rel ? "l" : "L"
            case "L":
                guard let q = point() else { return p }
                p.addLine(to: q)
                cur = q
            case "H":
                guard let x = number() else { return p }
                cur = CGPoint(x: rel ? cur.x + x : x, y: cur.y)
                p.addLine(to: cur)
            case "V":
                guard let y = number() else { return p }
                cur = CGPoint(x: cur.x, y: rel ? cur.y + y : y)
                p.addLine(to: cur)
            case "C":
                guard let a = point(), let b = point(), let q = point() else { return p }
                p.addCurve(to: q, control1: a, control2: b)
                c2 = b
                cur = q
            case "S":
                guard let b = point(), let q = point() else { return p }
                let a = lastC2.map { CGPoint(x: 2 * cur.x - $0.x, y: 2 * cur.y - $0.y) } ?? cur
                p.addCurve(to: q, control1: a, control2: b)
                c2 = b
                cur = q
            case "A":
                guard let r = number(), number() != nil, number() != nil, let large = number(), let sweep = number(),
                      let q = point() else { return p }
                arc(&p, from: cur, to: q, radius: r, large: large != 0, sweep: sweep != 0)
                cur = q
            case "Z":
                p.closeSubpath()
                cur = start
            default:
                return p
            }
            lastC2 = c2
        }
        return p
    }

    /// A circular SVG arc (endpoint form to center form).
    private static func arc(_ p: inout Path, from a: CGPoint, to b: CGPoint, radius: CGFloat, large: Bool, sweep: Bool) {
        let dx = b.x - a.x, dy = b.y - a.y
        let chord = (dx * dx + dy * dy).squareRoot()
        if chord < 1e-6 { return }
        let r = max(radius, chord / 2)
        let h = max(0, r * r - chord * chord / 4).squareRoot()
        let side: CGFloat = large == sweep ? -1 : 1
        let c = CGPoint(x: (a.x + b.x) / 2 - side * h * dy / chord, y: (a.y + b.y) / 2 + side * h * dx / chord)
        let from = Angle(radians: Double(atan2(a.y - c.y, a.x - c.x)))
        let to = Angle(radians: Double(atan2(b.y - c.y, b.x - c.x)))
        // (In a y-down space a positive sweep is `clockwise: false` for Core Graphics.)
        p.addArc(center: c, radius: r, startAngle: from, endAngle: to, clockwise: !sweep)
    }
}

struct TaskIconView: View {
    let kind: TaskCardKind
    let color: Color
    var size: CGFloat = 24
    var moves = true

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var started = Date()

    var body: some View {
        let still = !moves || reduceMotion
        SwiftUI.TimelineView(.animation(minimumInterval: 1.0 / 30, paused: still)) { context in
            let now: Double? = still ? nil : max(0, context.date.timeIntervalSince(started))
            Canvas { ctx, sz in
                var g = ctx
                g.scaleBy(x: sz.width / 24, y: sz.width / 24)
                draw(g, now)
            }
        }
        .frame(width: size, height: size)
        // The drawings are pictures, not text: never mirrored.
        .environment(\.layoutDirection, .leftToRight)
        .accessibilityHidden(true)
    }

    private var stroke: StrokeStyle { StrokeStyle(lineWidth: 1.75, lineCap: .round, lineJoin: .round) }

    private func line(_ g: GraphicsContext, _ d: String, _ alpha: Double = 1) {
        var c = g
        c.opacity = alpha
        c.stroke(SVGPath.path(d), with: .color(color), style: stroke)
    }

    private func line(_ g: GraphicsContext, _ path: Path, _ alpha: Double = 1) {
        var c = g
        c.opacity = alpha
        c.stroke(path, with: .color(color), style: stroke)
    }

    private func rounded(_ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ h: CGFloat, _ r: CGFloat) -> Path {
        Path(roundedRect: CGRect(x: x, y: y, width: w, height: h), cornerRadius: r)
    }

    private func circle(_ x: CGFloat, _ y: CGFloat, _ r: CGFloat) -> Path {
        Path(ellipseIn: CGRect(x: x - r, y: y - r, width: 2 * r, height: 2 * r))
    }

    private func scaled(_ g: GraphicsContext, _ sx: CGFloat, _ sy: CGFloat, _ px: CGFloat, _ py: CGFloat) -> GraphicsContext {
        var c = g
        c.translateBy(x: px, y: py)
        c.scaleBy(x: sx, y: sy)
        c.translateBy(x: -px, y: -py)
        return c
    }

    private func moved(_ g: GraphicsContext, _ x: Double, _ y: Double = 0) -> GraphicsContext {
        var c = g
        c.translateBy(x: CGFloat(x), y: CGFloat(y))
        return c
    }

    private static let face = "M9.5 10.5h.01M14.5 10.5h.01M9.8 15c.6.6 1.4.9 2.2.9s1.6-.3 2.2-.9"

    private func drawFace(_ g: GraphicsContext) {
        line(g, Path(ellipseIn: CGRect(x: 5.5, y: 4, width: 13, height: 16)))
        line(g, TaskIconView.face)
    }

    private func draw(_ g: GraphicsContext, _ now: Double?) {
        switch kind {
        case .engine:
            // A chip: its core pulses and its pins light one after the other.
            line(g, rounded(6, 6, 12, 12, 2.5))
            let core = now.map { TaskMotion.phase($0, 1.2) }
            let s = CGFloat(core.map { TaskMotion.swing($0, 0.55, 1.1) } ?? 1)
            var c = scaled(g, s, s, 12, 12)
            c.opacity = core.map { TaskMotion.swing($0, 0.6, 1) } ?? 1
            c.fill(rounded(9.5, 9.5, 5, 5, 1), with: .color(color))
            let pins = ["M9.5 3v3M14.5 3v3", "M21 9.5h-3M21 14.5h-3", "M9.5 21v-3M14.5 21v-3", "M3 9.5h3M3 14.5h3"]
            for (i, pin) in pins.enumerated() {
                line(g, pin, now.map { TaskMotion.keyframe(TaskMotion.phase($0, 1.6, Double(i) * 0.4), [(0, 0.3), (0.25, 1), (1, 0.3)]) } ?? 1)
            }
        case .faces:
            // A face outline with a scanning line going over it.
            drawFace(g)
            let at = now.map { TaskMotion.phase($0, 1.7) }
            line(moved(g, 0, at.map { TaskMotion.swing($0, -5.5, 5.5) } ?? 0), "M3.5 12h17",
                 at.map { TaskMotion.keyframe($0, [(0, 0), (0.15, 1), (0.85, 1), (1, 0)]) } ?? 1)
        case .follow:
            // A face with a frame that keeps up with it.
            drawFace(moved(g, now.map { TaskMotion.swing(TaskMotion.phase($0, 1.8), -1.5, 1.5) } ?? 0))
            line(moved(g, now.map { TaskMotion.swing(TaskMotion.phase($0, 1.8, 0.25), -1.5, 1.5) } ?? 0),
                 "M3.5 8V5.5a2 2 0 0 1 2-2H8M16 3.5h2.5a2 2 0 0 1 2 2V8M20.5 16v2.5a2 2 0 0 1-2 2H16M8 20.5H5.5a2 2 0 0 1-2-2V16")
        case .speech:
            // Lines of text that appear one after the other.
            line(g, rounded(3, 4, 18, 16, 3))
            for (i, row) in [(9.0, 10.0), (12.5, 7.0), (16.0, 9.0)].enumerated() {
                let at = now.map { TaskMotion.phase($0, 2.4, Double(i) * 0.35) }
                let shown = at.map { min(row.1, 20 - TaskMotion.keyframe($0, [(0, 20), (0.35, 0), (1, 0)])) } ?? row.1
                if shown > 0 {
                    var path = Path()
                    path.move(to: CGPoint(x: 7, y: row.0))
                    path.addLine(to: CGPoint(x: 7 + shown, y: row.0))
                    line(g, path, at.map { TaskMotion.keyframe($0, [(0, 1), (0.8, 1), (1, 0)]) } ?? 1)
                }
            }
        case .translate, .speakers:
            // Two speech bubbles, or two people, taking turns.
            func turn(_ delay: Double) -> Double {
                now.map { TaskMotion.keyframe(TaskMotion.phase($0, 1.6, delay), [(0, 0.35), (0.4, 1), (0.6, 1), (1, 0.35)]) } ?? 1
            }
            if kind == .translate {
                line(g, "M4 4.5h10a1.5 1.5 0 0 1 1.5 1.5v5a1.5 1.5 0 0 1-1.5 1.5H8l-3 2.5V12.5A1.5 1.5 0 0 1 4 11V6A1.5 1.5 0 0 1 4 4.5z", turn(0))
                line(g, "M20 11.5H11A1.5 1.5 0 0 0 9.5 13v5A1.5 1.5 0 0 0 11 19.5h5.5l3 2.5V19.5a1.5 1.5 0 0 0 .5-.1V13A1.5 1.5 0 0 0 20 11.5z", turn(0.8))
            } else {
                line(g, circle(8, 8.5, 3), turn(0))
                line(g, "M2.5 19c0-3 2.4-5 5.5-5s5.5 2 5.5 5", turn(0))
                line(g, circle(17, 9.5, 2.5), turn(0.8))
                line(g, "M14.5 15c.8-.3 1.6-.5 2.5-.5 2.5 0 4.5 1.7 4.5 4.5", turn(0.8))
            }
        case .background:
            // A figure that stays while the background closes in around it.
            let at = now.map { TaskMotion.phase($0, 2.2) }
            let s = CGFloat(at.map { TaskMotion.swing($0, 1, 0.55) } ?? 1)
            line(scaled(g, s, s, 12, 12), rounded(3, 3, 18, 18, 3), at.map { TaskMotion.swing($0, 0.5, 1) } ?? 1)
            g.fill(circle(12, 9.5, 2.8), with: .color(color))
            g.fill(SVGPath.path("M6.5 19c0-3.2 2.4-5 5.5-5s5.5 1.8 5.5 5z"), with: .color(color))
        case .motion:
            // A viewfinder drifting across the frame.
            line(g, rounded(3, 3, 18, 18, 3), 0.45)
            let at = now.map { TaskMotion.phase($0, 2.0) }
            line(moved(g, at.map { TaskMotion.swing($0, -3, 3) } ?? 0, at.map { TaskMotion.swing($0, -2, 2) } ?? 0),
                 "M8 11V9.5A1.5 1.5 0 0 1 9.5 8H11M13 8h1.5A1.5 1.5 0 0 1 16 9.5V11M16 13v1.5a1.5 1.5 0 0 1-1.5 1.5H13M11 16H9.5A1.5 1.5 0 0 1 8 14.5V13")
        case .sound:
            // A waveform that moves.
            for (i, bar) in ["M4 6v12", "M7.5 6v12", "M11 6v12", "M14.5 6v12", "M18 6v12"].enumerated() {
                let h = CGFloat(now.map { TaskMotion.swing(TaskMotion.phase($0, 1.0, -0.2 * Double(i)), 0.3, 1) } ?? 1)
                line(scaled(g, 1, h, 12, 12), bar)
            }
        case .download:
            // An arrow that fills up.
            line(g, "M12 4v10M7.5 10.5 12 15l4.5-4.5M5 19.5h14", 0.4)
            let full = now.map { TaskMotion.keyframe(TaskMotion.phase($0, 1.8), [(0, 0), (0.7, 1), (1, 1)]) } ?? 1
            var c = g
            c.clip(to: Path(CGRect(x: 0, y: 3 + (1 - full) * 13, width: 24, height: 24)))
            line(c, "M12 4v10M7.5 10.5 12 15l4.5-4.5")
            line(g, "M5 19.5h14")
        case .template:
            // A wand with sparks.
            line(g, "M4 20 15 9")
            let sparks: [(CGFloat, CGFloat, String)] = [(17.5, 5, "M17.5 3v4M15.5 5h4"), (20, 12.25, "M20 11v2.5M18.8 12.2h2.4"),
                                                        (9, 5.75, "M9 4.5v2.5M7.8 5.7h2.4")]
            for (i, spark) in sparks.enumerated() {
                let at = now.map { TaskMotion.phase($0, 1.5, Double(i) * 0.5) }
                let s = CGFloat(at.map { TaskMotion.swing($0, 0.2, 1) } ?? 1)
                line(scaled(g, s, s, spark.0, spark.1), spark.2, at.map { TaskMotion.swing($0, 0, 1) } ?? 1)
            }
        }
    }
}
