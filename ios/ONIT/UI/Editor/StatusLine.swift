// The status strip's lasting line: whether the faces in the video are blurred (Android StatusStrip.kt `StatusLine`,
// edit/BlurStatus.kt `blurStatusOf`). Where an alert already says the same thing (with its actions), the line leaves it
// to the alert. "Protected" and the notices with a close button can be swiped away sideways or closed with their X;
// nothing that says a face is not blurred ever can.
import SwiftUI

struct FaceStatus: Equatable {
    enum Kind: Equatable { case off, ok, check, blocked }
    enum Action: Equatable {
        case detect, enableAll, addBlur, openFaces, nextHole, closeOk
        /// The notice on screen is closed: the hole keys it was about (empty: the lighter detection's line).
        case closeCheck(shown: [Int])
    }

    var kind: Kind
    var text: String
    var actionTitle: String? = nil
    var action: Action? = nil
    /// A notice the person can close. What says faces are not blurred never is.
    var closable = false
    /// Which suspected holes a notice is about (their keys): a notice about other places is another notice.
    var places: [Int] = []
    /// Nothing takes the line's place once it is closed ("protected" was thrown away already), so its room closes too.
    var folds = false

    /// What throwing the line away does (its X does the same). nil: it can't be thrown.
    var away: Action? {
        if kind == .ok { return .closeOk }
        if kind == .check && closable { return .closeCheck(shown: places) }
        return nil
    }

    /// Names what the line says now, while it can be thrown: a change of it ends a drag or a slide under way.
    var awayKey: String? {
        guard away != nil else { return nil }
        return kind == .ok ? "ok" : "check \(action == .nextHole ? "holes" : "partial") \(places)"
    }

    /// nil: no line (a detection is running, the detection's notices already say what there is to check, or "protected"
    /// was thrown away). `holes`: the places where a face may have gone unblurred, not gone to or closed yet; `places`:
    /// their hole keys.
    static func of(_ f: FacesEdit, running: Bool, failed: Bool, tasks: Bool, holes: Int = 0, places: [Int] = []) -> FaceStatus? {
        if running { return nil }
        guard var status = state(f, failed: failed, holes: holes, places: places) else { return nil }
        status.folds = status.kind == .ok || f.notices.okDone
        // "Off" and "protected" make way for a task.
        if tasks && (status.kind == .off || status.kind == .ok) { return nil }
        if status.kind == .ok && f.notices.okDone { return nil }
        // A fast or selfie detection has its own alert: the line's "go over the faces" is left out (also once either was
        // closed, so no "protected" stands in its place). Faces left showing and suspected holes are always on the line.
        if let a = f.analysis, a.ranFast || a.ranSelfie, f.blurOn, f.enabledCount > 0, holes == 0 {
            let (blurred, people) = FacesFeature.blurredPeople(f.tracks)
            if blurred >= people { return nil }
        }
        return status
    }

    private static func state(_ f: FacesEdit, failed: Bool, holes: Int, places: [Int]) -> FaceStatus? {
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
        // The holes first: blurs turned off are the person's own choice, a hole is not.
        if holes > 0 {
            let text = holes == 1 ? L.s("לבדיקה: ייתכן שפנים לא טושטשו במקום אחד")
                : L.s("לבדיקה: ייתכן שפנים לא טושטשו ב-%d מקומות", holes)
            return FaceStatus(kind: .check, text: text, actionTitle: L.s("בדוק"), action: .nextHole, closable: true,
                              places: places)
        }
        let (blurred, people) = FacesFeature.blurredPeople(f.tracks)
        if blurred < people {
            return FaceStatus(kind: .check, text: L.s("לבדיקה: %d מתוך %d פנים מטושטשות", blurred, people),
                              actionTitle: L.s("בדוק"), action: .openFaces)
        }
        if !f.notices.checkDone && f.analysis?.needsFaceCheck == true {
            return FaceStatus(kind: .check, text: L.s("לבדיקה: הזיהוי חלקי, כדאי לעבור על הפנים"),
                              actionTitle: L.s("בדוק"), action: .openFaces, closable: true)
        }
        return FaceStatus(kind: .ok, text: L.s("מוגן: %d מתוך %d פנים מטושטשות", blurred, people))
    }
}

/// The status line thrown away sideways, either way: it follows the finger and fades; far enough or flung it goes, else it
/// springs back. Up and down, and a tap, are never its. (The rules of Android StatusStrip.kt `swipeAway`.)
struct StatusSwipe: Equatable {
    /// How far of its width the line has to go before letting go sends it away, or a fling this fast (points a second).
    static let farX: CGFloat = 0.35
    static let fling: CGFloat = 400

    /// What the line said when the finger (or the X) took it. Empty: this touch can't throw it.
    var key: String? = nil
    var x: CGFloat = 0
    /// Let go (or closed with the X): on its way out.
    var leaving = false

