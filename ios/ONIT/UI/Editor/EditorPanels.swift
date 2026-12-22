// The panel registry: which view a (group, tab) opens. One line per feature. The view receives the shared
// EditorModel (see EditorModel.swift) and decides by `tab` what to show. A group with tabs gets its tab row
// from the editor (EditorGroup.tabs); the panel only draws the body.
import SwiftUI

enum EditorPanels {
    @ViewBuilder
    static func view(for group: EditorGroup, tab: EditorTab, model: EditorModel) -> some View {
        switch group {
        case .faces: FacesPanel(model: model, faces: model.faces)
        case .subs: ComingSoonPanel(group: group, tab: tab)     // Features/Subs
        case .sound: SoundPanel(model: model, session: model.sound, tab: tab) // Features/Sound
        case .picture: PicturePanel(model: model, tab: tab)     // Features/Picture
        case .edit: CutPanels(model: model, tab: tab)           // Features/Cut
        }
    }
}

/// A group whose feature is not on iPhone yet: a real panel, an honest line, no controls.
struct ComingSoonPanel: View {
    let group: EditorGroup
    let tab: EditorTab

    var body: some View {
        VStack(spacing: 10) {
            Image(systemName: group.symbol)
                .font(.system(size: 30, weight: .regular))
                .foregroundColor(group.color)
            if !tab.title.isEmpty {
                Text(tab.title)
                    .font(.allo(16, .semibold, relativeTo: .headline))
            }
            Text(L.s("בקרוב באייפון"))
                .font(.allo(14))
                .foregroundColor(Pal.muted)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 28)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("coming-soon-\(group.rawValue)")
    }
}
