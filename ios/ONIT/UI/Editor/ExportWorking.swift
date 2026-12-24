// The export's progress screen (Android ui/ExportWorking.kt): the picture being exported and the progress card under
// it (beside it on a wide screen).
// PRIVACY: the only picture here is the export's own composed frame (blurred, as it is being written). Until the first
// one there is no picture at all: never the source's thumbnail.
import SwiftUI
import UIKit

private let exportTick = Timer.publish(every: 0.5, on: .main, in: .common).autoconnect()

struct ExportWorkingView: View {
    let title: String
    let glyph: OnitGlyph
    let progress: Double
    let startedAt: Date
    var preview: CGImage?
    var stats: ExportStats?
    /// false: no stats panel (the sound-only export).
    var hasStats = true
    let cancelLabel: String
    let cancel: () -> Void

    @State private var showStats = false
    @State private var eta = ExportEta()
    @State private var leftMs: Int?
    @State private var elapsedMs = 0
    @State private var cardHeight: CGFloat = 0

    var body: some View {
        GeometryReader { geo in
            let inner = CGSize(width: max(0, geo.size.width - 40), height: max(0, geo.size.height - 24))
            if geo.size.width > geo.size.height && geo.size.width > 700 {
                HStack(spacing: 20) {
                    live(maxHeight: inner.height)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                    card(statsHeight: max(100, inner.height - 170))
                        .frame(width: min(400, inner.width / 2))
                }
                .padding(.horizontal, 20)
                .padding(.vertical, 12)
            } else {
                // The card's own lines are never squeezed; the picture gets what they leave, at least 200 points
                // (or its own height at full width), else it isn't shown.
                let gap: CGFloat = 16
                let aspect = preview.map { CGFloat($0.width) / CGFloat(max(1, $0.height)) }
                let own = aspect.map { inner.width / $0 } ?? .infinity
                let least = min(200, own)
                let room = inner.height - cardHeight - gap
                VStack(spacing: gap) {
                    if preview != nil && room >= least {
                        live(maxHeight: min(room, own))
                            .frame(height: min(room, own))
                    }
                    card(statsHeight: max(100, inner.height - gap - least - 170))
                        .background(GeometryReader { g in
                            Color.clear
                                .onAppear { cardHeight = g.size.height }
                                .onChange(of: g.size.height) { h in cardHeight = h }
                        })
                }
                .padding(.horizontal, 20)
                .padding(.vertical, 12)
                .frame(width: geo.size.width, height: geo.size.height)
            }
        }
        .onAppear { tick() }
        .onReceive(exportTick) { _ in tick() }
    }

    private func tick() {
        let now = Int(ProcessInfo.processInfo.systemUptime * 1000)
        leftMs = eta.smooth(eta.remainingMs(progress, now: now), now: now)
        elapsedMs = max(0, Int(Date().timeIntervalSince(startedAt) * 1000))
    }

    private var percent: Int { Int((min(1, max(0, progress)) * 100).rounded()) }

    @ViewBuilder
    private func live(maxHeight: CGFloat) -> some View {
        if let image = preview {
            Image(decorative: image, scale: 1)
                .resizable()
                .scaledToFit()
                .background(Color.black)
                .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                .overlay(alignment: .topLeading) {
                    HStack(spacing: 8) {
                        Circle().fill(Pal.primary).frame(width: 7, height: 7)
                        Text(L.s("תצוגה חיה של הייצוא"))
                            .font(.allo(12, .medium))
                            .foregroundColor(.white)
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 4)
                    .background(Color.black.opacity(0.55), in: Capsule())
                    .padding(12)
                }
                .frame(maxHeight: maxHeight)
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier("export-live")
        }
    }

