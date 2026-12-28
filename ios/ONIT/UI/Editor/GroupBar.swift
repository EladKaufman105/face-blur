import SwiftUI

/// The five groups, in the web's order (it follows the reading direction: Faces is at the start). A row at the top
/// of the phone's sheet; a rail at the side of an iPad.
struct GroupBar: View {
    @ObservedObject var model: EditorModel
    var vertical = false
    /// No group is shown as open (the folded sheet).
    var folded = false
    /// A face is being followed: the groups wait.
    var disabled = false
    /// What a tap does (the phone's sheet decides: open, expand, or fold to peek). nil: open the group.
    var onTap: ((EditorGroup) -> Void)? = nil

    var body: some View {
        Group {
            if vertical {
                VStack(spacing: 4) { buttons }
            } else {
                HStack(spacing: 0) { buttons }
            }
        }
        .disabled(disabled)
        .opacity(disabled ? 0.38 : 1)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("group-bar")
    }

    private var buttons: some View {
        ForEach(EditorGroup.allCases) { g in
            GroupButton(group: g, on: !folded && model.group == g, count: count(g), dot: inUse(g), projectID: model.projectID) {
                if let f = onTap { f(g) } else { model.open(g) }
            }
        }
    }

    private func count(_ g: EditorGroup) -> Int {
        switch g {
        case .edit: return model.edit.cutRanges.count
        case .sound: return model.edit.soundValue.sfx.count
        default: return 0
        }
    }

    /// Something of this group is on the video.
    private func inUse(_ g: EditorGroup) -> Bool {
        let e = model.edit
        switch g {
        case .faces: return false
        case .edit: return !e.cutRanges.isEmpty || e.steadyLevel > 0
        case .picture: return e.pic.background.active || e.pic.aspect != .original || e.pic.watermark.isOn
        case .subs: return !(e.subs?.cues.isEmpty ?? true)
        case .sound:
            let a = e.soundValue
            return a.voice != .none || a.denoise > 0 || a.enhance || a.loud || !(e.subs?.bleeped.isEmpty ?? true) || !a.sfx.isEmpty
        }
    }
}

struct GroupButton: View {
    let group: EditorGroup
    let on: Bool
    var count = 0
    var dot = false
    var projectID: UUID? = nil
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            VStack(spacing: 0) {
                ZStack {
                    Capsule().fill(on ? group.color.opacity(0.14) : Color.clear)
                    OnitIcon(group.glyph, size: 22)
                        .foregroundColor(group.color)
                }
                .frame(width: 56, height: 30)
                .overlay(alignment: .topTrailing) {
                    if group == .subs, let p = projectID {
                        SubsBusyDot(projectID: p, color: group.color, inUse: dot)   // blinks while subtitles are made
                    } else if dot {
                        Circle()
                            .fill(group.color)
                            .frame(width: 6, height: 6)
                            .offset(x: -10, y: 2)
                    }
                }
                Text(count > 0 ? "\(group.title) · \(count)" : group.title)
                    .font(.allo(13, .bold, relativeTo: .caption))
                    .foregroundColor(on ? group.color : Pal.text.opacity(0.82))
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                    .padding(.bottom, 1)
                    .overlay(alignment: .bottom) {
                        Rectangle().fill(on ? group.color : Color.clear).frame(height: 2)
                    }
                    .padding(.top, 1)
            }
            .frame(maxWidth: .infinity, minHeight: 56)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(group.title)
        .accessibilityAddTraits(on ? .isSelected : [])
        .accessibilityIdentifier("group-\(group.rawValue)")
    }
}

/// One row of 2 to 4 tabs, equal segments, the open one in the group's color. It follows the reading direction.
struct TabsRow: View {
    let group: EditorGroup
    @ObservedObject var model: EditorModel

    var body: some View {
        let open = model.shownTab(for: group)
        HStack(spacing: 2) {
            ForEach(group.tabs(in: model.edit)) { t in
                Button {
                    model.setTab(t, for: group)
                } label: {
                    Text(t.title)
                        .font(.allo(13, .bold))
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)
                        .foregroundColor(open == t ? group.color : Pal.muted)
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .background(open == t ? group.color.opacity(0.14) : Color.clear, in: PanelShape.innerCorners)
                        .overlay(PanelShape.innerCorners.strokeBorder(open == t ? group.color : Color.clear, lineWidth: 1))
                        .contentShape(PanelShape.innerCorners)
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(open == t ? .isSelected : [])
                .accessibilityIdentifier("tab-\(group.rawValue)-\(t.rawValue)")
            }
        }
        .padding(2)
        .background(Pal.surface2, in: PanelShape.corners)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("tabs-row")
    }
}
