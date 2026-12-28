// The properties of what is selected (A/ui/EditorScreen.kt `PropertiesPanel`): a blur, a subtitle or a sound effect.
// A phone shows it in the sheet after "Properties" on the context bar; an iPad shows it in the side panel's place
// whenever something is selected.
import SwiftUI

struct EditorPropertiesPanel: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var faces: FacesSession
    let subject: EditorContextBar.Subject
    let close: EditorPanelClose
    /// With the keyboard up only the fields are left (Android's header goes).
    var header = true

    /// Whether the selected thing has properties (a cut stretch has none).
    static func has(_ subject: EditorContextBar.Subject?) -> Bool {
        switch subject {
        case .face, .cue, .sound: return true
        case .cut, .none: return false
        }
    }

    private var title: String {
        switch subject {
        case .sound(let id):
            let clip = model.edit.soundValue.sfx.first { $0.id == id }
            return "\u{266A} " + (clip.map { SoundLibrary.displayName($0.sound) } ?? "")
        case .cue: return L.s("כתובית")
        case .face(let id): return L.s("טשטוש #%d", BlurNumber.of(id))
        case .cut: return ""
        }
    }

    private var color: Color {
        switch subject {
        case .sound: return EditorGroup.sound.color
        case .cue: return EditorGroup.subs.color
        default: return EditorGroup.faces.color
        }
    }

    var body: some View {
        VStack(spacing: 4) {
            if header { headerRow }
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    switch subject {
                    case .face(let id): FaceProperties(model: model, faces: faces, id: id)
                    case .cue(let id): CueProperties(model: model, session: SubsSessions.shared.session(for: model.projectID), id: id)
                    case .sound(let id): SoundProperties(model: model, id: id)
                    case .cut: EmptyView()
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 16)
                .padding(.bottom, 12)
                // (A new selection starts with its own drafts.)
                .id(subject.key)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("properties")
    }

    private var headerRow: some View {
        HStack(spacing: 4) {
            Text(title)
                .font(.allo(16, .semibold, relativeTo: .headline))
                .foregroundColor(color)
                .lineLimit(2)
                .accessibilityAddTraits(.isHeader)
                .accessibilityIdentifier("properties-title")
                .frame(maxWidth: .infinity, alignment: .leading)
            switch close {
            case .done(let action):
                Button(action: action) {
                    Text(L.s("סיום"))
                        .font(.allo(14, .semibold))
                        .foregroundColor(Pal.text)
                        .padding(.horizontal, 12)
                        .frame(height: 44)
                        .background(Pal.surface2, in: PanelShape.corners)
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("panel-done")
            case .hide(let action):
                OnitCloseButton(label: L.s("סגור את הפאנל"), action: action)
                    .accessibilityIdentifier("panel-close")
            }
        }
        .padding(.leading, 16)
        .padding(.trailing, 4)
        .frame(minHeight: 48)
    }
}

private extension EditorContextBar.Subject {
    var key: String {
        switch self {
        case .cut: return "cut"
        case .sound(let id): return "sound-\(id)"
        case .cue(let id): return "cue-\(id)"
        case .face(let id): return "face-\(id)"
        }
    }
}

/// A time range, and how long it is.
private struct PropTimes: View {
    let range: String
    var seconds: Double? = nil

    var body: some View {
        HStack(spacing: 8) {
            Text(range)
                .font(.allo(16, .semibold, relativeTo: .headline))
                .monospacedDigit()
                .frame(maxWidth: .infinity, alignment: .leading)
            if let s = seconds {
                Text(L.s("%.1f שנ׳", s))
                    .font(.allo(14))
                    .monospacedDigit()
                    .foregroundColor(Pal.muted)
            }
        }
    }

    /// "0:01.0 – 0:03.5", left to right.
    static func span(_ a: Double, _ b: Double) -> String {
        "\u{2066}\(clockString(a))\u{2069} – \u{2066}\(clockString(b))\u{2069}"
    }
}

private struct PropCaption: View {
    let text: String
    var body: some View { Text(text).font(.allo(14, .semibold)) }
}

private struct FaceProperties: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var faces: FacesSession
    let id: Int

    private func time(_ frame: Int) -> Double {
        if let a = model.edit.faces.analysis, !a.times.isEmpty {
            return a.times[min(max(0, frame), a.times.count - 1)] - a.times[0]
        }
        return Double(frame) / max(1, model.fps)
    }

    var body: some View {
        if let t = model.tracks.first(where: { $0.id == id }) {
            let busy = faces.isFollowingTrack(id)
            let canFollow = !faces.isFollowing && !faces.isRunning
            let a = time(t.first), b = time(t.last) + 1 / max(1, model.fps)
            PropTimes(range: PropTimes.span(a, b), seconds: b - a)
            PanelPair {
                Button(L.s("התחלה כאן")) { model.startHere() }
                    .buttonStyle(PanelButtonStyle())
                    .accessibilityIdentifier("props-start")
                Button(L.s("סוף כאן")) { model.endHere() }
                    .buttonStyle(PanelButtonStyle())
                    .accessibilityIdentifier("props-end")
            }
            // A blur that is being followed is edited after the following ends (its boxes are about to be replaced).
            .disabled(busy)
            HStack(spacing: 10) {
                Text(L.s("גודל")).font(.allo(13)).foregroundColor(Pal.muted)
                GestureSlider(model: model, label: L.s("גודל"), value: Double(t.scale),
                              range: Double(TrackEdits.minScale)...Double(TrackEdits.maxScale)) { e, v in
                    var list = e.faces.tracks
                    if let i = list.firstIndex(where: { $0.id == id }) {
                        list[i].scale = min(TrackEdits.maxScale, max(TrackEdits.minScale, Float(v)))
                        list[i].edited = true
                        e.faces.setTracks(list)
                    }
                }
                .disabled(busy)
                Text(String(format: "×%.1f", t.scale))
                    .font(.allo(13))
                    .monospacedDigit()
                    .lineLimit(1)
                    .fixedSize()
                    .frame(minWidth: 40, alignment: .trailing)
                    .environment(\.layoutDirection, .leftToRight)
            }
            PropCaption(text: L.s("מעקב אחרי הפנים"))
            PanelPair {
                Button(L.s("עקוב אחורה")) { model.followSelected(direction: -1) }
                    .buttonStyle(PanelButtonStyle())
                    .accessibilityIdentifier("faces-follow-back")
                Button(L.s("עקוב קדימה")) { model.followSelected(direction: 1) }
                    .buttonStyle(PanelButtonStyle())
                    .accessibilityIdentifier("faces-follow-ahead")
            }
            .disabled(!canFollow)
            PanelPair {
                Button(L.s("פצל כאן")) {
                    model.player.pause()
                    if !model.splitHere() { model.notice = L.s("כדי לפצל, הזז את הסמן לתוך טווח הטשטוש") }
                }
                .buttonStyle(PanelButtonStyle())
                .disabled(busy)
                .accessibilityIdentifier("props-split")
                Button(L.s("מחק")) { model.deleteSelectedTrack() }
                    .buttonStyle(PanelButtonStyle(danger: true))
                    .accessibilityIdentifier("props-delete")
            }
        }
    }
}