    private func card(statsHeight: CGFloat) -> some View {
        PanelCard {
            HStack(spacing: 14) {
                OnitIcon(glyph, size: 24)
                    .foregroundColor(Pal.primary)
                    .frame(width: 44, height: 44)
                    .background(Pal.primarySoft, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.allo(15, .semibold))
                    Text(ExportText.time(elapsedMs: elapsedMs, leftMs: leftMs))
                        .font(.allo(14))
                        .monospacedDigit()
                        .foregroundColor(Pal.muted)
                        .accessibilityIdentifier("export-time")
                }
                Spacer()
                Button {
                    if hasStats { withAnimation(.easeOut(duration: 0.2)) { showStats.toggle() } }
                } label: {
                    Text("\u{2066}\(percent)%\u{2069}")
                        .font(.allo(28, .bold, relativeTo: .title))
                        .monospacedDigit()
                        .foregroundColor(Pal.primary)
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("export-percent")
            }
            if showStats, let s = stats {
                ScrollView {
                    ExportStatsPanel(stats: s, percent: percent, elapsedMs: elapsedMs, leftMs: leftMs)
                }
                .frame(maxHeight: statsHeight)
                .fixedSize(horizontal: false, vertical: false)
            }
            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    Capsule().fill(Pal.surface3)
                    Capsule().fill(Pal.text).frame(width: geo.size.width * CGFloat(min(1, max(0.02, progress))))
                }
            }
            .frame(height: 8)
            .accessibilityElement()
            .accessibilityValue("\(percent)%")
            HStack(spacing: 14) {
                Text(L.s("השאירו את האפליקציה פתוחה"))
                    .font(.allo(13))
                    .foregroundColor(Pal.muted)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Button(cancelLabel, action: cancel)
                    .buttonStyle(SoftButtonStyle())
                    .accessibilityIdentifier("export-cancel")
            }
        }
    }
}

// MARK: - the stats panel (Android ui/ExportStatsPanel.kt)

private enum ExportCell: String {
    case fps, frames, encoder, time, audio, size, bitrate

    var label: String {
        switch self {
        case .fps: return L.s("קצב קידוד")
        case .frames: return L.s("פריימים")
        case .encoder: return L.s("מקודד")
        case .time: return L.s("זמן")
        case .audio: return L.s("שלבי הסאונד")
        case .size: return L.s("גודל")
        case .bitrate: return L.s("קצב סיביות")
        }
    }

    var info: String {
        switch self {
        case .fps: return L.s("כמה פריימים מקודדים בכל שנייה, עכשיו. מעל קצב הסרטון עצמו: הייצוא מהיר מהצפייה בו.")
        case .frames: return L.s("כמה פריימים עברו עיבוד מתוך כל הפריימים של הסרטון (בקירוב).")
        case .encoder: return L.s("הקידוד: H.264 או HEVC. \"חומרה (כנראה)\" אומר שהמכשיר מציע מקודד חומרה לסוג הזה ובדרך כלל משתמשים בו; המערכת לא אומרת איזה מקודד נבחר בפועל.")
        case .time: return L.s("כמה זמן עבר, וכמה נשאר בהערכה לפי ההתקדמות.")
        case .audio: return L.s("מה קורה לסאונד בייצוא: מועתק כמו שהוא, מקודד מחדש (עם אפקטים או חיתוכים) או נוצר מחדש (שינוי קול).")
        case .size: return L.s("גודל התמונה: מהמקור לתוצאה.")
        case .bitrate: return L.s("כמה סיביות בשנייה מבקשים מהמקודד.")
        }
    }
}

enum ExportStatsText {
    static func fmt(_ v: Double) -> String {
        v >= 9.95 ? String(Int(v.rounded())) : String(format: "%.1f", locale: Locale(identifier: "en_US_POSIX"), v)
    }

    static func audio(_ s: AudioStep) -> String {
        switch s {
        case .copy: return L.s("הסאונד מועתק כמו שהוא")
        case .reencode: return L.s("קידוד מחדש")
        case .pitch: return L.s("קול ששונה")
        case .voice: return L.s("עיבוד הקול")
        case .sfx: return L.s("אפקטי סאונד")
        case .cuts: return L.s("הוצאת קטעים")
        case .muted: return L.s("אין סאונד")
        }
    }

    static func encoder(_ hardware: Bool?) -> String {
        switch hardware {
        case .some(true): return L.s("חומרה (כנראה)")
        case .some(false): return L.s("תוכנה")
        case .none: return L.s("לא ידוע")
        }
    }

