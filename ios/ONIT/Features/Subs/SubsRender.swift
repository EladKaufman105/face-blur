// Draws one subtitle at a moment in time: web/src/lib/subrender.ts (drawCue) on CoreGraphics and CoreText. Each word is laid out
// and drawn on its own so it can be hidden until said, pop, fade, jump, shake or stand out in the accent color. The system
// text layout does the right-to-left order and the Arabic shaping of each word. The editor's preview and the export both
// call this through SubsStage, so what you see is what is burned in.
import Foundation
import CoreGraphics
import CoreText
import CoreImage

enum SubsDraw {
    static let fadeMs = 160.0, popMs = 260.0, wordPopMs = 180.0, wordFadeMs = 200.0, bounceMs = 260.0, slideMs = 260.0
    static let zoomMs = 240.0, rotateMs = 320.0, glitchMs = 380.0, flickerMs = 500.0, cursorMs = 450.0
    static let flicker: [Double] = [0.1, 0.9, 0.2, 1, 0.35, 1, 0.6, 1, 0.8, 1]
    /// Words are spread over this part of the subtitle (speech ends a little before it does).
    static let speechPart = 0.92

    static func easeOut(_ x: Double) -> Double { 1 - pow(1 - x, 3) }
    static func clamp01(_ x: Double) -> Double { min(1, max(0, x)) }

    /// Overshoot then settle: 0.55 -> 1.1 -> 1.0.
    static func pop(_ x: Double) -> Double {
        if x >= 1 { return 1 }
        if x <= 0 { return 0.55 }
        if x < 0.6 { let u = x / 0.6; return 0.55 + 0.55 * (1 - (1 - u) * (1 - u)) }
        return 1.1 - 0.1 * ((x - 0.6) / 0.4)
    }

    struct W {
        var text: String
        /// Character offsets in the block's text.
        var from: Int
        var to: Int
    }

    struct Look {
        var visible = true
        var alpha = 1.0
        var scale = 1.0
        var dy = 0.0
        var rotate = 0.0
        var accent = false
        var plain: Bool { visible && alpha >= 0.999 && scale == 1 && dy == 0 && rotate == 0 && !accent }
    }

    struct Placed {
        var w: W
        var x: Double
        var width: Double
        var line: Int
        var look = Look()
    }

    struct Block {
        var text: String
        var size: Double
        var lh: Double
        var rtl: Bool
        var placed: [Placed]
        var lines: Int
        var activeIdx: Int
        var visibleEnd: Int
        var typed: Bool
        var font: CTFont
        var ascent: Double
        var descent: Double
    }

    /// The words of a text (runs without white space), with their character offsets.
    static func wordsOf(_ text: String) -> [W] {
        var out: [W] = []
        var cur = ""
        var from = 0
        var i = 0
        for ch in text {
            if ch.isWhitespace {
                if !cur.isEmpty { out.append(W(text: cur, from: from, to: i)); cur = "" }
            } else {
                if cur.isEmpty { from = i }
                cur.append(ch)
            }
            i += 1
        }
        if !cur.isEmpty { out.append(W(text: cur, from: from, to: i)) }
        return out
    }

    /// Right-to-left by the first letter of the text (Hebrew, Arabic, ...).
    static func rtlText(_ s: String) -> Bool {
        for u in s.unicodeScalars {
            let v = u.value
            let latin = (v >= 0x41 && v <= 0x5A) || (v >= 0x61 && v <= 0x7A) || (v >= 0xC0 && v <= 0x24F)
            let rtl = v >= 0x590 && v <= 0x8FF
            if latin { return false }
            if rtl { return true }
        }
        return false
    }

    /// When each word starts: the recognized times if they fit, else spread by length.
    static func starts(_ text: String, times: [Double]?, start: Double, end: Double) -> [Double] {
        let ws = wordsOf(text)
        if let t = times, t.count == ws.count { return t }
        let wt = ws.map { Double($0.text.count + 1) }
        var total = wt.reduce(0, +)
        if total == 0 { total = 1 }
        let span = max(0.001, end - start) * speechPart
        var acc = 0.0
        return wt.map { x in
            let s = start + span * acc / total
            acc += x
            return s
        }
    }

    /// The recognized start times of a line's words (`wi`: their places in `words`); nil if they don't match its text.
    static func cueWordTimes(_ text: String, wi: [Int]?, words: [SubsWord]) -> [Double]? {
        let n = wordsOf(text).count
        guard let wi = wi, wi.count == n else { return nil }
        var out: [Double] = []
        for k in wi {
            guard k >= 0 && k < words.count else { return nil }
            out.append(words[k].start)
        }
        return out
    }

