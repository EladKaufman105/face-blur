// The statistics panel under the detection's progress (a tap on the percentage): where the time goes, now and over the
// last minute, for whoever tunes detection on a device (A/ui/AnalysisStatsPanel.kt).
import SwiftUI
import UIKit

struct FacesStatsPanel: View {
    @ObservedObject var faces: FacesSession

    @State private var more = false
    @State private var copied = false
    @State private var started = Date()

    private enum Cell: String, Identifiable {
        case detect, frame, resolution, sampling, backend, mode, workers, fine, coarse, yunet, crops
        var id: String { rawValue }

        var label: String {
            switch self {
            case .detect: return L.s("זיהוי")
            case .frame: return L.s("פריים")
            case .resolution: return L.s("רזולוציה")
            case .sampling: return L.s("דגימה")
            case .backend: return L.s("מנוע")
            case .mode: return L.s("סוג הזיהוי")
            case .workers: return L.s("תהליכונים")
            case .fine: return L.s("מעבר עדין")
            case .coarse: return L.s("מעבר גס")
            case .yunet: return L.s("YuNet")
            case .crops: return L.s("בדיקות חיתוך")
            }
        }

        var info: String {
            switch self {
            case .detect: return L.s("כמה זמן לוקח זיהוי פנים אחד. זה החלק הכבד.")
            case .frame: return L.s("הזמן לעיבוד פריים אחד.")
            case .resolution: return L.s("גודל התמונה שגלאי הפנים בודק. יורד אוטומטית במכשיר איטי.")
            case .sampling: return L.s("כל כמה פריימים מחפשים פנים. \"קל\": בדיקה מהירה יותר; המעקב משלים בין הבדיקות.")
            case .backend: return L.s("איפה רץ זיהוי הפנים: במעבד הגרפי (GPU) או במעבד, ובאיזה דיוק. כשאין GPU, כתוב למה.")
            case .mode: return L.s("רגיל, מורחב (כל פריים), מהיר או סלפי, והרגישות שנבחרה.")
            case .workers: return L.s("כמה גלאים עובדים במקביל, מתוך המקסימום.")
            case .fine: return L.s("זמן המעבר המפורט בכל זיהוי.")
            case .coarse: return L.s("זמן המעבר המהיר שמוצא פנים גדולות.")
            case .yunet: return L.s("זמן הגלאי השני (YuNet) בכל זיהוי.")
            case .crops: return L.s("כמה בדיקות חוזרות על פנים לא ודאיות בכל זיהוי, וזמן כל אחת.")
            }
        }
    }

    private enum Size {
        case big, mid, detail
        var chart: CGFloat { self == .big ? 42 : (self == .mid ? 26 : 0) }
        var font: Font {
            switch self {
            case .big: return .allo(28, .bold, relativeTo: .title)
            case .mid: return .allo(18, .semibold, relativeTo: .headline)
            case .detail: return .allo(14, .semibold)
            }
        }
    }

