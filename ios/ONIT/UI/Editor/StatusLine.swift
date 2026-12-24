// The status strip's lasting line: whether the faces in the video are blurred (Android StatusStrip.kt `StatusLine`,
// EditorScreen.kt `blurStatusOf`). The alert strip stays as it was: where an alert already says the same thing (with
// its actions), the line leaves it to the alert.
import SwiftUI

struct FaceStatus: Equatable {
    enum Kind: Equatable { case off, ok, check, blocked }
    enum Action: Equatable { case detect, enableAll, addBlur, openFaces }

    var kind: Kind
    var text: String
    var actionTitle: String? = nil
    var action: Action? = nil

    /// nil: no line (a detection is running, or the detection's notices already say what there is to check).
    static func of(_ f: FacesEdit, running: Bool, failed: Bool, tasks: Bool) -> FaceStatus? {
        if running { return nil }
        guard let status = state(f, failed: failed) else { return nil }
        if tasks && (status.kind == .off || status.kind == .ok) { return nil }
        if let a = f.analysis, a.ranFast || a.ranSelfie, a.needsFaceCheck, f.blurOn, f.enabledCount > 0 {
            let (blurred, people) = FacesFeature.blurredPeople(f.tracks)
            if blurred >= people { return nil }
        }
        return status
    }

    private static func state(_ f: FacesEdit, failed: Bool) -> FaceStatus? {
        let blurs = f.tracks.count
        let searched = f.analysis != nil
        if !searched && (failed || f.blurOn) {
            let text = blurs > 0 ? L.s("הזיהוי לא הסתיים: רק הטשטושים שהוספת פעילים")
                : failed ? L.s("הפנים לא מטושטשות: זיהוי הפנים נכשל")
                : L.s("הזיהוי לא הסתיים: הפנים לא מטושטשות")
            return FaceStatus(kind: .blocked, text: text,
                              actionTitle: failed && blurs == 0 ? L.s("נסה שוב") : L.s("זהה פנים מחדש"), action: .detect)
        }
        if !f.blurOn {
            return FaceStatus(kind: .off, text: L.s("טשטוש כבוי"), actionTitle: L.s("הפעל"), action: .detect)
        }
        if f.enabledCount == 0 {
            if blurs == 0 {
                return FaceStatus(kind: .blocked, text: L.s("לא נמצאו פנים. אם יש פנים בסרטון, הוסף טשטוש ידנית."),
                                  actionTitle: L.s("הוסף טשטוש"), action: .addBlur)
            }
            return FaceStatus(kind: .blocked, text: L.s("אין טשטוש פעיל: הפנים בסרטון לא יטושטשו."),
                              actionTitle: L.s("הפעל הכל"), action: .enableAll)
        }
        let (blurred, people) = FacesFeature.blurredPeople(f.tracks)
        if blurred < people {
            return FaceStatus(kind: .check, text: L.s("לבדיקה: %d מתוך %d פנים מטושטשות", blurred, people),
                              actionTitle: L.s("בדוק"), action: .openFaces)
        }
        if f.analysis?.needsFaceCheck == true {
            return FaceStatus(kind: .check, text: L.s("לבדיקה: הזיהוי חלקי, כדאי לעבור על הפנים"),
                              actionTitle: L.s("בדוק"), action: .openFaces)
        }
        return FaceStatus(kind: .ok, text: L.s("מוגן: %d מתוך %d פנים מטושטשות", blurred, people))
    }
}

struct FaceStatusLine: View {
    let status: FaceStatus
    let run: (FaceStatus.Action) -> Void

    private var glyph: OnitGlyph {
        switch status.kind {
        case .off: return .facesLine
        case .ok: return .shieldLine
        case .check: return .warnLine
        case .blocked: return .shieldAlertLine
        }
    }

    private var tint: Color {
        switch status.kind {
        case .off: return Pal.muted
        case .ok: return EditorGroup.faces.color
        case .check: return Pal.amber
        case .blocked: return Pal.danger
        }
    }

    var body: some View {
        HStack(spacing: 8) {
            OnitIcon(glyph, size: 20)
                .foregroundColor(tint)
            Text(status.text)
                .font(.allo(14, .semibold))
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityIdentifier("face-status-text")
            if let title = status.actionTitle, let action = status.action {
                Button { run(action) } label: {
                    Text(title)
                        .font(.allo(14, .bold))
                        .underline()
                        .padding(.horizontal, 8)
                        .frame(minHeight: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(status.kind == .off ? L.s("הפעל טשטוש פנים") : title)
                .accessibilityIdentifier("face-status-action")
            }
        }
        .padding(.leading, 12)
        .padding(.trailing, 4)
        .frame(minHeight: 48)
        .padding(.vertical, 0)
        .background(Pal.surface2, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous)
            .strokeBorder(status.kind == .check || status.kind == .blocked ? tint : Color.clear, lineWidth: 1))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("face-status")
    }
}