    static func active(_ st: [Double], _ t: Double) -> Int {
        var a = -1
        for i in 0..<st.count { if st[i] <= t { a = i } else { break } }
        return a
    }

    // MARK: measuring and drawing text

    static func attributed(_ text: String, _ font: CTFont) -> NSAttributedString {
        NSAttributedString(string: text, attributes: [
            NSAttributedString.Key(kCTFontAttributeName as String): font,
            NSAttributedString.Key(kCTForegroundColorFromContextAttributeName as String): true,
        ])
    }

    static func width(_ text: String, _ font: CTFont) -> Double {
        if text.isEmpty { return 0 }
        let line = CTLineCreateWithAttributedString(attributed(text, font))
        return Double(CTLineGetTypographicBounds(line, nil, nil, nil))
    }

    static func color(_ hex: String, alpha extra: Double = 1) -> CGColor {
        var h = hex.trimmingCharacters(in: .whitespaces)
        if h.hasPrefix("#") { h.removeFirst() }
        if h.count == 3 { h = h.map { "\($0)\($0)" }.joined() }
        var v: UInt64 = 0
        Scanner(string: h).scanHexInt64(&v)
        var r = 0.0, g = 0.0, b = 0.0, a = 1.0
        if h.count >= 8 {
            r = Double((v >> 24) & 255) / 255; g = Double((v >> 16) & 255) / 255; b = Double((v >> 8) & 255) / 255; a = Double(v & 255) / 255
        } else {
            r = Double((v >> 16) & 255) / 255; g = Double((v >> 8) & 255) / 255; b = Double(v & 255) / 255
        }
        return CGColor(red: r, green: g, blue: b, alpha: a * extra)
    }

    static func roundRect(_ ctx: CGContext, _ x: Double, _ y: Double, _ w: Double, _ h: Double, _ r: Double) {
        let rect = CGRect(x: x, y: y, width: max(0, w), height: max(0, h))
        let rr = min(r, rect.width / 2, rect.height / 2)
        ctx.addPath(CGPath(roundedRect: rect, cornerWidth: rr, cornerHeight: rr, transform: nil))
        ctx.fillPath()
    }

    /// `text` with its left edge at `x`, middle of the line at `y`, filled or outlined in the context's colors.
    static func drawRun(_ ctx: CGContext, _ text: String, font: CTFont, ascent: Double, descent: Double, x: Double, y: Double, stroke: Bool) {
        if text.isEmpty { return }
        let line = CTLineCreateWithAttributedString(attributed(text, font))
        ctx.saveGState()
        ctx.textMatrix = CGAffineTransform(scaleX: 1, y: -1)
        ctx.textPosition = CGPoint(x: x, y: y + (ascent - descent) / 2)
        ctx.setTextDrawingMode(stroke ? .stroke : .fill)
        CTLineDraw(line, ctx)
        ctx.restoreGState()
    }

    static func partText(_ p: Placed, end: Int) -> String {
        if end >= p.w.to { return p.w.text }
        if end <= p.w.from { return "" }
        return String(p.w.text.prefix(end - p.w.from))
    }

    static func partWidth(_ p: Placed, end: Int, _ b: Block) -> Double {
        if end >= p.w.to { return p.width }
        if end <= p.w.from { return 0 }
        return width(partText(p, end: end), b.font)
    }

    /// A word (or the part of it that shows), in the current colors. A partly shown word grows from its start: the right
    /// edge in Hebrew, the left in English.
    static func fillWord(_ ctx: CGContext, _ p: Placed, y: Double, _ b: Block, end: Int, stroke: Bool = false) {
        if end <= p.w.from { return }
        let part = partText(p, end: end)
        let pw = end >= p.w.to ? p.width : width(part, b.font)
        let x = b.rtl ? p.x + p.width - pw : p.x
        drawRun(ctx, part, font: b.font, ascent: b.ascent, descent: b.descent, x: x, y: y, stroke: stroke)
    }

