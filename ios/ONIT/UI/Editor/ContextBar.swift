// The bar under the timeline for what is selected (A/ui/ContextBar.kt): a blur, a subtitle, a sound effect, or a
// cut the user tapped. Its name in its group's colour, what can be done with it, and a close (a cut: a check mark).
import SwiftUI

struct EditorContextBar: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var faces: FacesSession
    /// Opens the sheet's panel (the group and tab are already set).
    var openPanel: () -> Void = {}
    /// "Properties": the phone's sheet shows the selected thing's properties (an iPad's side panel already does).
    var openProperties: () -> Void = {}

    enum Subject: Equatable {
        case cut(TimeSpan)
        case sound(Int)
        case cue(Int)
        case face(Int)
    }

    /// What the bar is about: the selection, if the thing it names still exists.
    static func subject(edit: EditModel, selection: EditorSelection?) -> Subject? {
        guard let s = selection else { return nil }
        if s.lane == CutFeature.laneID {
            return edit.cutRanges.first { CutFeature.itemID($0) == s.id }.map { Subject.cut($0) }
        }
        guard let id = Int(s.id) else { return nil }
        if s.lane == SoundSession.laneID { return edit.soundValue.sfx.contains { $0.id == id } ? .sound(id) : nil }
        if s.lane == SubsLane.laneID { return (edit.subs?.cues.contains { $0.id == id } ?? false) ? .cue(id) : nil }
        if s.lane == EditorModel.facesLane {
            return edit.faces.blurActive && edit.faces.tracks.contains { $0.id == id } ? .face(id) : nil
        }
        return nil
    }

    private struct Action: Identifiable {
        var id: String
        var title: String
        var glyph: OnitGlyph
        var enabled = true
        var danger = false
        var run: () -> Void
    }

    var body: some View {
        if let subject = EditorContextBar.subject(edit: model.edit, selection: model.selection) {
            bar(subject)
        }
    }

    private func bar(_ subject: Subject) -> some View {
        let isCut: Bool
        let name: String
        let color: Color
        switch subject {
        case .cut: (isCut, name, color) = (true, L.s("קטע חתוך"), EditorGroup.edit.color)
        case .sound: (isCut, name, color) = (false, L.s("צליל"), EditorGroup.sound.color)
        case .cue: (isCut, name, color) = (false, L.s("כתובית"), EditorGroup.subs.color)
        case .face: (isCut, name, color) = (false, L.s("פנים"), EditorGroup.faces.color)
        }
        return HStack(spacing: 4) {
            Text(name)
                .font(.allo(13, .semibold))
                .foregroundColor(color)
                .lineLimit(1)
                .padding(.leading, 8)
            row(actions(subject), isCut: isCut)
            Button {
                model.selection = nil
            } label: {
                OnitIcon(isCut ? .check : .close, size: 24)
                    .frame(width: 44, height: 44)
            }
            .accessibilityLabel(isCut ? L.s("סיום") : L.s("סגור"))
            .accessibilityIdentifier(isCut ? "cut-bar-close" : "context-close")
        }
        .frame(minHeight: 56)
        .background(Pal.surface2, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(Pal.outlineSoft, lineWidth: 1))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(isCut ? "cut-bar" : "context-bar")
    }

    /// The actions share the room evenly while they all fit; when they don't, the last one seen is cut about half way,
    /// so it shows there is more, and the end fades.
    private func row(_ list: [Action], isCut: Bool) -> some View {
        GeometryReader { geo in
            let slot = EditorContextBar.slot(room: geo.size.width, count: list.count)
            let more = CGFloat(list.count) * slot > geo.size.width + 0.5
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 0) {
                    ForEach(list) { a in
                        Button(action: a.run) {
                            VStack(spacing: 2) {
                                OnitIcon(a.glyph, size: 20)
                                Text(a.title).font(.allo(13)).lineLimit(1).minimumScaleFactor(0.8)
                            }
                            .foregroundColor(a.danger ? Pal.danger : Pal.text)
                            .padding(.horizontal, 4)
                            .frame(width: slot)
                            .frame(minHeight: 56)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .disabled(!a.enabled)
                        .opacity(a.enabled ? 1 : 0.38)
                        .accessibilityIdentifier(isCut ? "cut-\(a.id)" : "context-\(a.id)")
                    }
                }
                .scrollTargetLayout()
            }
            .scrollTargetBehavior(.viewAligned)
            .mask {
                HStack(spacing: 0) {
                    Color.black
                    LinearGradient(colors: [.black, more ? .clear : .black], startPoint: .leading, endPoint: .trailing)
                        .frame(width: 16)
                }
            }
        }
        .frame(height: 56)
    }

    /// One action's width in a row of `room` with `count` of them, none narrower than `base` (A/ui/ContextBar.kt
    /// `contextSlot`).
    static func slot(room: CGFloat, count: Int, base: CGFloat = 72) -> CGFloat {
        if count <= 0 { return room }
        if CGFloat(count) * base <= room { return room / CGFloat(count) }
        let peek: CGFloat = 0.55
        let whole = max(1, (room / base - peek).rounded(.down))
        return room / (whole + peek)
    }

    private func show(_ group: EditorGroup, _ tab: EditorTab? = nil) {
        model.player.pause()
        model.open(group)
        if let t = tab { model.setTab(t, for: group) }
        openPanel()
    }

    private func properties() {
        model.player.pause()
        openProperties()
    }

    private func actions(_ subject: Subject) -> [Action] {
        switch subject {
        case .cut(let cut):
            return [Action(id: "restore", title: L.s("החזר"), glyph: .undo) {
                model.mutate(L.s("החזר")) { CutOps.restore(&$0, cut) }
                model.selection = nil
            }]
        case .sound(let id):
            return [
                Action(id: "properties", title: L.s("מאפיינים"), glyph: .tune) { properties() },
                Action(id: "play", title: L.s("השמע"), glyph: .playArrow) {
                    guard let c = model.edit.soundValue.sfx.first(where: { $0.id == id }) else { return }
                    model.player.pause()
                    SoundLibrary.preview(c.sound)
                },
                Action(id: "move", title: L.s("העבר לכאן"), glyph: .moveHere) { model.sound.moveHere(id) },
                Action(id: "delete", title: L.s("מחק"), glyph: .delete, danger: true) { model.sound.remove(id) },
            ]
        case .cue(let id):
            let session = SubsSessions.shared.session(for: model.projectID)
            return [
                Action(id: "properties", title: L.s("מאפיינים"), glyph: .tune) { properties() },
                Action(id: "edit", title: L.s("ערוך טקסט"), glyph: .edit) {
                    PendingTextEdits.shared.flush()
                    session.touch(model)
                    session.openCueID = id
                    session.editorCueID = id   // the dialog (Features/Subs/SubsCueDialog.swift)
                },
                Action(id: "split", title: L.s("פצל כאן"), glyph: .cut) {
                    PendingTextEdits.shared.flush()
                    model.player.pause()
                    let t = model.sourceTime, cuts = model.edit.cutRanges
                    if session.tryApply(model, L.s("פצל כאן"), { SubsOps.splitAtTime(&$0, cue: id, time: t, cutRanges: cuts) }) {
                        model.selection = nil
                    } else {
                        model.notice = L.s("אי אפשר לפצל כאן: הכתובית קצרה מדי, יש בה מילה אחת, או שמילה מוסתרת לא תישאר מוסתרת")
                    }
                },
                Action(id: "merge", title: L.s("מזג"), glyph: .mergeDown) {
                    PendingTextEdits.shared.flush()
                    session.tryApply(model, L.s("חבר עם הבאה")) { SubsOps.mergeNext(&$0, cue: id) }
                },
                Action(id: "delete", title: L.s("מחק"), glyph: .delete, danger: true) {
                    session.openCueID = nil
                    session.apply(model, L.s("מחק")) { SubsOps.deleteCue(&$0, cue: id) }
                    model.selection = nil
                },
            ]
        case .face(let id):
            let busy = faces.isFollowingTrack(id)
            let canFollow = !faces.isFollowing && !faces.isRunning
            return [
                Action(id: "properties", title: L.s("מאפיינים"), glyph: .tune) { properties() },
                Action(id: "split", title: L.s("פצל"), glyph: .cut, enabled: !busy) {
                    model.player.pause()
                    if !model.splitHere() { model.notice = L.s("כדי לפצל, הזז את הסמן לתוך טווח הטשטוש") }
                },
                Action(id: "follow-ahead", title: L.s("עקוב קדימה"), glyph: .trackForward, enabled: canFollow) {
                    model.followSelected(direction: 1)
                },
                Action(id: "follow-back", title: L.s("עקוב אחורה"), glyph: .trackBack, enabled: canFollow) {
                    model.followSelected(direction: -1)
                },
                Action(id: "delete", title: L.s("מחק"), glyph: .delete, danger: true) { model.deleteSelectedTrack() },
            ]
        }
    }
}