private struct CueProperties: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SubsSession
    let id: Int

    var body: some View {
        let subs = model.edit.subsValue
        if let cue = subs.cues.first(where: { $0.id == id }) {
            let d = SubsDerived.of(subs, cutRanges: model.edit.cutRanges)
            if subs.style.maskBleeped && d.warned.contains(cue.id) {
                Text(L.s("מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותה: תקן את הטקסט, או צפצף את המילה שוב."))
                    .font(.allo(13))
                    .foregroundColor(Pal.primary)
            }
            CueTextField(model: model, session: session, cue: cue)
            if cue.tr != nil {
                SubsTranslateField(model: model, session: session, cue: cue)
            }
            HStack(spacing: 8) {
                PropCaption(text: L.s("דובר"))
                SubsLineSpeakDot(model: model, session: session, cue: cue)
            }
            PropTimes(range: PropTimes.span(cue.start, cue.end), seconds: cue.end - cue.start)
            PanelPair {
                Button(L.s("התחלה כאן")) { edgeHere(start: true) }
                    .buttonStyle(PanelButtonStyle())
                Button(L.s("סוף כאן")) { edgeHere(start: false) }
                    .buttonStyle(PanelButtonStyle())
            }
            PanelPair {
                Button(L.s("פצל כאן")) {
                    PendingTextEdits.shared.flush()
                    model.player.pause()
                    let t = model.sourceTime, cuts = model.edit.cutRanges, cueID = id
                    if session.tryApply(model, L.s("פצל כאן"), { SubsOps.splitAtTime(&$0, cue: cueID, time: t, cutRanges: cuts) }) {
                        model.selection = nil
                    } else {
                        model.notice = L.s("אי אפשר לפצל כאן: הכתובית קצרה מדי, יש בה מילה אחת, או שמילה מוסתרת לא תישאר מוסתרת")
                    }
                }
                .buttonStyle(PanelButtonStyle())
                Button(L.s("מזג")) {
                    PendingTextEdits.shared.flush()
                    let cueID = id
                    session.tryApply(model, L.s("חבר עם הבאה")) { SubsOps.mergeNext(&$0, cue: cueID) }
                }
                .buttonStyle(PanelButtonStyle())
                Button(L.s("מחק")) {
                    let cueID = id
                    session.openCueID = nil
                    session.apply(model, L.s("מחק")) { SubsOps.deleteCue(&$0, cue: cueID) }
                    model.selection = nil
                }
                .buttonStyle(PanelButtonStyle(danger: true))
            }
        }
    }

    /// The selected subtitle now starts (or ends) at the playhead.
    private func edgeHere(start: Bool) {
        PendingTextEdits.shared.flush()
        let t = model.sourceTime, duration = model.sourceDuration, cueID = id
        session.apply(model, L.s("שנה זמן כתובית")) { SubsOps.retime(&$0, cue: cueID, start: start, to: t, duration: duration) }
    }
}