    /// Glow, outline (or shadow) and fill passes over `ps`; the word `accent` of the block in the accent color.
    static func passes(_ ctx: CGContext, _ ps: [Placed], _ b: Block, lineY: (Int) -> Double, _ st: SubsStyle, end: Int, accent: Int) {
        if ps.isEmpty { return }
        let size = b.size
        let highlight = st.effect == "highlight"
        if st.glow {
            ctx.saveGState()
            ctx.setFillColor(color(st.color))
            ctx.setShadow(offset: .zero, blur: CGFloat(size * 0.5), color: color(st.color))
            for _ in 0..<2 { for p in ps { fillWord(ctx, p, y: lineY(p.line), b, end: end) } }
            ctx.restoreGState()
        }
        if st.outline > 0 || st.shadow {
            ctx.saveGState()
            if st.shadow {
                ctx.setShadow(offset: CGSize(width: 0, height: -CGFloat(size * 0.05)), blur: CGFloat(size * 0.12), color: CGColor(red: 0, green: 0, blue: 0, alpha: 0.85))
            }
            if st.outline > 0 {
                ctx.setStrokeColor(color(st.outlineColor))
                ctx.setLineWidth(CGFloat(size * st.outline))
                ctx.setLineJoin(.round)
                for p in ps { fillWord(ctx, p, y: lineY(p.line), b, end: end, stroke: true) }
            } else {
                ctx.setFillColor(color(st.outlineColor))
                for p in ps { fillWord(ctx, p, y: lineY(p.line), b, end: end) }
            }
            ctx.restoreGState()
        }
        for p in ps {
            let i = b.placed.firstIndex(where: { $0.w.from == p.w.from && $0.line == p.line }) ?? -1
            ctx.setFillColor(color(i == accent || (highlight && p.look.accent) ? st.accent : st.color))
            fillWord(ctx, p, y: lineY(p.line), b, end: end)
        }
    }

    /// A text cursor right after the last typed letter: solid while typing, then blinking.
    static func drawCursor(_ ctx: CGContext, _ b: Block, lineY: (Int) -> Double, _ st: SubsStyle, sinceMs: Double) {
        if b.placed.isEmpty { return }
        let total = b.text.count
        if b.visibleEnd >= total && Int(floor(sinceMs / cursorMs)) % 2 == 1 { return }
        let at = b.visibleEnd
        var p = b.placed.first { $0.w.from < at && at <= $0.w.to + 1 } ?? b.placed.filter { $0.w.from < at }.last
        var x: Double
        var line: Int
        if p == nil || at == 0 {
            p = b.placed[0]
            line = p!.line
            x = b.rtl ? p!.x + p!.width : p!.x
        } else {
            line = p!.line
            let wpart = partWidth(p!, end: at, b)
            x = b.rtl ? p!.x + p!.width - wpart - b.size * 0.06 : p!.x + wpart + b.size * 0.06
        }
        let y = lineY(line)
        ctx.setFillColor(color(st.color))
        ctx.fill(CGRect(x: x - b.size * 0.045, y: y - b.lh / 2 + b.size * 0.12, width: b.size * 0.09, height: b.lh - b.size * 0.2))
    }

    // MARK: the cue

