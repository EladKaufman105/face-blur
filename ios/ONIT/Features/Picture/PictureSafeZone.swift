// The safe-zone guides: where a short-video platform's own screens (tabs on top, buttons at the right, caption at the
// bottom) cover a vertical frame, drawn over the video in the editor (web/src/lib/safezonemock.ts, A/ui/SafeZoneMock.kt,
// docs/specs/safe-zones.md). A VIEW aid only: it is a SwiftUI overlay on the stage, never part of the render chain, so it
// can never reach the export. Saved per project (`PictureEdit.safe`), no undo step.
import SwiftUI

extension EditorModel {
    /// The guides are available for this video: a 9:16 frame (the format, or a portrait source as shot).
    var safeZoneAvailable: Bool {
        PictureSafeZones.appliesTo(edit.pic.aspect, sourceWidth: Double(uprightSize.width), sourceHeight: Double(uprightSize.height))
    }

    /// A view setting of the guides: kept in the project, not an undo step.
    func setSafe(_ change: @escaping (inout PictureSafe) -> Void) {
        mutateEverywhere { e in
            var p = e.picture ?? PictureEdit()
            change(&p.safe)
            e.picture = p
        }
    }
}

/// The ⋯ menu's entry for the guides. A tap turns them on or off; the first time it also shows their chooser.
struct PictureSafeZoneMenuItem: View {
    @ObservedObject var model: EditorModel
    /// Closes the menu and then runs the change.
    let pick: (@escaping () -> Void) -> Void
    /// Called with whether the chooser should show over the video now.
    let chooser: (Bool) -> Void

    static let seenKey = "onit.safeMenuSeen"

    var body: some View {
        if model.safeZoneAvailable {
            let on = model.edit.pic.safe.on
            OnitMenuItem(title: L.s("אזור בטוח"), glyph: .safeArea, on: on) {
                pick { PictureSafeZoneMenuItem.tap(model, chooser: chooser) }
            }
        }
    }

    /// Android `guidesAfterTap`: on, unless they were on and the chooser was already seen.
    static func tap(_ model: EditorModel, chooser: (Bool) -> Void) {
        let seen = UserDefaults.standard.bool(forKey: seenKey)
        let after = !model.edit.pic.safe.on || !seen
        model.setSafe { $0.on = after }
        UserDefaults.standard.set(true, forKey: seenKey)
        chooser(after)
    }
}

/// The floating pill over the top of the video: the platform, the mirror, and close (the guides stay).
struct PictureSafeZoneChooser: View {
    @ObservedObject var model: EditorModel
    let close: () -> Void

    private static func name(_ p: PictureSafePlatform) -> String {
        switch p {
        case .tiktok: return "TikTok"
        case .reels: return "Instagram Reels"
        case .shorts: return "YouTube Shorts"
        }
    }

    private static func glyph(_ p: PictureSafePlatform) -> OnitGlyph {
        switch p {
        case .tiktok: return .platformTiktok
        case .reels: return .platformReels
        case .shorts: return .platformShorts
        }
    }

    private func round(_ glyph: OnitGlyph, size: CGFloat, on: Bool, label: String, id: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            OnitIcon(glyph, size: size)
                .foregroundColor(on ? Color(red: 0.067, green: 0.067, blue: 0.067) : Color.white.opacity(0.85))
                .frame(width: 40, height: 40)
                .background(on ? Color.white : Color.clear, in: Circle())
                .frame(width: 44, height: 44)
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
        .accessibilityAddTraits(on ? .isSelected : [])
        .accessibilityIdentifier(id)
    }

    var body: some View {
        let safe = model.edit.pic.safe
        if safe.on && model.safeZoneAvailable {
            HStack(spacing: 2) {
                ForEach(PictureSafePlatform.allCases, id: \.self) { p in
                    round(Self.glyph(p), size: 20, on: safe.platform == p, label: Self.name(p), id: "safe-zone-\(p)") {
                        model.setSafe { $0.platform = p }
                    }
                }
                Rectangle()
                    .fill(Color.white.opacity(0.22))
                    .frame(width: 1, height: 20)
                round(.mirrorGlyph, size: 18, on: safe.mirrored, label: L.s("מראה: אפליקציה מימין לשמאל"), id: "safe-zone-mirror") {
                    model.setSafe { $0.mirrored = !safe.mirrored }
                }
                round(.close, size: 20, on: false, label: L.s("סגור"), id: "safe-zone-close", action: close)
            }
            .padding(2)
            .background(Color.black.opacity(0.62), in: Capsule())
            .overlay(Capsule().strokeBorder(Color.white.opacity(0.22), lineWidth: 1))
            .accessibilityElement(children: .contain)
            .accessibilityLabel(L.s("אזור בטוח"))
            .accessibilityIdentifier("safe-zone-chooser")
        }
    }
}

