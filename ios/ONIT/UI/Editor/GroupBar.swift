import SwiftUI

/// The five groups, in the web's order (it follows the reading direction: Faces is at the start). A row at the
/// foot of a phone; a column at the side of an iPad.
struct GroupBar: View {
    @ObservedObject var model: EditorModel
    var vertical = false
    /// What a tap does (the phone's sheet decides: open, expand, or fold to peek). nil: open the group.
    var onTap: ((EditorGroup) -> Void)? = nil

    var body: some View {
        Group {
            if vertical {
                VStack(spacing: 6) { buttons }
            } else {
                HStack(spacing: 4) { buttons }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("group-bar")
    }

    private var buttons: some View {
        ForEach(EditorGroup.allCases) { g in
            GroupButton(group: g, on: model.group == g) {
                if let f = onTap { f(g) } else { model.open(g) }
            }
        }
    }
}

struct GroupButton: View {
    let group: EditorGroup
    let on: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            VStack(spacing: 0) {
                ZStack {
                    Capsule().fill(on ? group.color.opacity(0.16) : Color.clear)
                    Image(systemName: group.symbol)
                        .font(.system(size: 18, weight: .regular))
                        .foregroundColor(group.color)
                }
                .frame(width: 56, height: 32)
                Text(group.title)
                    .font(.allo(11, .bold, relativeTo: .caption))
                    .foregroundColor(on ? group.color : Pal.muted)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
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
        let open = model.tab(for: group)
        HStack(spacing: 2) {
            ForEach(group.tabs) { t in
                Button {
                    model.setTab(t, for: group)
                } label: {
                    Text(t.title)
                        .font(.allo(13, .bold))
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)
                        .foregroundColor(open == t ? group.color : Pal.muted)
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .background(open == t ? group.color.opacity(0.14) : Color.clear, in: Capsule())
                        .overlay(Capsule().strokeBorder(open == t ? group.color : Color.clear, lineWidth: 1))
                        .contentShape(Capsule())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(open == t ? .isSelected : [])
                .accessibilityIdentifier("tab-\(group.rawValue)-\(t.rawValue)")
            }
        }
        .padding(2)
        .background(Pal.surface2, in: Capsule())
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("tabs-row")
    }
}
