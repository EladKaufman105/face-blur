// The bar under the timeline for what is selected (A/ui/ContextBar.kt): a blur, a subtitle, a sound effect, or a
// cut the user tapped. Its name in its group's colour, what can be done with it, and a close (a cut: a check mark).
import SwiftUI

struct EditorContextBar: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var faces: FacesSession
    /// Opens the sheet's panel (the group and tab are already set).
    var openPanel: () -> Void = {}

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
        var symbol: String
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
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 2) {
                    ForEach(actions(subject)) { a in
                        Button(action: a.run) {
                            VStack(spacing: 2) {
                                Image(systemName: a.symbol).font(.system(size: 17))
                                Text(a.title).font(.allo(13)).lineLimit(1)
                            }
                            .foregroundColor(a.danger ? Pal.danger : Pal.text)
                            .padding(.horizontal, 6)
                            .frame(minWidth: 64, minHeight: 52)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .disabled(!a.enabled)
                        .opacity(a.enabled ? 1 : 0.38)
                        .accessibilityIdentifier(isCut ? "cut-\(a.id)" : "context-\(a.id)")
                    }
                }
            }
            Button {
                model.selection = nil
            } label: {
                Image(systemName: isCut ? "checkmark" : "xmark")
                    .font(.system(size: 16, weight: .semibold))
                    .frame(width: 44, height: 44)
            }
            .accessibilityLabel(isCut ? L.s("סיום") : L.s("סגור"))
            .accessibilityIdentifier(isCut ? "cut-bar-close" : "context-close")
        }
        .background(Pal.surface2, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(Pal.outlineSoft, lineWidth: 1))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(isCut ? "cut-bar" : "context-bar")
    }

    private func show(_ group: EditorGroup, _ tab: EditorTab? = nil) {
        model.player.pause()
        model.open(group)
        if let t = tab { model.setTab(t, for: group) }
        openPanel()
    }

    private func actions(_ subject: Subject) -> [Action] {
        switch subject {
        case .cut(let cut):
            return [Action(id: "restore", title: L.s("החזר"), symbol: "arrow.uturn.backward") {
                model.mutate(L.s("החזר")) { CutOps.restore(&$0, cut) }
                model.selection = nil
            }]
        case .sound(let id):
            return [
                Action(id: "properties", title: L.s("מאפיינים"), symbol: "slider.horizontal.3") { show(.sound, .sfx) },
                Action(id: "play", title: L.s("השמע"), symbol: "play.fill") {
                    guard let c = model.edit.soundValue.sfx.first(where: { $0.id == id }) else { return }
                    model.player.pause()
                    SoundLibrary.preview(c.sound)
                },
                Action(id: "move", title: L.s("העבר לכאן"), symbol: "arrow.down.to.line") { model.sound.moveHere(id) },
                Action(id: "delete", title: L.s("מחק"), symbol: "trash", danger: true) { model.sound.remove(id) },
            ]
        case .cue(let id):
            let session = SubsSessions.shared.session(for: model.projectID)
            return [
                Action(id: "edit", title: L.s("ערוך טקסט"), symbol: "pencil") {
                    session.touch(model)
                    session.openCueID = id
                    show(.subs, .list)
                },
                Action(id: "split", title: L.s("פצל כאן"), symbol: "scissors") {
                    model.player.pause()
                    let t = model.sourceTime, cuts = model.edit.cutRanges
                    if session.tryApply(model, L.s("פצל כאן"), { SubsOps.splitAtTime(&$0, cue: id, time: t, cutRanges: cuts) }) {
                        model.selection = nil
                    } else {
                        model.notice = L.s("אי אפשר לפצל כאן: הכתובית קצרה מדי, יש בה מילה אחת, או שמילה מוסתרת לא תישאר מוסתרת")
                    }
                },
                Action(id: "merge", title: L.s("מזג"), symbol: "arrow.triangle.merge") {
                    session.tryApply(model, L.s("חבר עם הבאה")) { SubsOps.mergeNext(&$0, cue: id) }
                },
                Action(id: "delete", title: L.s("מחק"), symbol: "trash", danger: true) {
                    session.openCueID = nil
                    session.apply(model, L.s("מחק")) { SubsOps.deleteCue(&$0, cue: id) }
                    model.selection = nil
                },
            ]
        case .face(let id):
            let busy = faces.isFollowingTrack(id)
            let canFollow = !faces.isFollowing && !faces.isRunning
            return [
                Action(id: "properties", title: L.s("מאפיינים"), symbol: "slider.horizontal.3") { show(.faces) },
                Action(id: "split", title: L.s("פצל"), symbol: "scissors", enabled: !busy) {
                    model.player.pause()
                    if !model.splitHere() { model.notice = L.s("כדי לפצל, הזז את הסמן לתוך טווח הטשטוש") }
                },
                Action(id: "follow-ahead", title: L.s("עקוב קדימה"), symbol: "forward.end", enabled: canFollow) {
                    model.followSelected(direction: 1)
                },
                Action(id: "follow-back", title: L.s("עקוב אחורה"), symbol: "backward.end", enabled: canFollow) {
                    model.followSelected(direction: -1)
                },
                Action(id: "delete", title: L.s("מחק"), symbol: "trash", danger: true) { model.deleteSelectedTrack() },
            ]
        }
    }
}