/// The mock over the picture. Which elements are drawn follows the platform at once; where they are is animated.
private struct SafeZoneDrawing: View, Animatable {
    let rect: CGRect
    var zone: PictureZone
    let platform: PictureSafePlatform
    let mirrored: Bool

    var animatableData: AnimatablePair<AnimatablePair<Double, Double>, AnimatablePair<Double, Double>> {
        get { AnimatablePair(AnimatablePair(zone.top, zone.bottom), AnimatablePair(zone.left, zone.right)) }
        set {
            zone.top = newValue.first.first
            zone.bottom = newValue.first.second
            zone.left = newValue.second.first
            zone.right = newValue.second.second
        }
    }

    var body: some View {
        Canvas { ctx, _ in
            PictureSafeZoneOverlay.draw(&ctx, rect: rect, zone: zone, platform: platform, mirrored: mirrored)
        }
    }
}

/// The guides over the picture (`rect` is where the picture is inside the stage).
struct PictureSafeZoneOverlay: View {
    @ObservedObject var model: EditorModel
    let rect: CGRect

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let safe = model.edit.pic.safe
        if safe.on && model.safeZoneAvailable && rect.width > 0 && rect.height > 0 {
            SafeZoneDrawing(rect: rect, zone: PictureSafeZones.zone(safe.platform), platform: safe.platform,
                            mirrored: safe.mirrored)
                // The margins glide to the next platform's (260 ms, easing out), so the shade, the dashed frame and
                // the mock move instead of jumping (A/ui/SafeZoneMock.kt `glidingSafeZone`).
                .animation(reduceMotion ? nil : .timingCurve(0, 0, 0.2, 1, duration: 0.26), value: safe.platform)
                .allowsHitTesting(false)
                .accessibilityHidden(true)
                .accessibilityIdentifier("picture-safe-overlay")
        }
    }

    fileprivate static func draw(_ ctx: inout GraphicsContext, rect: CGRect, zone: PictureZone, platform: PictureSafePlatform, mirrored: Bool) {
        let w = rect.width, h = rect.height
        let topH = h * CGFloat(zone.top), botH = h * CGFloat(zone.bottom)
        let leftW = w * CGFloat(zone.left), rightW = w * CGFloat(zone.right)
        let ink = Color.white.opacity(0.92)
        let soft = Color.white.opacity(0.55)
        var c = ctx
        c.clip(to: Path(rect))
        c.translateBy(x: rect.minX, y: rect.minY)
        if mirrored {
            c.translateBy(x: w, y: 0)
            c.scaleBy(x: -1, y: 1)
        }
        // Light shade where the platform's screens sit.
        c.fill(Path(CGRect(x: 0, y: 0, width: w, height: topH)),
               with: .linearGradient(Gradient(colors: [Color.black.opacity(0.34), Color.black.opacity(0)]),
                                     startPoint: CGPoint(x: 0, y: 0), endPoint: CGPoint(x: 0, y: topH)))
        c.fill(Path(CGRect(x: 0, y: h - botH, width: w, height: botH)),
               with: .linearGradient(Gradient(colors: [Color.black.opacity(0), Color.black.opacity(0.42)]),
                                     startPoint: CGPoint(x: 0, y: h - botH), endPoint: CGPoint(x: 0, y: h)))
        // Top: the tab strip's search and menu, per platform.
        let textSize = w * 0.04
        let tabY = max(topH * 0.62, 8)
        let icon = w * 0.07
        let colX = w - max(rightW / 2, icon * 0.8)
        func glyph(_ g: OnitGlyph, _ cx: CGFloat, _ cy: CGFloat, _ size: CGFloat, flip: Bool = false, turn: Bool = false) {
            var img = c.resolve(Image(onit: g))
            img.shading = .color(ink)
            c.drawLayer { l in
                l.addFilter(.shadow(color: .black.opacity(0.4), radius: 2, x: 0, y: 1))
                l.translateBy(x: cx, y: cy)
                if flip { l.scaleBy(x: -1, y: 1) }
                if turn { l.rotate(by: .degrees(180)) }
                l.draw(img, in: CGRect(x: -size / 2, y: -size / 2, width: size, height: size))
            }
        }
        func bar(_ x: CGFloat, _ y: CGFloat, _ width: CGFloat, _ height: CGFloat, _ color: Color) {
            c.fill(Path(roundedRect: CGRect(x: x, y: y, width: width, height: height), cornerRadius: height / 2), with: .color(color))
        }
        func dot(_ cx: CGFloat, _ cy: CGFloat, _ r: CGFloat, _ color: Color) {
            c.fill(Path(ellipseIn: CGRect(x: cx - r, y: cy - r, width: r * 2, height: r * 2)), with: .color(color))
        }
        let topIcon = min(w * 0.06, topH * 0.36)
        switch platform {
        case .tiktok:
            glyph(.mockSearch, colX - topIcon * 0.1, tabY - textSize * 0.35, topIcon)
        case .shorts:
            glyph(.mockSearch, colX - topIcon * 1.15, tabY - textSize * 0.35, topIcon)
            glyph(.mockDots, colX + topIcon * 0.1, tabY - textSize * 0.35, topIcon)
        case .reels:
            break
        }

        // The right column of buttons, ending low in the bottom zone.
        let items: [String] = platform == .tiktok ? ["avatar", "heart", "comment", "bookmark", "share", "disc"]
            : platform == .reels ? ["heart", "comment", "plane", "dots", "square"]
            : ["like", "dislike", "comment", "share", "dots", "square"]
        let step = icon * 2.05
        let last = h - botH * 0.52
        for (i, kind) in items.enumerated() {
            let cy = last - CGFloat(items.count - 1 - i) * step
            func counted(_ g: OnitGlyph, flip: Bool = false, turn: Bool = false) {
                glyph(g, colX, cy - icon * 0.2, icon, flip: flip, turn: turn)
                bar(colX - icon * 0.3, cy + icon * 0.5, icon * 0.6, icon * 0.16, soft)
            }
            switch kind {
            case "avatar":
                dot(colX, cy, icon * 0.62, soft)
                dot(colX, cy - icon * 0.12, icon * 0.2, ink)
                var shoulders = Path()
                shoulders.addArc(center: CGPoint(x: colX, y: cy + icon * 0.37), radius: icon * 0.32,
                                 startAngle: .degrees(180), endAngle: .degrees(360), clockwise: false)
                c.fill(shoulders, with: .color(ink))
                let by = cy + icon * 0.66
                dot(colX, by, icon * 0.22, .white)
                var plus = Path()
                plus.move(to: CGPoint(x: colX - icon * 0.11, y: by))
                plus.addLine(to: CGPoint(x: colX + icon * 0.11, y: by))
                plus.move(to: CGPoint(x: colX, y: by - icon * 0.11))
                plus.addLine(to: CGPoint(x: colX, y: by + icon * 0.11))
                c.stroke(plus, with: .color(Color.black.opacity(0.55)), lineWidth: icon * 0.05)
            case "heart": counted(.mockHeart)
            case "like": counted(.mockThumb)
            case "dislike": counted(.mockThumb, turn: true)
            case "comment": counted(.mockComment)
            case "bookmark": counted(.mockBookmark)
            case "share": counted(.mockArrow, flip: true)
            case "plane": glyph(.mockPlane, colX, cy, icon)
            case "dots": glyph(.mockDots, colX, cy, icon)
            case "disc":
                dot(colX, cy, icon * 0.62, Color.white.opacity(0.35))
                dot(colX, cy, icon * 0.42, Color.black.opacity(0.55))
                glyph(.mockNote, colX, cy, icon * 0.5)
            default:
                let side = icon * 0.95
                let square = Path(roundedRect: CGRect(x: colX - side / 2, y: cy - side / 2, width: side, height: side), cornerRadius: side * 0.2)
                c.fill(square, with: .color(Color.white.opacity(0.4)))
                c.stroke(square, with: .color(ink), lineWidth: max(1.5, side * 0.07))
                glyph(.mockNote, colX, cy, side * 0.55)
            }
        }

        // Bottom: account, caption (two lines), sound line, then the progress bar. Text is drawn on the unflipped
        // context, so it reads the right way round when the picture is mirrored.
        func label(_ text: String, _ x: CGFloat, _ y: CGFloat, _ size: CGFloat, bold: Bool, color: Color) {
            let t = Text(text).font(.system(size: size, weight: bold ? .bold : .regular)).foregroundColor(color)
            let at = CGPoint(x: rect.minX + (mirrored ? w - x : x), y: rect.minY + y)
            ctx.draw(t, at: at, anchor: mirrored ? .trailing : .leading)
        }
        func width(_ text: String, _ size: CGFloat) -> CGFloat {
            return c.resolve(Text(text).font(.system(size: size, weight: .bold))).measure(in: CGSize(width: w, height: h)).width
        }
        let x0 = max(leftW * 0.5, w * 0.03)
        let lineH = botH * 0.14
        let progH = max(2, h * 0.0035)
        let soundY = h - botH * 0.3
        let cap2 = soundY - lineH * 1.35
        let cap1 = cap2 - lineH * 0.95
        let userY = cap1 - lineH * 1.15
        var ux = x0
        if platform != .tiktok {
            let ar = textSize * 0.9
            dot(ux + ar, userY - textSize * 0.3, ar, soft)
            dot(ux + ar, userY - textSize * 0.55, ar * 0.32, ink)
            ux += ar * 2 + textSize * 0.5
        }
        let user = "\u{2066}@username\u{2069}"
        ctx.clip(to: Path(rect))
        label(user, ux, userY - textSize * 0.35, textSize, bold: true, color: .white.opacity(0.96))
        if platform != .tiktok {
            let text = platform == .reels ? L.s("עקוב") : L.s("הרשמה")
            let ps = textSize * 0.8
            let tw = width(text, ps)
            let px = ux + width(user, textSize) + textSize * 0.7
            let ph = ps * 1.9
            let py = userY - textSize * 0.35 - ph / 2
            let pill = Path(roundedRect: CGRect(x: px, y: py, width: tw + ps * 1.6, height: ph), cornerRadius: ph / 2)
            if platform == .shorts {
                c.fill(pill, with: .color(Color.white.opacity(0.92)))
                label(text, px + ps * 0.8, py + ph / 2, ps, bold: true, color: Color(red: 0.125, green: 0.125, blue: 0.125))
            } else {
                c.stroke(pill, with: .color(ink), lineWidth: max(1.5, ps * 0.1))
                label(text, px + ps * 0.8, py + ph / 2, ps, bold: true, color: .white.opacity(0.95))
            }
        }
        let barH = textSize * 0.42
        let capW = w - x0 - min(rightW, w * 0.19) - w * 0.03
        bar(x0, cap1 - barH, capW * 0.9, barH, Color.white.opacity(0.7))
        bar(x0, cap2 - barH, capW * 0.55, barH, Color.white.opacity(0.7))
        glyph(.mockNote, x0 + textSize * 0.55, soundY - textSize * 0.3, textSize * 1.1)
        label(L.s("סאונד מקורי") + " · " + user, x0 + textSize * 1.4, soundY - textSize * 0.3, textSize * 0.85, bold: false, color: .white.opacity(0.9))
        c.fill(Path(CGRect(x: 0, y: h - progH, width: w, height: progH)), with: .color(Color.white.opacity(0.3)))
        c.fill(Path(CGRect(x: 0, y: h - progH, width: w * 0.35, height: progH)), with: .color(Color.white.opacity(0.9)))

        // The clear middle, dashed.
        let dp = max(1, w / 360)
        let clear = CGRect(x: leftW, y: topH, width: w - leftW - rightW, height: h - topH - botH)
        c.stroke(Path(clear), with: .color(soft), style: StrokeStyle(lineWidth: dp, dash: [6 * dp, 4 * dp]))

        // The tab strip: "Following" and "For you", the second one underlined.
        let a = L.s("עוקבים"), b = L.s("בשבילך")
        let gap = w * 0.05
        let wa = width(a, textSize), wb = width(b, textSize)
        // In a right-to-left language the first one is at the right, as Android's.
        let sx = (w - (wa + wb + gap)) / 2
        let strip = rect.minY + tabY - textSize * 0.35
        ctx.draw(Text(a).font(.system(size: textSize)).foregroundColor(.white.opacity(0.62)),
                 at: CGPoint(x: rect.minX + (mirrored ? w - sx - wa / 2 : sx + wa / 2), y: strip), anchor: .center)
        let bx = mirrored ? w - (sx + wa + gap + wb) : sx + wa + gap
        ctx.draw(Text(b).font(.system(size: textSize, weight: .bold)).foregroundColor(.white.opacity(0.95)),
                 at: CGPoint(x: rect.minX + bx + wb / 2, y: strip), anchor: .center)
        ctx.fill(Path(CGRect(x: rect.minX + bx, y: rect.minY + tabY + textSize * 0.35, width: wb, height: max(2, textSize * 0.1))),
                 with: .color(ink))
    }
}