    /// Draws a subtitle of `blocks` (paragraphs: the text, then its translation) shown from `start` to `end` (seconds), at `t`,
    /// into a `w` x `h` frame. `ctx` has its origin at the top left (y down). `times`: per block, when each word starts.
    static func drawCue(_ ctx: CGContext, blocks: [String], start: Double, end: Double, t: Double, style st: SubsStyle,
                        w: Double, h: Double, times: [[Double]?] = [], bundle: Bundle = .main) {
        if !blocks.contains(where: { !SubsM.jsTrim($0).isEmpty }) || w <= 0 || h <= 0 { return }
        let effect = st.effect
        let oneWord = effect == "oneWord"
        let base = min(w, h) * 0.055 * st.size * (oneWord ? 1.25 : 1)
        let maxW = w * 0.86
        let since = (t - start) * 1000, until = (end - t) * 1000

        var alpha = 1.0, scale = 1.0, dy = 0.0, rotate = 0.0, glitch = 0.0
        switch effect {
        case "fade": alpha = clamp01(min(since / fadeMs, until / fadeMs))
        case "pop": scale = pop(since / popMs); alpha = clamp01(since / 70)
        case "slideUp":
            let u = easeOut(clamp01(since / slideMs))
            dy = (1 - u) * base * 1.4
            alpha = min(u, clamp01(until / fadeMs))
        case "zoom":
            let u = easeOut(clamp01(since / zoomMs))
            scale = 1.7 - 0.7 * u
            alpha = u
        case "rotate":
            let x = clamp01(since / rotateMs)
            rotate = -16 * (1 - easeOut(x))
            scale = pop(x)
            alpha = clamp01(since / 80)
        case "glitch":
            if since < glitchMs { glitch = base * 0.28 * (1 - since / glitchMs) * (Int(floor(since / 45)) % 2 == 0 ? 1 : -1) }
        case "flicker":
            if since < flickerMs { alpha = flicker[min(flicker.count - 1, max(0, Int(floor(since / 50))))] }
        default: break
        }

        var laid: [Block] = []
        for (bi, full) in blocks.enumerated() {
            if SubsM.jsTrim(full).isEmpty { continue }
            let ws = wordsOf(full)
            let t0 = bi < times.count ? times[bi] : nil
            let st0 = starts(full, times: t0, start: start, end: end)
            let a = active(st0, t)
            let size = laid.isEmpty ? base : base * 0.86
            var text = full
            var words = ws
            if oneWord {
                if a < 0 { continue }
                text = ws[a].text
                words = [W(text: text, from: 0, to: text.count)]
                scale = min(scale, pop((t - st0[a]) * 1000 / wordPopMs))
            }
            let font = SubsFonts.font(st, size: CGFloat(size), bundle: bundle)
            let ascent = Double(CTFontGetAscent(font)), descent = Double(CTFontGetDescent(font))
            let rtl = rtlText(text)
            let space = width(" ", font)
            var lines: [(items: [(w: W, width: Double)], width: Double)] = []
            for word in words {
                let wd = width(word.text, font)
                if var cur = lines.last, cur.width + space + wd <= maxW {
                    cur.items.append((word, wd))
                    cur.width += space + wd
                    lines[lines.count - 1] = cur
                } else {
                    lines.append(([(word, wd)], wd))
                }
            }
            var placed: [Placed] = []
            for (li, ln) in lines.enumerated() {
                var x = rtl ? (w + ln.width) / 2 : (w - ln.width) / 2
                for it in ln.items {
                    let left = rtl ? x - it.width : x
                    placed.append(Placed(w: it.w, x: left, width: it.width, line: li))
                    x = rtl ? x - it.width - space : x + it.width + space
                }
            }
            if !oneWord {
                for i in placed.indices {
                    let said = i <= a
                    let inWord = said ? (t - st0[i]) * 1000 : 0
                    switch effect {
                    case "wordPop":
                        placed[i].look.visible = said
                        if said { placed[i].look.scale = pop(inWord / wordPopMs) }
                    case "wordFade":
                        placed[i].look.visible = said
                        if said {
                            let u = clamp01(inWord / wordFadeMs)
                            placed[i].look.alpha = u
                            placed[i].look.dy = (1 - easeOut(u)) * size * 0.35
                        }
                    case "activeZoom": if i == a { placed[i].look.scale = 1.12; placed[i].look.accent = true }
                    case "bounce":
                        if i == a { placed[i].look.dy = -size * 0.3 * sin(Double.pi * clamp01(inWord / bounceMs)); placed[i].look.accent = true }
                    case "shake":
                        if i == a { placed[i].look.rotate = 7 * sin(2 * Double.pi * inWord / 160); placed[i].look.scale = 1.04; placed[i].look.accent = true }
                    case "highlight": if i == a { placed[i].look.accent = true }
                    default: break
                    }
                }
            }
            var visibleEnd = text.count
            if !oneWord {
                if effect == "typewriter" {
                    visibleEnd = a < 0 ? 0 : ws[a].to
                } else if effect == "letters" {
                    if a < 0 { visibleEnd = 0 } else {
                        let nextStart = a + 1 < st0.count ? st0[a + 1] : end
                        let span = max(0.001, (nextStart - st0[a]) * 0.7)
                        let len = ws[a].to - ws[a].from
                        visibleEnd = ws[a].from + max(1, min(len, Int(floor(Double(len) * clamp01((t - st0[a]) / span)))))
                    }
                } else if effect == "typing" {
                    let perChar = min(75, max(28, ((end - start) * 1000 * 0.75) / Double(max(1, text.count))))
                    visibleEnd = min(text.count, max(0, Int(floor(since / perChar))))
                }
            }
            laid.append(Block(text: text, size: size, lh: size * 1.24, rtl: rtl, placed: placed, lines: lines.count, activeIdx: oneWord ? 0 : a,
                              visibleEnd: visibleEnd, typed: effect == "typing", font: font, ascent: ascent, descent: descent))
        }
        if laid.isEmpty { return }
        let gap = base * 0.3
        let totalH = laid.reduce(0.0) { $0 + Double($1.lines) * $1.lh } + gap * Double(laid.count - 1)
        let margin = h * 0.04
        var top = min(max(h * st.position - totalH / 2, margin), max(margin, h - margin - totalH))
        let cy = top + totalH / 2

        ctx.saveGState()
        ctx.translateBy(x: 0, y: CGFloat(dy))
        if rotate != 0 {
            ctx.translateBy(x: CGFloat(w / 2), y: CGFloat(cy))
            ctx.rotate(by: CGFloat(rotate * Double.pi / 180))
            ctx.translateBy(x: -CGFloat(w / 2), y: -CGFloat(cy))
        }
        if scale != 1 {
            ctx.translateBy(x: CGFloat(w / 2), y: CGFloat(cy))
            ctx.scaleBy(x: CGFloat(scale), y: CGFloat(scale))
            ctx.translateBy(x: -CGFloat(w / 2), y: -CGFloat(cy))
        }
        ctx.setAlpha(CGFloat(alpha))
        for b in laid {
            let top0 = top
            let lineY: (Int) -> Double = { li in top0 + b.lh * (Double(li) + 0.5) }
            if st.box && b.visibleEnd > 0 {
                ctx.setFillColor(color(st.boxColor))
                for li in 0..<b.lines {
                    let vis = b.placed.filter { $0.line == li && $0.w.from < b.visibleEnd }
                    if vis.isEmpty { continue }
                    let x0 = vis.map { (b.rtl && $0.w.to > b.visibleEnd) ? $0.x + $0.width - partWidth($0, end: b.visibleEnd, b) : $0.x }.min()!
                    let x1 = vis.map { (!b.rtl && $0.w.to > b.visibleEnd) ? $0.x + partWidth($0, end: b.visibleEnd, b) : $0.x + $0.width }.max()!
                    let hx = b.size * 0.32, vy = b.size * 0.08
                    roundRect(ctx, x0 - hx, lineY(li) - b.lh / 2 - vy, x1 - x0 + 2 * hx, b.lh + 2 * vy, b.size * 0.3)
                }
            }
            if effect == "wordBox" && b.activeIdx >= 0 && b.activeIdx < b.placed.count {
                let p = b.placed[b.activeIdx]
                ctx.setFillColor(color(st.accent))
                roundRect(ctx, p.x - b.size * 0.2, lineY(p.line) - b.lh / 2 - b.size * 0.06, p.width + b.size * 0.4, b.lh + b.size * 0.12, b.size * 0.24)
            }
            if b.typed { drawCursor(ctx, b, lineY: lineY, st, sinceMs: since) }
            if glitch != 0 {
                let copies: [(Double, CGColor)] = [(glitch, CGColor(red: 1, green: 45.0 / 255, blue: 85.0 / 255, alpha: 0.8)),
                                                   (-glitch, CGColor(red: 61.0 / 255, green: 242.0 / 255, blue: 1, alpha: 0.8))]
                for (dx, col) in copies {
                    ctx.saveGState()
                    ctx.translateBy(x: CGFloat(dx), y: 0)
                    ctx.setFillColor(col)
                    for p in b.placed { fillWord(ctx, p, y: lineY(p.line), b, end: b.visibleEnd) }
                    ctx.restoreGState()
                }
            }
            passes(ctx, b.placed.filter { $0.look.plain }, b, lineY: lineY, st, end: b.visibleEnd, accent: -1)
            for (i, p) in b.placed.enumerated() {
                let l = p.look
                if l.plain || !l.visible || l.alpha <= 0.01 { continue }
                let wcx = p.x + p.width / 2, wcy = lineY(p.line)
                ctx.saveGState()
                ctx.setAlpha(CGFloat(alpha * l.alpha))
                ctx.translateBy(x: 0, y: CGFloat(l.dy))
                ctx.translateBy(x: CGFloat(wcx), y: CGFloat(wcy))
                if l.rotate != 0 { ctx.rotate(by: CGFloat(l.rotate * Double.pi / 180)) }
                if l.scale != 1 { ctx.scaleBy(x: CGFloat(l.scale), y: CGFloat(l.scale)) }
                ctx.translateBy(x: -CGFloat(wcx), y: -CGFloat(wcy))
                passes(ctx, [p], b, lineY: lineY, st, end: b.visibleEnd, accent: l.accent ? i : -1)
                ctx.restoreGState()
            }
            top += Double(b.lines) * b.lh + gap
        }
        ctx.restoreGState()
    }
}

