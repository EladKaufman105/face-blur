// The editor's chrome as the Android app draws it: a panel's header (Adaptive.kt `PanelHeader`), the first-run hint
// (EditorHint.kt), the notices (the alert strip's cards, NoticeToast.kt) and the Export button's state.
import SwiftUI

extension EditorGroup {
    /// The tabs there are now: the subtitles' text tab only once there is text.
    func tabs(in edit: EditModel) -> [EditorTab] {
        if self == .subs && (edit.subs?.cues.isEmpty ?? true) { return tabs.filter { $0 != .list } }
        return tabs
    }
}

extension EditorModel {
    /// The open tab of a group, never one that is not shown.
    func shownTab(for g: EditorGroup) -> EditorTab {
        let t = tab(for: g)
        let list = g.tabs(in: edit)
        return list.isEmpty || list.contains(t) ? t : list[0]
    }
}

/// How a panel is closed: the phone's sheet has a "Done" button, the iPad's side panel an X.
enum EditorPanelClose {
    case done(() -> Void)
    case hide(() -> Void)
}

/// Every panel's header: the group's tabs (or its title, in the group's color), then the panel's own action, then
/// the way out.
struct EditorPanelHeader: View {
    let group: EditorGroup
    @ObservedObject var model: EditorModel
    @ObservedObject var faces: FacesSession
    let close: EditorPanelClose
    /// "Add blur" was turned on (the phone folds the sheet, so the video can be tapped).
    var onAddBlur: () -> Void = {}

    var body: some View {
        let tabs = group.tabs(in: model.edit)
        HStack(spacing: 4) {
            if tabs.count > 1 {
                TabsRow(group: group, model: model)
                    .frame(maxWidth: .infinity)
            } else {
                Text(group.title)
                    .font(.allo(16, .semibold, relativeTo: .headline))
                    .foregroundColor(group.color)
                    .accessibilityAddTraits(.isHeader)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            if group == .faces && model.edit.faces.analysis != nil {
                Button {
                    faces.addMode.toggle()
                    if faces.addMode {
                        model.selectTrack(nil)
                        model.player.pause()
                        onAddBlur()
                    }
                } label: {
                    Label(faces.addMode ? L.s("ביטול") : L.s("הוסף טשטוש"), onit: faces.addMode ? .close : .add)
                        .font(.allo(14, .semibold))
                        .lineLimit(1)
                        .padding(.horizontal, 8)
                        .frame(minHeight: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .foregroundColor(Pal.primary)
                .disabled(faces.isRunning || faces.isFollowing)
                .accessibilityIdentifier("faces-add")
            }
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
                .padding(.leading, 4)
                .accessibilityIdentifier("panel-done")
            case .hide(let action):
                OnitCloseButton(label: L.s("סגור את הפאנל"), action: action)
                    .accessibilityIdentifier("panel-close")
            }
        }
        .padding(.leading, tabs.count > 1 ? 8 : 16)
        .padding(.trailing, 4)
        .frame(minHeight: 48)
    }
}

/// The first video's one-time card: where the tools are.
struct EditorHint: View {
    let dismiss: () -> Void
    static let seenKey = "onit.hintSeen"

    var body: some View {
        HStack(spacing: 8) {
            Text(L.s("כל הכלים כאן למטה: פנים, עריכה, תמונה, כתוביות, סאונד"))
                .font(.allo(14))
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button(action: dismiss) {
                Text(L.s("הבנתי"))
                    .font(.allo(14, .bold))
                    .underline()
                    .padding(.horizontal, 8)
                    .frame(minHeight: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("hint-ok")
        }
        .foregroundColor(Pal.text)
        .padding(.horizontal, 8)
        .padding(.vertical, 4)
        .background(Pal.surface2, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("editor-hint")
    }
}

/// A passing message, as a card of the alert strip.
struct EditorNoticeCard: View {
    let text: String

    var body: some View {
        let severe = text.contains("\n")
        Text(text)
            .font(.allo(14, .semibold))
            .foregroundColor(severe ? Pal.onErrorContainer : Pal.text)
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(severe ? Pal.errorContainer : Pal.surface2, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
    }

    /// How long it stays.
    static func seconds(_ text: String) -> Double {
        return text.contains("\n") ? 12 : min(10, 4 + 0.06 * Double(text.count))
    }
}

/// What a detection that ran again brought, with Undo: in the faces' color, closed by the X or a swipe.
struct EditorUndoToast: View {
    let text: String
    let undo: () -> Void
    let dismiss: () -> Void
    @State private var offset: CGFloat = 0
    @Environment(\.layoutDirection) private var direction
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let tint: Color = EditorGroup.faces.color
        let fill: Color = tint.opacity(0.24), edge: Color = tint.opacity(0.7)
        let dim = Double(max(0.3, 1 - abs(offset) / 240))
        HStack(spacing: 8) {
            OnitIcon(.facesLine, size: 20)
                .foregroundColor(tint)
            Text(text)
                .font(.allo(14, .semibold))
                .frame(maxWidth: .infinity, alignment: .leading)
            Button(action: undo) {
                Text(L.s("בטל"))
                    .font(.allo(14, .semibold))
                    .underline()
                    .padding(.horizontal, 8)
                    .frame(minHeight: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("toast-undo")
            Button(action: dismiss) {
                OnitIcon(.close, size: 18)
                    .frame(width: 44, height: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(L.s("סגור"))
        }
        .foregroundColor(Pal.text)
        .padding(.leading, 12)
        .padding(.trailing, 4)
        .background {
            RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Pal.surface2)
            RoundedRectangle(cornerRadius: 12, style: .continuous).fill(fill)
        }
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(edge, lineWidth: 1))
        .offset(x: offset)
        .opacity(dim)
        // (The finger's direction on the screen, whatever the language's.)
        .gesture(DragGesture(minimumDistance: 8, coordinateSpace: .global)
            .onChanged { offset = direction == .rightToLeft ? -$0.translation.width : $0.translation.width }
            .onEnded { v in
                let x = direction == .rightToLeft ? -v.translation.width : v.translation.width
                if abs(x) >= 56 {
                    // It flies out the way it was thrown.
                    if reduceMotion {
                        dismiss()
                    } else {
                        withAnimation(.easeIn(duration: 0.16)) { offset = x > 0 ? 600 : -600 }
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.16) { dismiss() }
                    }
                } else {
                    withAnimation(reduceMotion ? nil : .easeOut(duration: 0.16)) { offset = 0 }
                }
            })
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("rerun-toast")
    }
}

/// Export, off while the faces are being looked for or followed, or the background is being cut out (as Android's).
struct EditorExportButton: View {
    @ObservedObject var faces: FacesSession
    @ObservedObject var tasks: TaskCenter
    let projectID: UUID
    let action: () -> Void

    var body: some View {
        let busy = faces.isRunning || faces.isFollowing || tasks.tasks(for: projectID).contains { $0.kind == .picture }
        Button(action: action) {
            HStack(spacing: 6) {
                OnitIcon(.download, size: 18)
                Text(L.s("ייצוא"))
                    .font(.allo(14, .semibold))
            }
            .foregroundColor(Pal.onPrimary)
            .padding(.horizontal, 16)
            .frame(height: 44)
            .background(Pal.primary, in: Capsule())
        }
        .buttonStyle(.plain)
        .disabled(busy)
        .opacity(busy ? 0.4 : 1)
        .fixedSize()
        .accessibilityIdentifier("editor-export")
    }
}