/// The line's text: written into the edit when the field is left (one undo step).
private struct CueTextField: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SubsSession
    let cue: SubsCue
    @State private var draft: CueDraft
    @State private var field = UUID()
    @FocusState private var focus: Bool

    init(model: EditorModel, session: SubsSession, cue: SubsCue) {
        self.model = model
        self.session = session
        self.cue = cue
        _draft = State(initialValue: CueDraft(cue.text))
    }

    private var stored: String? { model.edit.subsValue.cues.first { $0.id == cue.id }?.text }

    private func commit() {
        guard let now = stored, let text = draft.take(stored: now) else { return }
        let id = cue.id
        PendingTextEdits.shared.write { session.apply(model, L.s("טקסט השורה")) { SubsOps.setText(&$0, cue: id, text: text) } }
        if let after = stored { draft.follow(after) }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(L.s("טקסט")).font(.allo(13)).foregroundColor(Pal.muted)
            TextEditor(text: $draft.text)
                .frame(minHeight: 72)
                .scrollContentBackground(.hidden)
                .focused($focus)
                .onitField(focused: focus)
                .accessibilityLabel(L.s("טקסט"))
                .accessibilityIdentifier("props-cue-text")
                .onChange(of: focus) { _, now in if !now { commit() } }
                .followsStoredText(stored, $draft)
                .onAppear { PendingTextEdits.shared.register(field) { commit() } }
                .onDisappear {
                    commit()
                    PendingTextEdits.shared.remove(field)
                }
        }
    }
}

private struct SoundProperties: View {
    @ObservedObject var model: EditorModel
    let id: Int

    var body: some View {
        if let clip = model.edit.soundValue.sfx.first(where: { $0.id == id }) {
            PropTimes(range: L.s("מתחיל ב-%@", "\u{2066}\(clockString(clip.at))\u{2069}"))
            SoundGainSlider(session: model.sound, clip: clip)
            PanelPair {
                Button(L.s("השמע")) {
                    model.player.pause()
                    SoundLibrary.preview(clip.sound)
                }
                .buttonStyle(PanelButtonStyle())
                Button(L.s("העבר לכאן")) { model.sound.moveHere(id) }
                    .buttonStyle(PanelButtonStyle())
                Button(L.s("מחק")) { model.sound.remove(id) }
                    .buttonStyle(PanelButtonStyle(danger: true))
            }
        }
    }
}