/// A frame-sized transparent image with one subtitle drawn into it, cached by what it depends on.
enum SubsRender {
    private static let lock = NSLock()
    private struct Key: Equatable {
        var cue: SubsCue
        var style: SubsStyle
        var times: [Double]
        var w: Int
        var h: Int
        var q: Int
    }

    private static var cache: [(key: Key, image: CIImage)] = []

    /// The blocks a line shows: its text, and its translation under it when both are shown.
    static func blocks(_ c: SubsCue, _ st: SubsStyle) -> [String] {
        var out = [c.text]
        if st.show == .both, let tr = c.tr, !SubsM.jsTrim(tr).isEmpty { out.append(tr) }
        return out
    }

    static func cgImage(cue c: SubsCue, words: [SubsWord], style st: SubsStyle, t: Double, width w: Int, height h: Int, bundle: Bundle = .main) -> CGImage? {
        guard w > 0, h > 0 else { return nil }
        let space = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
        guard let ctx = CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: 0, space: space,
                                  bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { return nil }
        ctx.translateBy(x: 0, y: CGFloat(h))
        ctx.scaleBy(x: 1, y: -1)
        ctx.setAllowsFontSmoothing(false)
        // With the translation alone the line's text is not the spoken words (web: no word times).
        let times: [[Double]?] = st.show == .tr ? [] : [SubsDraw.cueWordTimes(c.text, wi: c.wi, words: words)]
        SubsDraw.drawCue(ctx, blocks: blocks(c, st), start: c.start, end: c.end, t: t, style: st, w: Double(w), h: Double(h), times: times, bundle: bundle)
        return ctx.makeImage()
    }