    private static func mbps(_ b: Int) -> String {
        String(format: "%.1f", locale: Locale(identifier: "en_US_POSIX"), Double(b) / 1e6)
    }

    /// The stats as plain text to paste to an AI agent: keys in English in every language (Android `exportStatsReport`).
    static func report(_ e: ExportStats, app: String, device: String, elapsedMs: Int, percent: Int) -> String {
        let f = e.facts
        let h = e.fpsHistory
        let empty = h.values.isEmpty
        var fps = String(format: "%.2f", locale: Locale(identifier: "en_US_POSIX"), f.fps)
        while fps.hasSuffix("0") { fps.removeLast() }
        if fps.hasSuffix(".") { fps.removeLast() }
        let kind: String
        switch f.hardware {
        case .some(true): kind = ", hardware (likely)"
        case .some(false): kind = ", software"
        case .none: kind = ""
        }
        return [
            "# ONIT export stats (iOS)",
            "app: \(app)",
            "device: \(device)",
            "elapsed: \(ExportText.clock(Double(elapsedMs) / 1000)) · progress: \(percent)%",
            "source: \(f.srcWidth)x\(f.srcHeight), \(fps) fps",
            "output: \(f.width)x\(f.height), \(f.codecName), \(mbps(f.bitrate)) Mbps",
            "encoder: VideoToolbox \(f.codecName)\(kind)",
            "encode_fps: now \(fmt(e.fps)), avg \(fmt(empty ? e.fps : h.avg)), min \(fmt(empty ? e.fps : h.min)), max \(fmt(empty ? e.fps : h.max))",
            "encode_fps_whole_export: \(fmt(e.fpsAvg))",
            "frames: \(e.latest.frames) of about \(f.totalFrames)",
            "audio_steps: \(f.audio.map { $0.rawValue }.joined(separator: ", "))",
        ].joined(separator: "\n")
    }
}

struct ExportStatsPanel: View {
    let stats: ExportStats
    let percent: Int
    let elapsedMs: Int
    let leftMs: Int?

    @State private var more = false
    @State private var copied = false
    @State private var explained: ExportCell?