    var body: some View {
        if let s = faces.stats {
            VStack(spacing: 8) {
                row([.detect], .big, s)
                row([.frame, .resolution, .sampling], .mid, s)
                HStack {
                    Button { withAnimation(.easeOut(duration: 0.2)) { more.toggle() } } label: {
                        HStack(spacing: 4) {
                            Text(more ? L.s("פחות פרטים") : L.s("עוד פרטים"))
                            OnitIcon(more ? .keyboardArrowUp : .keyboardArrowDown, size: 18)
                        }
                    }
                    .buttonStyle(OnitTextButtonStyle())
                    Spacer()
                    Button { copy(s) } label: {
                        HStack(spacing: 4) {
                            if copied { OnitIcon(.check, size: 16) }
                            Text(copied ? L.s("הנתונים הועתקו") : L.s("העתק"))
                        }
                    }
                    .buttonStyle(OnitTextButtonStyle())
                    .accessibilityIdentifier("stats-copy")
                }
                if more {
                    let selfie = s.latest.mode == "selfie"
                    row([.backend, .mode], .detail, s)
                    row(selfie ? [.workers, .fine] : [.workers, .fine, .coarse], .detail, s)
                    if !selfie { row([.yunet, .crops], .detail, s) }
                }
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("faces-stats")
        }
    }

    private func copy(_ s: FacesStats) {
        let info = Bundle.main.infoDictionary
        let version = (info?["CFBundleShortVersionString"] as? String ?? "?") + " (" + (info?["CFBundleVersion"] as? String ?? "?") + ")"
        UIPasteboard.general.string = s.report(app: "ONIT iOS \(version)",
                                               device: "\(UIDevice.current.model), iOS \(UIDevice.current.systemVersion)",
                                               percent: Int(faces.progress * 100),
                                               elapsed: faces.detectStarted.map { Date().timeIntervalSince($0) } ?? 0)
        copied = true
        Task { @MainActor in
            try? await Task.sleep(nanoseconds: 2_000_000_000)
            copied = false
        }
    }

    private func row(_ cells: [Cell], _ size: Size, _ s: FacesStats) -> some View {
        HStack(alignment: .top, spacing: 8) {
            ForEach(cells) { c in StatCell(label: c.label, info: c.info, value: value(c, s), big: size.font, chart: size.chart,
                                           series: series(c, s), color: color(c), step: c == .resolution || c == .sampling,
                                           flat: size == .detail) }
        }
    }

    private func value(_ c: Cell, _ s: FacesStats) -> String {
        func ltr(_ t: String) -> String { "\u{2066}\(t)\u{2069}" }
        let f = FacesStats.format
        switch c {
        case .detect: return ltr(f(s.detectMs) + " ms")
        case .frame: return ltr(f(s.frameMs) + " ms")
        case .resolution: return ltr("\(s.latest.side) px")
        case .sampling: return L.s("כל %@", ltr("\(s.every)"))
        case .backend: return ltr(s.latest.backend)
        case .mode:
            let name: String
            switch s.latest.mode {
            case "fast": name = L.s("מהיר")
            case "selfie": name = L.s("סלפי")
            case "extended": name = L.s("מעמיק")
            default: name = L.s("רגיל")
            }
            return s.latest.sensitivity > 0 ? name + " · " + ltr("\(s.latest.sensitivity)%") : name
        case .workers: return ltr("1/1")
        case .fine: return ltr(f(s.fineMs) + " ms")
        case .coarse: return ltr(f(s.coarseMs) + " ms")
        case .yunet: return ltr(f(s.yunetMs) + " ms")
        case .crops: return ltr("\(f(s.cropsPerDetection)) × \(f(s.cropMs)) ms")
        }
    }

    private func series(_ c: Cell, _ s: FacesStats) -> [Double]? {
        switch c {
        case .detect: return s.detectHistory
        case .frame: return s.frameHistory
        case .resolution: return s.sideHistory
        case .sampling: return s.everyHistory
        default: return nil
        }
    }

    private func color(_ c: Cell) -> Color {
        switch c {
        case .detect: return Color(red: 0x5B / 255.0, green: 0x8C / 255.0, blue: 1)
        case .frame: return Pal.primary
        case .resolution: return Pal.amber
        default: return Color(red: 0x3C / 255.0, green: 0xCF / 255.0, blue: 0xB4 / 255.0)
        }
    }
}

/// A tile: the label with its (i), the value, and the last minute's chart.
private struct StatCell: View {
    let label: String
    let info: String
    let value: String
    let big: Font
    let chart: CGFloat
    let series: [Double]?
    let color: Color
    let step: Bool
    let flat: Bool
    @State private var open = false

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Button { open = true } label: {
                HStack(spacing: 4) {
                    Text(label).font(.allo(12, .semibold)).lineLimit(1).minimumScaleFactor(0.6)
                    Image(systemName: "info.circle").font(.system(size: 12))
                }
                .foregroundColor(Pal.muted)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityHint(info)
            .popover(isPresented: $open) {
                Text(info)
                    .font(.allo(13))
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(width: 240)
                    .padding(12)
                    .presentationCompactAdaptation(.popover)
            }
            Text(value)
                .font(big)
                .monospacedDigit()
                .lineLimit(2)
                .minimumScaleFactor(0.4)
            if let series = series, chart > 0 {
                Sparkline(values: series, color: color, step: step).frame(height: chart)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, chart > 30 ? 12 : 8)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(flat ? Pal.surface : Pal.surface2, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
    }
}

/// The samples as an area under a line across the whole width, oldest at the left. Times as a smooth curve that never
/// overshoots a sample; `step`: the value holds until it jumps.
private struct Sparkline: View {
    let values: [Double]
    let color: Color
    let step: Bool

    var body: some View {
        Canvas { ctx, size in
            if values.count < 2 { return }
            let stroke: CGFloat = 1.5
            let top = stroke, bottom = size.height - stroke / 2
            let lo = step ? (values.min() ?? 0) : 0
            let hi = values.max() ?? 0
            let span = hi - lo
            let ys: [CGFloat] = values.map { v in
                if span <= 0 { return step ? size.height / 2 : (hi > 0 ? top : bottom) }
                let part = CGFloat((v - lo) / span)
                return step ? bottom - (0.15 + 0.7 * part) * (bottom - top) : bottom - part * (bottom - top)
            }
            let dx = size.width / CGFloat(values.count - 1)
            var line = Path()
            line.move(to: CGPoint(x: 0, y: ys[0]))
            for i in 1..<ys.count {
                let a = CGFloat(i - 1) * dx, b = CGFloat(i) * dx
                if step {
                    line.addLine(to: CGPoint(x: b, y: ys[i - 1]))
                    line.addLine(to: CGPoint(x: b, y: ys[i]))
                } else {
                    // Level at both ends of each piece: a curve that stays between its two samples.
                    line.addCurve(to: CGPoint(x: b, y: ys[i]), control1: CGPoint(x: a + dx / 2, y: ys[i - 1]),
                                  control2: CGPoint(x: b - dx / 2, y: ys[i]))
                }
            }
            var area = line
            area.addLine(to: CGPoint(x: size.width, y: size.height))
            area.addLine(to: CGPoint(x: 0, y: size.height))
            area.closeSubpath()
            ctx.fill(area, with: .color(color.opacity(0.2)))
            ctx.stroke(line, with: .color(color), style: StrokeStyle(lineWidth: stroke, lineCap: .round, lineJoin: .round))
        }
        .environment(\.layoutDirection, .leftToRight)
        .accessibilityHidden(true)
    }
}
