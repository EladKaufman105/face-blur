// The batch while it runs and at the end (web/src/ui/Batch.tsx BatchProgress): each video's status, cancel (with a
// confirmation), skip, and the end review that flags what needs a look (faces found unclearly, a fast or selfie run,
// failures, notes). "Check" opens the video in the editor. Leaving this screen does not stop the batch.
import SwiftUI

struct BatchQueueView: View {
    let batchID: UUID
    let onCheck: (UUID) -> Void

    @EnvironmentObject private var store: ProjectStore
    @ObservedObject private var runner = BatchRunner.shared
    @Environment(\.dismiss) private var dismiss
    @State private var confirmCancel = false

    private var record: BatchRecord? { return runner.record(batchID) }
    private var live: BatchEngine? {
        guard let e = runner.engine, e.record.id == batchID else { return nil }
        return e
    }
    private var running: Bool { return runner.isLocked(batch: batchID) }

    var body: some View {
        NavigationStack {
            ScrollView {
                if let r = record {
                    VStack(alignment: .leading, spacing: 14) {
                        header(r)
                        // What needs a look comes first once it's over.
                        ForEach(ordered(r)) { it in
                            row(it, r)
                        }
                    }
                    .padding(16)
                } else {
                    VStack(spacing: 12) {
                        Text(L.s("אין עיבוד כרגע.")).font(.allo(15))
                    }
                    .padding(24)
                }
            }
            .background(Pal.bg.ignoresSafeArea())
            .navigationTitle(L.s("כמה סרטונים"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L.s("חזרה")) { leave() }
                        .accessibilityIdentifier("batch-back")
                }
            }
            .onitDialog(L.s("לבטל את העיבוד?"), isPresented: $confirmCancel,
                        message: L.s("הסרטון שבעיבוד ומה שממתין ייעצרו. סרטונים שכבר נשמרו נשארים."),
                        buttons: [OnitDialogButton(title: L.s("המשך"), role: .cancel),
                                  OnitDialogButton(title: L.s("בטל הכל"), role: .destructive) { runner.cancel() }])
        }
        .foregroundColor(Pal.text)
        .accessibilityIdentifier("batch-queue")
    }

    private func leave() {
        // To the home screen: the batch (or its results) stays behind the banner there.
        runner.screen = nil
    }

    /// Done with the results: the batch is let go, and the home screen's banner with it.
    private func finish() {
        runner.close()
        runner.screen = nil
    }

    private func ordered(_ r: BatchRecord) -> [BatchItem] {
        if running || r.hasUnfinished { return r.items }
        return r.items.filter { $0.needsCheck } + r.items.filter { !$0.needsCheck }
    }

    // MARK: Header

    private func title(_ r: BatchRecord) -> String {
        if let e = live, e.state == .running {
            return L.s("מעבד סרטונים · %d מתוך %d", min(r.items.count, r.doneCount + 1), r.items.count)
        }
        if let e = live, e.state == .paused { return L.s("העיבוד מושהה") }
        if r.cancelled { return L.s("העיבוד הופסק") }
        if r.hasUnfinished { return L.s("העיבוד לא הסתיים") }
        return L.s("העיבוד הסתיים")
    }

    private func header(_ r: BatchRecord) -> some View {
        let frac = running ? (live?.overallProgress ?? 0)
            : (r.items.isEmpty ? 0 : Double(r.doneCount) / Double(r.items.count))
        let failed = r.items.filter { $0.status == .failed || $0.status == .interrupted }.count
        let over = !running && !(r.hasUnfinished && !r.cancelled)
        return PanelCard {
            HStack(spacing: 12) {
                if over {
                    OnitIcon(.check, size: 24)
                        .foregroundColor(.white)
                        .frame(width: 44, height: 44)
                        .background(EditorGroup.faces.color, in: Circle())
                        .accessibilityHidden(true)
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(title(r)).font(.allo(over ? 20 : 17, .bold)).accessibilityIdentifier("batch-title")
                    if over {
                        Text(L.s("%d נשמרו", r.savedCount)
                             + (r.checkCount > 0 ? " · " + L.s("%d לבדיקה", r.checkCount) : "")
                             + (failed > 0 ? " · " + L.s("%d נכשלו", failed) : ""))
                            .font(.allo(14))
                            .foregroundColor(Pal.muted)
                            .accessibilityIdentifier("batch-summary")
                    }
                }
            }
            if running, let e = live, let cur = r.items.first(where: { $0.status.isBusy }) {
                Text(cur.name + " · " + statusText(cur))
                    .font(.allo(14))
                    .foregroundColor(Pal.muted)
                    .lineLimit(1)
                    .accessibilityValue("\(Int((e.itemProgress * 100).rounded()))%")
            } else if running {
                Text(L.s("מתחיל…")).font(.allo(14)).foregroundColor(Pal.muted)
            }
            if !over {
                OnitProgressBar(value: frac)
                    .accessibilityIdentifier("batch-progress")
                // "37% · About 3 minutes left", counted down also between the steps' own reports.
                SwiftUI.TimelineView(.periodic(from: .now, by: 1)) { _ in
                    Text(progressLine(r, frac))
                        .font(.allo(15, .semibold))
                        .monospacedDigit()
                        .accessibilityIdentifier("batch-eta")
                }
            }
            Text(L.s("תבנית") + ": " + r.templateName).font(.allo(13)).foregroundColor(Pal.muted)
            if running {
                Text(live?.state == .paused
                     ? L.s("העיבוד הושהה כי האפליקציה לא הייתה פתוחה. העיבוד ימשיך בחזרה לאפליקציה, והסרטון שנעצר יתחיל מחדש.")
                     : BatchText.keepOpen)
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
                HStack(spacing: 12) {
                    wideButton(L.s("בטל הכל"), color: Pal.danger, id: "batch-cancel") { confirmCancel = true }
                    wideButton(L.s("למסך הבית"), color: Pal.muted, id: "batch-home") { leave() }
                }
            } else if !over {
                Text(L.s("האפליקציה נסגרה באמצע. שום דבר מהסרטון שנעצר לא נשמר: הוא יתחיל מחדש."))
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
                Button(L.s("המשך עיבוד")) {
                    _ = runner.resume(batchID)
                }
                .buttonStyle(PrimaryButtonStyle())
                .accessibilityIdentifier("batch-resume")
            } else {
                Text(L.s("נשמרו גם כפרויקטים, בתיקייה אחת ברשימת הפרויקטים. \"בדיקה\" פותחת את הסרטון בעורך, לתיקון ולייצוא מחדש. כדאי לעבור על מה שמסומן."))
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
                HStack(spacing: 12) {
                    wideButton(L.s("סיום"), color: Pal.muted, id: "batch-done") { finish() }
                    wideButton(L.s("למסך הבית"), color: Pal.muted, id: "batch-home") { leave() }
                }
            }
        }
    }

    private func progressLine(_ r: BatchRecord, _ frac: Double) -> String {
        let percent = "\u{2066}\(Int((frac * 100).rounded()))%\u{2069}"
        guard let e = live, e.state == .running, let t = r.template else { return percent }
        let s = BatchRunner.settings(of: t)
        return percent + " · " + BatchMath.remainingText(e.remainingMs(BatchSpeeds.current(for: s)))
    }

    /// Android's outlined button, two in a row of equal width.
    private func wideButton(_ title: String, color: Color, id: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.allo(14, .semibold))
                .foregroundColor(color)
                .frame(maxWidth: .infinity, minHeight: 48)
                .overlay(Capsule().strokeBorder(color.opacity(0.6), lineWidth: 1))
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier(id)
    }

    // MARK: Rows

    private func statusText(_ i: BatchItem) -> String {
        switch i.status {
        case .waiting: return L.s("ממתין")
        case .importing: return L.s("קורא את הסרטון")
        case .working: return i.phase ?? L.s("מעבד")
        case .exporting: return L.s("מייצא")
        case .saved: return L.s("נשמר")
        case .failed: return L.s("נכשל")
        case .noFaces: return L.s("לא נמצאו פנים")
        case .skipped: return L.s("דולג")
        case .interrupted: return L.s("נעצר: יתחיל מחדש")
        }
    }

    private func color(_ i: BatchItem) -> Color {
        switch i.status {
        case .saved: return Pal.text
        case .failed, .interrupted: return Pal.danger
        case .noFaces: return Pal.amber
        default: return Pal.muted
        }
    }

    private func chip(_ text: String, flag: Bool) -> some View {
        Text(text)
            .font(.allo(12, .medium))
            .foregroundColor(flag ? Pal.danger : Pal.muted)
            .padding(.horizontal, 8)
            .padding(.vertical, 3)
            .background(flag ? Pal.danger.opacity(0.14) : Pal.surface3, in: Capsule())
    }

    private func row(_ i: BatchItem, _ r: BatchRecord) -> some View {
        let canCheck = i.projectID != nil && !running && store.project(i.projectID!) != nil
        let unsure = i.faceCheck && i.status != .skipped && i.status != .failed
        let fraction = live?.itemProgress ?? 0
        return VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 12) {
                ProjectThumb(url: i.projectID.map { store.thumbURL($0) },
                           faces: i.projectID.flatMap { store.project($0)?.edit.faces })
                    .frame(width: 64, height: 64)
                    .background(Pal.surface3)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                VStack(alignment: .leading, spacing: 3) {
                    Text(i.name).font(.allo(15, .semibold)).lineLimit(1)
                    if i.duration > 0 {
                        Text("\u{2066}" + ExportText.clock(i.duration) + "\u{2069}")
                            .font(.allo(13))
                            .monospacedDigit()
                            .foregroundColor(Pal.muted)
                    }
                    FlowChips {
                        chip(statusText(i), flag: color(i) == Pal.danger || i.status == .noFaces)
                            .accessibilityIdentifier("batch-status")
                        if unsure { chip(L.s("זיהוי לא בטוח"), flag: true).accessibilityIdentifier("batch-lowconf") }
                        if !i.notes.isEmpty { chip(L.s("שלב בתבנית לא הושלם"), flag: true) }
                    }
                }
                Spacer(minLength: 0)
                if running && !i.status.isFinished {
                    Button(L.s("דלג")) { live?.skip(i.id) }
                        .buttonStyle(OnitTextButtonStyle())
                        .accessibilityIdentifier("batch-skip")
                }
                if canCheck && i.status != .skipped {
                    Button {
                        onCheck(i.projectID!)
                    } label: {
                        if i.needsCheck {
                            Label(L.s("בדיקה"), onit: .edit)
                                .font(.allo(14, .semibold))
                                .foregroundColor(Pal.danger)
                                .padding(.horizontal, 12)
                                .frame(minHeight: 44)
                                .overlay(Capsule().strokeBorder(Pal.danger, lineWidth: 1))
                        } else {
                            Text(L.s("בדיקה"))
                                .font(.allo(14, .semibold))
                                .foregroundColor(Pal.primary)
                                .padding(.horizontal, 12)
                                .frame(minHeight: 44)
                        }
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("batch-check")
                }
            }
            if i.status.isBusy && running {
                HStack(spacing: 8) {
                    OnitProgressBar(value: fraction)
                    Text("\u{2066}\(Int((fraction * 100).rounded()))%\u{2069}")
                        .font(.allo(12, .medium))
                        .monospacedDigit()
                        .foregroundColor(Pal.muted)
                }
            }
            if unsure {
                Text(L.s("כדאי לבדוק את הפנים בעורך."))
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
            }
            ForEach(i.failures, id: \.self) { f in
                Text(f).font(.allo(12)).foregroundColor(Pal.danger)
            }
            if !i.failures.isEmpty {
                Text(L.s("הסרטון לא נשמר בגלריה: שלב שמגן על הפרטיות לא הסתיים."))
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
            }
            ForEach(i.notes, id: \.self) { n in
                Text(n).font(.allo(12)).foregroundColor(Pal.muted)
            }
            if let info = i.analysisInfo, i.status.isFinished {
                Text("\u{2066}" + L.s("זיהוי פנים") + ": " + info + "\u{2069}")
                    .font(.allo(11))
                    .foregroundColor(Pal.muted)
            }
            if i.status == .noFaces {
                Text(L.s("לא נמצאו פנים, ולא היה מה לשנות, אז לא נשמר עותק. אפשר לסמן ידנית בעורך."))
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Pal.surface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous)
            .strokeBorder(!running && i.needsCheck ? Pal.danger : Color.clear, lineWidth: 1))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("batch-row")
    }
}