    var body: some View {
        VStack(spacing: 8) {
            row([.fps, .frames], big: true)
            row([.encoder], big: false)
            row([.time], big: false)
            HStack {
                Button {
                    withAnimation(.easeOut(duration: 0.2)) { more.toggle() }
                } label: {
                    HStack(spacing: 4) {
                        Text(more ? L.s("פחות פרטים") : L.s("עוד פרטים"))
                        OnitIcon(.keyboardArrowDown, size: 18).rotationEffect(.degrees(more ? 180 : 0))
                    }
                }
                .buttonStyle(OnitTextButtonStyle())
                Spacer()
                Button {
                    let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
                    UIPasteboard.general.string = ExportStatsText.report(
                        stats, app: version, device: "\(UIDevice.current.model), iOS \(UIDevice.current.systemVersion)",
                        elapsedMs: elapsedMs, percent: percent)
                    copied = true
                    DispatchQueue.main.asyncAfter(deadline: .now() + 2) { copied = false }
                } label: {
                    HStack(spacing: 4) {
                        OnitIcon(copied ? .check : .copy, size: 16)
                        Text(copied ? L.s("הנתונים הועתקו") : L.s("העתק"))
                    }
                }
                .buttonStyle(OnitTextButtonStyle())
                .accessibilityIdentifier("export-stats-copy")
            }
            if more {
                row([.size], big: false, flat: true)
                row([.bitrate, .audio], big: false, flat: true)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("export-stats")
        .onitDialog(explained?.label ?? "", isPresented: Binding(get: { explained != nil }, set: { if !$0 { explained = nil } }),
                    message: explained?.info,
                    buttons: [OnitDialogButton(title: L.s("סגור"), role: .cancel)])
    }

    private func row(_ cells: [ExportCell], big: Bool, flat: Bool = false) -> some View {
        HStack(spacing: 8) {
            ForEach(cells, id: \.self) { tile($0, big: big, flat: flat) }
        }
        .fixedSize(horizontal: false, vertical: true)
    }

    private func tile(_ cell: ExportCell, big: Bool, flat: Bool) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Button { explained = cell } label: {
                HStack(spacing: 4) {
                    Text(cell.label).font(.allo(12, .medium)).lineLimit(1).minimumScaleFactor(0.6)
                    OnitIcon(.info, size: 14)
                }
                .foregroundColor(Pal.muted)
            }
            .buttonStyle(.plain)
            Text(value(cell))
                .font(.allo(big ? 26 : flat ? 14 : 18, .semibold))
                .monospacedDigit()
                .lineLimit(cell == .audio ? 3 : 1)
                .minimumScaleFactor(0.4)
            if cell == .fps {
                Spacer(minLength: 0)
                Sparkline(values: stats.fpsHistory.values)
                    .stroke(Color(red: 0.36, green: 0.55, blue: 1), style: StrokeStyle(lineWidth: 1.5, lineJoin: .round))
                    .frame(maxWidth: .infinity)
                    .frame(height: 42)
                    .environment(\.layoutDirection, .leftToRight)
                    .accessibilityHidden(true)
            } else if cell == .frames {
                Spacer(minLength: 0)
                let done = CGFloat(stats.latest.frames) / CGFloat(max(1, stats.facts.totalFrames))
                GeometryReader { geo in
                    ZStack(alignment: .leading) {
                        Capsule().fill(Pal.outlineSoft)
                        Capsule().fill(Color(red: 0.36, green: 0.55, blue: 1)).frame(width: geo.size.width * min(1, max(0, done)))
                    }
                }
                .frame(height: 8)
            } else if cell == .encoder {
                Text(ExportStatsText.encoder(stats.facts.hardware)).font(.allo(12, .medium)).foregroundColor(Pal.muted)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, big ? 12 : 8)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(flat ? Pal.surface : Pal.surface2, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("export-stat-\(cell.rawValue)")
    }

    private func value(_ cell: ExportCell) -> String {
        let f = stats.facts
        func ltr(_ s: String) -> String { "\u{2066}\(s)\u{2069}" }
        switch cell {
        case .fps: return ltr("\(ExportStatsText.fmt(stats.fps)) fps")
        case .frames: return ltr("\(min(stats.latest.frames, max(f.totalFrames, stats.latest.frames)))/\(f.totalFrames)")
        case .encoder: return ltr(f.codecName)
        case .time:
            let past = ltr(ExportText.clock(Double(elapsedMs) / 1000))
            guard let left = leftMs else { return past }
            return past + " · " + L.s("עוד כ-%@", ltr(ExportText.clock(Double(left) / 1000)))
        case .audio: return f.audio.map(ExportStatsText.audio).joined(separator: " · ")
        case .size:
            if f.srcWidth == f.width && f.srcHeight == f.height { return ltr("\(f.width)×\(f.height)") + " · " + L.s("ללא שינוי") }
            return ltr("\(f.srcWidth)×\(f.srcHeight) → \(f.width)×\(f.height) px")
        case .bitrate:
            return ltr(String(format: "%.1f Mbps", locale: Locale(identifier: "en_US_POSIX"), Double(f.bitrate) / 1e6))
        }
    }
}

/// A line of the samples from 0 up, across the whole width.
private struct Sparkline: Shape {
    var values: [Double]

    func path(in rect: CGRect) -> Path {
        var p = Path()
        guard values.count > 1 else { return p }
        let hi = values.max() ?? 0
        for (i, v) in values.enumerated() {
            let x = rect.minX + rect.width * CGFloat(i) / CGFloat(values.count - 1)
            let y = hi > 0 ? rect.maxY - CGFloat(v / hi) * (rect.height - 2) - 1 : rect.maxY - 1
            if i == 0 { p.move(to: CGPoint(x: x, y: y)) } else { p.addLine(to: CGPoint(x: x, y: y)) }
        }
        return p
    }
}