    /// The cached image of the line at `t` for a `w` x `h` frame.
    static func image(cue c: SubsCue, words: [SubsWord], style st: SubsStyle, t: Double, width w: Int, height h: Int) -> CIImage? {
        // A line with no effect looks the same all along; the others change with the time (one frame = 1/30 s).
        let q = st.effect == "none" ? 0 : Int((t * 30).rounded(.down))
        // The key is EVERYTHING that is drawn, compared whole: the line as it is shown (its text is the masked one), the
        // whole style (after the speaker's colour), the word times the effects follow, the size and the time step.
        var times: [Double] = []
        if st.effect != "none" { for k in c.words where k >= 0 && k < words.count { times.append(words[k].start) } }
        let key = Key(cue: c, style: st, times: times, w: w, h: h, q: q)
        lock.lock()
        if let hit = cache.first(where: { $0.key == key }) { lock.unlock(); return hit.image }
        lock.unlock()
        guard let cg = cgImage(cue: c, words: words, style: st, t: t, width: w, height: h) else { return nil }
        let img = CIImage(cgImage: cg)
        lock.lock()
        cache.append((key, img))
        if cache.count > 6 { cache.removeFirst() }
        lock.unlock()
        return img
    }
}

/// The burn-in: the line shown at the frame's SOURCE time, masked and with cut words taken out, drawn over the final picture.
/// LAST in `FrameEffectChain.standard()`.
struct SubsStage: FrameEffect {
    func apply(_ image: CIImage, context: FrameContext) -> CIImage {
        // "Don't burn in": the export's choice. Only the picture: the bleeps are in the sound as before.
        if context.resources.isExport && !context.resources.burnSubs { return image }
        guard let s = context.edit.subs, !s.cues.isEmpty else { return image }
        let cues = SubsExported.cached(s, cutRanges: context.edit.cutRanges)
        guard let cue = Subs.cueAt(cues, context.sourceTime) else { return image }
        let ext = image.extent
        let w = Int(ext.width.rounded()), h = Int(ext.height.rounded())
        // Each speaker's text colour (the style's own for speaker 1 and for lines with no speaker).
        let style = SubsSpeakStyle.forSpeaker(s.style, cue.speaker)
        guard let overlay = SubsRender.image(cue: cue, words: s.words, style: style, t: context.sourceTime, width: w, height: h) else { return image }
        let placed = overlay.transformed(by: CGAffineTransform(translationX: ext.minX, y: ext.minY))
        return placed.composited(over: image).cropped(to: ext)
    }
}
