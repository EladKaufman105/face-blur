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

/// The ⋯ menu's entries for the guides: on or off, the platform and the mirror (for an app in a right-to-left language).
struct PictureSafeZoneMenuItems: View {
    @ObservedObject var model: EditorModel
    /// Closes the menu and then runs the change.
    let pick: (@escaping () -> Void) -> Void

    private static func name(_ p: PictureSafePlatform) -> String {
        switch p {
        case .tiktok: return "TikTok"
        case .reels: return "Instagram Reels"
        case .shorts: return "YouTube Shorts"
        }
    }

    var body: some View {
        if model.safeZoneAvailable {
            let safe = model.edit.pic.safe
            OnitMenuItem(title: L.s("אזור בטוח"), symbol: "rectangle.dashed", on: safe.on) {
                pick { model.setSafe { $0.on = !safe.on } }
            }
            if safe.on {
                ForEach(PictureSafePlatform.allCases, id: \.self) { p in
                    OnitMenuItem(title: Self.name(p), symbol: safe.platform == p ? "checkmark" : "iphone", on: safe.platform == p) {
                        pick { model.setSafe { $0.platform = p } }
                    }
                }
                OnitMenuItem(title: L.s("מראה: אפליקציה מימין לשמאל"), symbol: "arrow.left.arrow.right", on: safe.mirrored) {
                    pick { model.setSafe { $0.mirrored = !safe.mirrored } }
                }
            }
        }
    }
}

/// The guides over the picture (`rect` is where the picture is inside the stage).
struct PictureSafeZoneOverlay: View {
    @ObservedObject var model: EditorModel
    let rect: CGRect

    var body: some View {
        let safe = model.edit.pic.safe
        if safe.on && model.safeZoneAvailable && rect.width > 0 && rect.height > 0 {
            Canvas { ctx, _ in
                PictureSafeZoneOverlay.draw(&ctx, rect: rect, zone: PictureSafeZones.zone(safe.platform),
                                            platform: safe.platform, mirrored: safe.mirrored)
            }
            .allowsHitTesting(false)
            .accessibilityHidden(true)
            .accessibilityIdentifier("picture-safe-overlay")
        }
    }

    private static func draw(_ ctx: inout GraphicsContext, rect: CGRect, zone: PictureZone, platform: PictureSafePlatform, mirrored: Bool) {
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
        // The right column of buttons, ending low in the bottom zone (the web's items per platform).
        let icon = w * 0.07
        let colX = w - max(rightW / 2, icon * 0.8)
        let symbols: [String] = platform == .tiktok ? ["person.crop.circle", "heart.fill", "bubble.fill", "bookmark.fill", "arrowshape.turn.up.right.fill", "music.note"]
            : platform == .reels ? ["heart.fill", "bubble.fill", "paperplane.fill", "ellipsis", "square.fill"]
            : ["hand.thumbsup.fill", "hand.thumbsdown.fill", "bubble.fill", "arrowshape.turn.up.right.fill", "ellipsis", "square.fill"]
        let step = icon * 2.05
        let last = h - botH * 0.52
        for (i, name) in symbols.enumerated() {
            let cy = last - CGFloat(symbols.count - 1 - i) * step
            var img = c.resolve(Image(systemName: name))
            img.shading = .color(ink)
            c.drawLayer { l in
                l.addFilter(.shadow(color: .black.opacity(0.4), radius: 2, x: 0, y: 1))
                l.draw(img, in: CGRect(x: colX - icon / 2, y: cy - icon / 2, width: icon, height: icon))
            }
        }
        // The caption lines and the progress bar at the bottom.
        let x0 = max(leftW * 0.5, w * 0.03)
        let textSize = w * 0.04
        let capW = w - x0 - min(rightW, w * 0.19) - w * 0.03
        let soundY = h - botH * 0.3
        let lineH = botH * 0.14
        let cap2 = soundY - lineH * 1.35
        let cap1 = cap2 - lineH * 0.95
        let barH = textSize * 0.42
        c.fill(Path(roundedRect: CGRect(x: x0, y: cap1 - barH, width: capW * 0.9, height: barH), cornerRadius: barH / 2), with: .color(Color.white.opacity(0.7)))
        c.fill(Path(roundedRect: CGRect(x: x0, y: cap2 - barH, width: capW * 0.55, height: barH), cornerRadius: barH / 2), with: .color(Color.white.opacity(0.7)))
        c.fill(Path(roundedRect: CGRect(x: x0, y: cap1 - lineH * 1.15 - barH, width: textSize * 5, height: barH), cornerRadius: barH / 2), with: .color(ink))
        c.fill(Path(CGRect(x: 0, y: h - max(2, h * 0.0035), width: w, height: max(2, h * 0.0035))), with: .color(Color.white.opacity(0.3)))
        c.fill(Path(CGRect(x: 0, y: h - max(2, h * 0.0035), width: w * 0.35, height: max(2, h * 0.0035))), with: .color(Color.white.opacity(0.9)))
        // The clear middle, dashed.
        let dp = max(1, w / 360)
        let clear = CGRect(x: leftW, y: topH, width: w - leftW - rightW, height: h - topH - botH)
        c.stroke(Path(clear), with: .color(soft), style: StrokeStyle(lineWidth: dp, dash: [6 * dp, 4 * dp]))
        // The tab strip at the top, the text drawn the right way round also when mirrored.
        ctx.clip(to: Path(rect))
        let tabY = rect.minY + max(topH * 0.62, 8)
        ctx.draw(Text("\(L.s("עוקבים"))   \(L.s("בשבילך"))").font(.system(size: max(9, w * 0.04), weight: .semibold)).foregroundColor(ink),
                 at: CGPoint(x: rect.midX, y: tabY), anchor: .center)
    }
}
