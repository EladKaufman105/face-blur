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
                        ForEach(r.items) { it in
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
        // A running batch goes on (the banner is on the home screen). A finished one is let go.
        if !running { runner.close() }
        runner.screen = nil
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
        let frac = r.items.isEmpty ? 0 : (Double(r.doneCount) + (live?.stepProgress ?? 0) * (running ? 1 : 0)) / Double(r.items.count)
        let failed = r.items.filter { $0.status == .failed || $0.status == .interrupted }.count
        return PanelCard {
            Text(title(r)).font(.allo(17, .bold)).accessibilityIdentifier("batch-title")
            Text(L.s("תבנית") + ": " + r.templateName).font(.allo(13)).foregroundColor(Pal.muted)
            if running || r.hasUnfinished {
                OnitProgressBar(value: frac)
                    .accessibilityIdentifier("batch-progress")
            }
            Text(L.s("נשמרו %d מתוך %d", r.savedCount, r.items.count)
                 + (failed > 0 ? " · " + L.s("%d נכשלו", failed) : "")
                 + (r.checkCount > 0 ? " · " + L.s("%d לבדיקה", r.checkCount) : ""))
                .font(.allo(13, .medium))
                .accessibilityIdentifier("batch-summary")
            if running {
                Text(live?.state == .paused
                     ? L.s("העיבוד הושהה כי האפליקציה לא הייתה פתוחה. העיבוד ימשיך בחזרה לאפליקציה, והסרטון שנעצר יתחיל מחדש.")
                     : BatchText.keepOpen)
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
                HStack {
                    Button(L.s("בטל הכל")) { confirmCancel = true }
                        .buttonStyle(SoftButtonStyle())
                        .accessibilityIdentifier("batch-cancel")
                    Button(L.s("חזרה")) { leave() }
                        .buttonStyle(SoftButtonStyle())
                }
            } else if r.hasUnfinished && !r.cancelled {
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
                Button(L.s("חזרה לדף הבית")) { leave() }
                    .buttonStyle(PrimaryButtonStyle())
                    .accessibilityIdentifier("batch-home")
            }
        }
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

    private func row(_ i: BatchItem, _ r: BatchRecord) -> some View {
        let canCheck = i.projectID != nil && !running && store.project(i.projectID!) != nil
        return VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 10) {
                ProjectThumb(url: i.projectID.map { store.thumbURL($0) },
                           faces: i.projectID.flatMap { store.project($0)?.edit.faces })
                    .frame(width: 56, height: 42)
                    .background(Pal.surface3)
                    .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                VStack(alignment: .leading, spacing: 2) {
                    Text(i.name).font(.allo(14, .semibold)).lineLimit(1)
                    Text(statusText(i) + (i.status.isBusy && running ? " · \(Int(((live?.stepProgress ?? 0) * 100).rounded()))%" : ""))
                        .font(.allo(12, .medium))
                        .foregroundColor(color(i))
                        .accessibilityIdentifier("batch-status")
                }
                Spacer(minLength: 0)
                if running && !i.status.isFinished {
                    Button(L.s("דלג")) { live?.skip(i.id) }
                        .font(.allo(13))
                        .accessibilityIdentifier("batch-skip")
                }
                if canCheck && i.status != .skipped {
                    Button(L.s("בדיקה")) { onCheck(i.projectID!) }
                        .buttonStyle(SoftButtonStyle(selected: i.needsCheck))
                        .accessibilityIdentifier("batch-check")
                }
            }
            if i.faceCheck && i.status != .skipped && i.status != .failed {
                Text(L.s("זיהוי לא בטוח") + ": " + L.s("כדאי לבדוק את הפנים בעורך."))
                    .font(.allo(12))
                    .foregroundColor(Pal.primary)
                    .accessibilityIdentifier("batch-lowconf")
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
                Text(L.s("שלב בתבנית לא הושלם") + ": " + n).font(.allo(12)).foregroundColor(Pal.primary)
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Pal.surface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("batch-row")
    }
}