    static func leaves(x: CGFloat, velocity: CGFloat, width: CGFloat) -> Bool {
        if x == 0 { return false }
        let onward = velocity * (x > 0 ? 1 : -1)
        return onward > fling || (abs(x) > width * farX && onward > -fling)
    }

    /// The finger is `dx`, `dy` from where it started; `now`: what the line says (nil: it can't be thrown).
    mutating func drag(dx: CGFloat, dy: CGFloat, key now: String?) {
        if leaving { return }
        if key == nil { key = abs(dy) > abs(dx) ? "" : (now ?? "") }
        if key == now { x = dx } else { changed(to: now) }
    }

    /// The finger is lifted.
    mutating func release(velocity: CGFloat, width: CGFloat, key now: String?) {
        if leaving { return }
        if now != nil && key == now && StatusSwipe.leaves(x: x, velocity: velocity, width: width) { leaving = true }
        else { self = StatusSwipe() }
    }

    /// The line says something else now: what was under way neither moves it nor closes it.
    mutating func changed(to now: String?) {
        if key == nil || key == now { return }
        key = ""
        x = 0
        leaving = false
    }

    func offset(for now: String?) -> CGFloat { return now != nil && key == now ? x : 0 }
}

struct FaceStatusLine: View {
    let status: FaceStatus
    let run: (FaceStatus.Action) -> Void

    @Environment(\.layoutDirection) private var direction
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var swipe = StatusSwipe()
    @State private var width: CGFloat = 1
    /// The room of a thrown-away line closes, where nothing takes its place.
    @State private var folded = false
    @GestureState private var touching = false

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

    private struct Leave: Equatable {
        var key: String?
        var leaving: Bool
    }

    var body: some View {
        let key = status.awayKey
        let x = swipe.offset(for: key)
        return line
            // (`offset` is mirrored right to left, the finger is not.)
            .offset(x: direction == .rightToLeft ? -x : x)
            .opacity(Double(1 - min(1, abs(x) / max(1, width))))
            .background(GeometryReader { g in
                Color.clear
                    .onAppear { width = g.size.width }
                    .onChange(of: g.size.width) { _, w in width = w }
            })
            .frame(height: folded ? 0 : nil, alignment: .top)
            .clipped()
            .highPriorityGesture(
                DragGesture(minimumDistance: 10, coordinateSpace: .global)
                    .updating($touching) { _, on, _ in on = true }
                    .onChanged { v in swipe.drag(dx: v.translation.width, dy: v.translation.height, key: key) }
                    .onEnded { v in
                        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.15)) {
                            swipe.release(velocity: v.velocity.width, width: width, key: key)
                        }
                    }
            )
            // (A touch the system took over ends with no `onEnded`.)
            .onChange(of: touching) { _, on in
                if !on && !swipe.leaving { swipe = StatusSwipe() }
            }
            .onChange(of: key) { _, now in
                folded = false
                if swipe.leaving { swipe = StatusSwipe() } else { swipe.changed(to: now) }
            }
            .task(id: Leave(key: key, leaving: swipe.leaving)) { await leave(key) }
    }

    /// Once let go (or "protected" closed by its X): slides out, folds, and only then is remembered. Cancelled, and so
    /// nothing is hidden, when the line comes to say something else meanwhile.
    @MainActor private func leave(_ key: String?) async {
        guard swipe.leaving, swipe.key == key, let away = status.away else { return }
        if !reduceMotion {
            if swipe.x != 0 {
                withAnimation(.easeOut(duration: 0.2)) { swipe.x = swipe.x > 0 ? width : -width }
                try? await Task.sleep(nanoseconds: 200_000_000)
                if Task.isCancelled { return }
            }
            if status.folds {
                withAnimation(.easeOut(duration: 0.15)) { folded = true }
                try? await Task.sleep(nanoseconds: 150_000_000)
                if Task.isCancelled { return }
            }
        }
        run(away)
        swipe = StatusSwipe()
        folded = false
    }

    private var line: some View {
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
            if let away = status.away {
                // (On a notice the button acts at once; "protected" folds its room first.)
                Button {
                    if away == .closeOk { swipe = StatusSwipe(key: status.awayKey, leaving: true) } else { run(away) }
                } label: {
                    OnitIcon(.close, size: 20)
                        .foregroundColor(Pal.muted)
                        .frame(width: 44, height: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(L.s("סגור"))
                .accessibilityIdentifier("face-status-close")
            }
        }
        .padding(.leading, 12)
        .padding(.trailing, 4)
        .frame(minHeight: 48)
        .padding(.vertical, 0)
        .background(Pal.surface2, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous)
            .strokeBorder(status.kind == .check || status.kind == .blocked ? tint : Color.clear, lineWidth: 1))
        .contentShape(Rectangle())
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("face-status")
    }
}
